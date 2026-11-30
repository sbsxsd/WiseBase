package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.dto.PlanDraft;
import com.wisebase.teach.entity.TeachGoal;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachJobStep;
import com.wisebase.teach.entity.TeachPlan;
import com.wisebase.teach.entity.TeachPlanItem;
import com.wisebase.teach.entity.TeachPlanStage;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.PlanStatus;
import com.wisebase.teach.enums.StepType;
import com.wisebase.teach.mapper.TeachGoalMapper;
import com.wisebase.teach.mapper.TeachPlanItemMapper;
import com.wisebase.teach.mapper.TeachPlanMapper;
import com.wisebase.teach.mapper.TeachPlanStageMapper;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 学习路线规划（PLAN 任务）：目标画像 → LLM 生成「阶段 → 课时」两级结构 → 落库待确认。
 *
 * <p>LLM 输出非法或调用失败时退化为通用三阶段骨架（templateMissing=true），
 * 保证流程可走通；落库带版本守卫，取消/重规划竞态时丢弃结果。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlanGenerationService {

    private static final int MAX_TITLE_CHARS = 128;
    private static final int MAX_DESC_CHARS = 512;
    private static final Set<String> RESOURCE_TYPES = Set.of("DOC", "CODE", "DIAGRAM", "QUIZ");

    private final TeachPlanMapper planMapper;
    private final TeachPlanStageMapper stageMapper;
    private final TeachPlanItemMapper itemMapper;
    private final TeachGoalMapper goalMapper;
    private final TeachJobService jobService;
    private final LlmService llmService;
    private final TeachProperties properties;

    public void generate(TeachJob job) {
        TeachPlan plan = planMapper.selectById(job.getPlanId());
        if (plan == null) {
            jobService.markFailed(job.getId(), "路线不存在");
            return;
        }
        if (!jobService.markRunning(job, "PLAN")) {
            log.info("[teach-plan-gen] 任务已取消/终态，跳过 jobId={}", job.getId());
            return;
        }
        TeachJobStep step = jobService.findStep(job.getId(), StepType.PLAN, plan.getId());
        jobService.stepRunning(step);

        long start = System.currentTimeMillis();
        PlanDraft draft;
        try {
            TeachGoal goal = goalMapper.selectById(plan.getGoalId());
            String system = "你是计算机/AI 领域的课程路线设计师。只输出 JSON，不要输出解释或 Markdown 代码块。";
            String user = buildPrompt(goal, plan);
            String content = llmService.complete("PLAN", plan.getTenantId(), job.getId(),
                    null, system, user);
            draft = JsonUtils.parse(stripCodeFence(content), PlanDraft.class);
            if (draft == null || draft.getStages() == null || draft.getStages().isEmpty()) {
                log.warn("[teach-plan-gen] LLM 路线为空或非法，使用兜底路线 planId={}", plan.getId());
                draft = fallback(plan);
            }
        } catch (Exception e) {
            log.warn("[teach-plan-gen] 路线生成失败，使用兜底路线 planId={}: {}", plan.getId(), e.getMessage());
            draft = fallback(plan);
        }

        // 规划期间可能被取消或重规划：先做版本守卫检查，避免覆盖新版本
        if (JobStatus.CANCELED.name().equals(jobService.require(job.getId()).getStatus())) {
            log.info("[teach-plan-gen] 任务已取消，丢弃路线结果 jobId={}", job.getId());
            return;
        }

        List<TeachPlanStage> stages = new ArrayList<>();
        List<List<TeachPlanItem>> itemsByStage = new ArrayList<>();
        normalize(draft, plan, stages, itemsByStage);
        if (stages.isEmpty()) {
            jobService.markFailed(job.getId(), "路线规划结果为空");
            return;
        }

        // 重规划可能并发：先清旧阶段/课时再插入新结构（同任务内串行，唯一键按 stage+seq 兜底）
        stageMapper.delete(Wrappers.<TeachPlanStage>lambdaQuery().eq(TeachPlanStage::getPlanId, plan.getId()));
        itemMapper.delete(Wrappers.<TeachPlanItem>lambdaQuery().eq(TeachPlanItem::getPlanId, plan.getId()));
        int itemCount = 0;
        for (int i = 0; i < stages.size(); i++) {
            TeachPlanStage stage = stages.get(i);
            stageMapper.insert(stage);
            for (TeachPlanItem item : itemsByStage.get(i)) {
                item.setStageId(stage.getId());
                itemMapper.insert(item);
                itemCount++;
            }
        }

        String title = draft.getTitle() == null || draft.getTitle().isBlank()
                ? plan.getTitle() : truncate(draft.getTitle(), MAX_TITLE_CHARS);
        String summary = draft.getSummary() == null || draft.getSummary().isBlank()
                ? plan.getSummary() : truncate(draft.getSummary(), MAX_DESC_CHARS);
        int updated = planMapper.saveGeneration(plan.getId(), plan.getVersion(), title, summary,
                stages.size(), itemCount);
        if (updated == 0) {
            log.info("[teach-plan-gen] 路线版本已变更，丢弃结果 planId={}, version={}",
                    plan.getId(), plan.getVersion());
            return;
        }

        int cost = (int) (System.currentTimeMillis() - start);
        jobService.stepDone(step, 0L, cost);
        jobService.refreshProgress(job.getId());
        jobService.markDone(job.getId(), false, null);
        log.info("[teach-plan-gen] 完成 planId={}, stages={}, items={}, templateMissing={}",
                plan.getId(), stages.size(), itemCount, draft.getTemplateMissing());
    }

    /** 生成检索式之外的规划提示词：画像 + 硬约束 + JSON 形状 */
    private String buildPrompt(TeachGoal goal, TeachPlan plan) {
        StringBuilder sb = new StringBuilder();
        sb.append("学习主题：").append(sanitizeUntrusted(plan.getTitle())).append('\n');
        sb.append("输出语言：中文（zh-CN），阶段与课时标题必须使用中文。\n");
        if (goal != null) {
            sb.append("学科：").append(sanitizeUntrusted(goal.getSubject())).append('\n')
                    .append("学习者水平：").append(sanitizeUntrusted(goal.getLearnerLevel())).append('\n')
                    .append("学习目的：").append(sanitizeUntrusted(goal.getPurpose())).append('\n')
                    .append("时间预算：").append(sanitizeUntrusted(goal.getTimeBudget())).append('\n')
                    .append("资源偏好：").append(sanitizeUntrusted(goal.getPreference())).append('\n');
        }
        sb.append("输出 JSON：\n")
                .append("{\"title\":\"...\",\"summary\":\"...\",\"templateMissing\":true,\"stages\":[")
                .append("{\"seq\":1,\"title\":\"...\",\"objective\":\"...\",\"outcome\":\"...\",")
                .append("\"estHours\":8,\"items\":[{\"seq\":1,\"title\":\"...\",")
                .append("\"points\":[\"...\"],\"prereq\":[\"...\"],\"resourceTypes\":[\"DOC\",\"CODE\"]}]}\n")
                .append("硬约束：3~5 个阶段；每阶段 2~4 个课时，总课时不超过 12；由浅入深，")
                .append("课时的 prereq 前置知识点必须出现在更早的课时或本课时 points 中；")
                .append("技术类每阶段至少一个可运行示例课时；不要编造不存在的依赖关系。");
        return sb.toString();
    }

    /**
     * 归一化：剔除空阶段/空标题课时、重排 seq、截断超长字段、过滤非法资源类型、
     * 阶段数与总课时数封顶。课时按阶段分组返回（stageId 在插入阶段后回填）。
     */
    void normalize(PlanDraft draft, TeachPlan plan,
                   List<TeachPlanStage> stages, List<List<TeachPlanItem>> itemsByStage) {
        if (draft == null || draft.getStages() == null) {
            return;
        }
        int maxStages = Math.max(1, properties.getGeneration().getMaxPlanStages());
        int maxItems = Math.max(1, properties.getGeneration().getMaxPlanItems());
        int stageSeq = 0;
        int totalItems = 0;
        for (PlanDraft.Stage stage : draft.getStages()) {
            if (stage == null || stage.getTitle() == null || stage.getTitle().isBlank()
                    || stageSeq >= maxStages) {
                continue;
            }
            TeachPlanStage stageEntity = new TeachPlanStage();
            stageEntity.setTenantId(plan.getTenantId());
            stageEntity.setPlanId(plan.getId());
            stageEntity.setSeq(++stageSeq);
            stageEntity.setTitle(truncate(stage.getTitle(), MAX_TITLE_CHARS));
            stageEntity.setObjective(truncate(stage.getObjective(), MAX_DESC_CHARS));
            stageEntity.setOutcome(truncate(stage.getOutcome(), MAX_DESC_CHARS));
            stageEntity.setEstHours(stage.getEstHours() == null ? null
                    : BigDecimal.valueOf(Math.max(0, stage.getEstHours())));
            stages.add(stageEntity);

            List<TeachPlanItem> stageItems = new ArrayList<>();
            int itemSeq = 0;
            if (stage.getItems() != null) {
                for (PlanDraft.Item item : stage.getItems()) {
                    if (item == null || item.getTitle() == null || item.getTitle().isBlank()
                            || totalItems >= maxItems) {
                        continue;
                    }
                    TeachPlanItem itemEntity = new TeachPlanItem();
                    itemEntity.setTenantId(plan.getTenantId());
                    itemEntity.setPlanId(plan.getId());
                    itemEntity.setStageId(null);
                    itemEntity.setSeq(++itemSeq);
                    itemEntity.setTitle(truncate(item.getTitle(), MAX_TITLE_CHARS));
                    itemEntity.setPoints(JsonUtils.toJson(item.getPoints() == null ? List.of() : item.getPoints()));
                    itemEntity.setPrereq(JsonUtils.toJson(item.getPrereq() == null ? List.of() : item.getPrereq()));
                    itemEntity.setResourceTypes(JsonUtils.toJson(filterResourceTypes(item.getResourceTypes())));
                    itemEntity.setStatus("PENDING");
                    stageItems.add(itemEntity);
                    totalItems++;
                }
            }
            itemsByStage.add(stageItems);
        }
    }

    /** 资源类型白名单过滤；全部非法时默认文档+代码 */
    private List<String> filterResourceTypes(List<String> resourceTypes) {
        if (resourceTypes == null) {
            return List.of("DOC", "CODE");
        }
        List<String> filtered = resourceTypes.stream()
                .filter(type -> type != null && RESOURCE_TYPES.contains(type.trim().toUpperCase()))
                .map(type -> type.trim().toUpperCase())
                .distinct()
                .toList();
        return filtered.isEmpty() ? List.of("DOC", "CODE") : filtered;
    }

    /** LLM 不可用时的通用三阶段兜底路线 */
    PlanDraft fallback(TeachPlan plan) {
        PlanDraft draft = new PlanDraft();
        draft.setTitle(plan.getTitle());
        draft.setSummary("围绕「" + plan.getTitle() + "」的入门学习路线，按认知、实践、进阶三阶段展开。");
        draft.setTemplateMissing(true);

        PlanDraft.Stage s1 = stage(1, "基础认知", "建立对主题的整体认识与核心概念", "能说清主题解决什么问题");
        s1.setItems(List.of(
                item(1, "主题概览与应用场景", List.of("背景", "核心概念"), List.of()),
                item(2, "核心概念精讲", List.of("概念拆解"), List.of("背景"))));
        PlanDraft.Stage s2 = stage(2, "动手实践", "通过可运行示例掌握关键技能", "能独立完成一个最小可用示例");
        s2.setItems(List.of(
                item(1, "环境准备与第一个示例", List.of("环境搭建"), List.of("概念拆解")),
                item(2, "核心流程实战", List.of("完整流程"), List.of("环境搭建"))));
        PlanDraft.Stage s3 = stage(3, "进阶与综合应用", "处理边界情况并形成方法论", "能独立解决常见问题");
        s3.setItems(List.of(
                item(1, "常见误区与排查", List.of("误区", "排查"), List.of("完整流程")),
                item(2, "综合练习与延伸方向", List.of("综合应用"), List.of("排查"))));
        draft.setStages(List.of(s1, s2, s3));
        return draft;
    }

    private PlanDraft.Stage stage(int seq, String title, String objective, String outcome) {
        PlanDraft.Stage stage = new PlanDraft.Stage();
        stage.setSeq(seq);
        stage.setTitle(title);
        stage.setObjective(objective);
        stage.setOutcome(outcome);
        stage.setEstHours(6.0);
        return stage;
    }

    private PlanDraft.Item item(int seq, String title, List<String> points, List<String> prereq) {
        PlanDraft.Item item = new PlanDraft.Item();
        item.setSeq(seq);
        item.setTitle(title);
        item.setPoints(points);
        item.setPrereq(prereq);
        item.setResourceTypes(List.of("DOC", "CODE"));
        return item;
    }

    /** SEC-07：中和画像字段中不可信的边界标记与提示词结构词 */
    private String sanitizeUntrusted(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("硬约束：", "约束：").replace("【", "「").replace("】", "」")
                .replace("{", "｛").replace("}", "｝");
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private String stripCodeFence(String content) {
        if (content == null) {
            return "";
        }
        String text = content.trim();
        if (text.startsWith("```")) {
            int first = text.indexOf('\n');
            int last = text.lastIndexOf("```");
            if (first >= 0 && last > first) {
                text = text.substring(first + 1, last);
            }
        }
        return text.trim();
    }
}
