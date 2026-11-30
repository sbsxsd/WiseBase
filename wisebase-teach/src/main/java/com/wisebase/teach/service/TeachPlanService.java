package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.dto.CreateLessonRequest;
import com.wisebase.teach.dto.PlanGenerateRequest;
import com.wisebase.teach.dto.PlanItemVO;
import com.wisebase.teach.dto.PlanOutlineSaveRequest;
import com.wisebase.teach.dto.PlanStageVO;
import com.wisebase.teach.dto.PlanVO;
import com.wisebase.teach.entity.TeachGoal;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachPlan;
import com.wisebase.teach.entity.TeachPlanItem;
import com.wisebase.teach.entity.TeachPlanStage;
import com.wisebase.teach.enums.GoalStatus;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.JobType;
import com.wisebase.teach.enums.PlanStatus;
import com.wisebase.teach.enums.StepType;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachPlanItemMapper;
import com.wisebase.teach.mapper.TeachPlanMapper;
import com.wisebase.teach.mapper.TeachPlanStageMapper;
import com.wisebase.teach.mq.MqPublisher;
import com.wisebase.teach.mq.TeachMessage;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 学习路线（P2）：生成（PLAN 任务）、详情、确认、进度汇总、删除。
 *
 * <p>状态机：DRAFT（生成中/待确认，可重规划覆盖）→ CONFIRMED → GENERATING → DONE。
 * 同一目标只保留一条未删除路线；确认后重新规划需先删除。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeachPlanService {

    private static final long PLAN_JOB_TOKEN_BUDGET = 8000L;

    private final TeachPlanMapper planMapper;
    private final TeachPlanStageMapper stageMapper;
    private final TeachPlanItemMapper itemMapper;
    private final TeachGoalService goalService;
    private final TeachJobService jobService;
    private final TeachLessonMapper lessonMapper;
    private final TeachLessonService lessonService;
    private final MqPublisher mqPublisher;
    private final TeachProperties properties;

    /** 生成路线：目标已确认 + 并发限额，创建 PLAN 任务并投递 */
    @Transactional
    public Map<String, Object> createPlan(Long goalId) {
        TeachGoal goal = goalService.requireOwned(goalId);
        if (!GoalStatus.CONFIRMED.name().equals(goal.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_GOAL_NOT_READY, "请先确认学习目标");
        }
        checkActiveQuota(goal.getTenantId(), goal.getUserId());

        TeachPlan plan = planMapper.selectOne(Wrappers.<TeachPlan>lambdaQuery()
                .eq(TeachPlan::getGoalId, goalId)
                .last("LIMIT 1"));
        if (plan != null) {
            if (PlanStatus.CONFIRMED.name().equals(plan.getStatus())
                    || PlanStatus.DONE.name().equals(plan.getStatus())) {
                throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL,
                        "已有确认的学习路线，请先删除后再重新规划");
            }
            if (PlanStatus.GENERATING.name().equals(plan.getStatus())) {
                throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL, "路线正在规划中，请稍后");
            }
            // DRAFT：重规划覆盖，版本 +1 使旧消息失效
            stageMapper.delete(Wrappers.<TeachPlanStage>lambdaQuery()
                    .eq(TeachPlanStage::getPlanId, plan.getId()));
            itemMapper.delete(Wrappers.<TeachPlanItem>lambdaQuery()
                    .eq(TeachPlanItem::getPlanId, plan.getId()));
            plan.setVersion(plan.getVersion() + 1);
            planMapper.updateById(plan);
        } else {
            plan = new TeachPlan();
            plan.setTenantId(goal.getTenantId());
            plan.setUserId(goal.getUserId());
            plan.setGoalId(goalId);
            plan.setTitle(goal.getTopic() == null || goal.getTopic().isBlank()
                    ? goal.getTitle() : goal.getTopic());
            plan.setLearnerLevel(goal.getLearnerLevel());
            plan.setStageCount(0);
            plan.setItemCount(0);
            plan.setStatus(PlanStatus.DRAFT.name());
            plan.setVersion(1);
            planMapper.insert(plan);
        }

        TeachJob job = jobService.createJob(goal.getTenantId(), goal.getUserId(), goalId,
                plan.getId(), null, JobType.PLAN.name(),
                "plan-" + goalId + "-v" + plan.getVersion(), 1, PLAN_JOB_TOKEN_BUDGET);
        if (!JobStatus.QUEUED.name().equals(job.getStatus())
                && !JobStatus.RUNNING.name().equals(job.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL, "规划任务已结束，请刷新后重试");
        }
        jobService.addStep(goal.getTenantId(), job.getId(), 1, StepType.PLAN.name(),
                plan.getId(), "规划学习路线");
        TeachPlan target = plan;
        publishAfterCommit(() -> mqPublisher.publishPlan(TeachMessage.builder()
                .jobId(job.getId()).jobType(JobType.PLAN.name())
                .goalId(goalId).planId(target.getId())
                .tenantId(goal.getTenantId()).userId(goal.getUserId())
                .version(target.getVersion())
                .build()));
        log.info("[teach-plan] 已提交规划任务 jobId={}, planId={}, goalId={}, version={}",
                job.getId(), plan.getId(), goalId, plan.getVersion());
        return Map.of("jobId", job.getId(), "planId", plan.getId());
    }

    /** 路线详情：阶段 + 课时两级结构 */
    public PlanVO detail(Long planId) {
        TeachPlan plan = requireOwned(planId);
        return toVO(plan);
    }

    /** 确认路线：DRAFT → CONFIRMED，只有生成过阶段才允许确认 */
    public void confirm(Long planId) {
        TeachPlan plan = requireOwned(planId);
        if (plan.getItemCount() == null || plan.getItemCount() <= 0) {
            throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL, "路线尚未生成，无法确认");
        }
        if (planMapper.casUpdateStatus(planId, PlanStatus.DRAFT.name(),
                PlanStatus.CONFIRMED.name()) == 0) {
            throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL, "当前状态不允许确认路线");
        }
        log.info("[teach-plan] 路线已确认 planId={}", planId);
    }

    /**
     * 批量生成课时讲解（P2）：为每个目标课时创建文档并触发大纲任务，
     * 大纲完成后自动确认并投递全文生成（见 OutlineGenerationService 自动链路）。
     * 同一 planItemId 已有文档时跳过并返回已有 lessonId（幂等）。
     */
    @Transactional
    public Map<String, Object> generateLessons(Long planId, PlanGenerateRequest request) {
        TeachPlan plan = requireOwned(planId);
        if (PlanStatus.DRAFT.name().equals(plan.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL, "请先确认路线");
        }
        List<TeachPlanItem> items = itemMapper.selectList(Wrappers.<TeachPlanItem>lambdaQuery()
                .eq(TeachPlanItem::getPlanId, planId)
                .orderByAsc(TeachPlanItem::getStageId)
                .orderByAsc(TeachPlanItem::getSeq));
        if (items.isEmpty()) {
            throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL, "路线为空，无法生成课时");
        }
        List<TeachPlanItem> targets = items;
        if (request != null && request.getItemIds() != null && !request.getItemIds().isEmpty()) {
            java.util.Set<Long> wanted = new java.util.HashSet<>(request.getItemIds());
            targets = items.stream().filter(item -> wanted.contains(item.getId())).toList();
            if (targets.size() != wanted.size()) {
                throw new BusinessException(ErrorCode.PARAM_ERROR, "包含不属于该路线的课时");
            }
        }
        // 同 planItemId 已有未删除文档（含生成失败/已完成的）一律跳过，返回已有文档
        Map<Long, TeachLesson> lessonByItem = lessonsByItem(targets.stream()
                .map(TeachPlanItem::getId).toList());
        List<Map<String, Object>> created = new ArrayList<>();
        List<Map<String, Object>> existing = new ArrayList<>();
        for (TeachPlanItem item : targets) {
            TeachLesson lesson = lessonByItem.get(item.getId());
            if (lesson != null) {
                existing.add(Map.of("itemId", item.getId(), "lessonId", lesson.getId()));
                continue;
            }
            CreateLessonRequest req = new CreateLessonRequest();
            req.setGoalId(plan.getGoalId());
            req.setPlanItemId(item.getId());
            req.setTitle(item.getTitle());
            var vo = lessonService.create(req);
            Long jobId = lessonService.outlineForPlanItem(vo.getId());
            item.setStatus("GENERATING");
            itemMapper.updateById(item);
            created.add(Map.of("itemId", item.getId(), "lessonId", vo.getId(), "jobId", jobId));
        }
        // 有新提交才推进路线状态 CONFIRMED → GENERATING（增量批次保持 GENERATING 不变）
        if (!created.isEmpty()
                && planMapper.casUpdateStatus(planId, PlanStatus.CONFIRMED.name(),
                PlanStatus.GENERATING.name()) > 0) {
            log.info("[teach-plan] 路线进入课时生成中 planId={}", planId);
        }
        log.info("[teach-plan] 批量课时生成已提交 planId={}, created={}, existing={}",
                planId, created.size(), existing.size());
        return Map.of("createdCount", created.size(), "existingCount", existing.size(),
                "created", created, "existing", existing);
    }

    /** 保存用户编辑后的路线结构（阶段→课时整体替换），仅 DRAFT 且无课时文档时允许 */
    @Transactional
    public PlanVO saveOutline(Long planId, PlanOutlineSaveRequest request) {
        TeachPlan plan = requireOwned(planId);
        if (!PlanStatus.DRAFT.name().equals(plan.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL, "仅待确认的路线允许编辑");
        }
        List<TeachPlanItem> oldItems = itemMapper.selectList(Wrappers.<TeachPlanItem>lambdaQuery()
                .eq(TeachPlanItem::getPlanId, planId));
        if (!oldItems.isEmpty()) {
            Long lessonCount = lessonMapper.selectCount(Wrappers.<TeachLesson>lambdaQuery()
                    .in(TeachLesson::getPlanItemId, oldItems.stream().map(TeachPlanItem::getId).toList()));
            if (lessonCount != null && lessonCount > 0) {
                throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL,
                        "路线下已有讲解文档，不可编辑结构");
            }
        }
        List<TeachPlanStage> stages = new ArrayList<>();
        List<List<TeachPlanItem>> itemsByStage = new ArrayList<>();
        normalizeEdit(request, plan, stages, itemsByStage);
        if (stages.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "路线阶段不能为空");
        }
        stageMapper.delete(Wrappers.<TeachPlanStage>lambdaQuery().eq(TeachPlanStage::getPlanId, planId));
        itemMapper.delete(Wrappers.<TeachPlanItem>lambdaQuery().eq(TeachPlanItem::getPlanId, planId));
        int itemCount = 0;
        for (int i = 0; i < stages.size(); i++) {
            stageMapper.insert(stages.get(i));
            for (TeachPlanItem item : itemsByStage.get(i)) {
                item.setStageId(stages.get(i).getId());
                itemMapper.insert(item);
                itemCount++;
            }
        }
        if (request.getTitle() != null && !request.getTitle().isBlank()) {
            plan.setTitle(truncate(request.getTitle().strip(), 128));
        }
        if (request.getSummary() != null && !request.getSummary().isBlank()) {
            plan.setSummary(truncate(request.getSummary().strip(), 512));
        }
        plan.setStageCount(stages.size());
        plan.setItemCount(itemCount);
        planMapper.updateById(plan);
        return detail(planId);
    }

    /** 学习/生成进度汇总：每个课时的路线状态、关联文档与学习状态 */
    public Map<String, Object> progress(Long planId) {
        TeachPlan plan = requireOwned(planId);
        List<TeachPlanStage> stages = stageMapper.selectList(Wrappers.<TeachPlanStage>lambdaQuery()
                .eq(TeachPlanStage::getPlanId, planId)
                .orderByAsc(TeachPlanStage::getSeq));
        List<TeachPlanItem> items = itemMapper.selectList(Wrappers.<TeachPlanItem>lambdaQuery()
                .eq(TeachPlanItem::getPlanId, planId)
                .orderByAsc(TeachPlanItem::getStageId)
                .orderByAsc(TeachPlanItem::getSeq));
        Map<Long, TeachLesson> lessonByItem = lessonsByItem(items.stream()
                .map(TeachPlanItem::getId).toList());

        // 惰性对账：按关联文档状态回写课时状态；GENERATING 下全部终态则路线收敛为 DONE
        boolean allTerminal = !items.isEmpty();
        for (TeachPlanItem item : items) {
            TeachLesson lesson = lessonByItem.get(item.getId());
            String derived = lesson == null ? "PENDING" : mapLessonToItemStatus(lesson.getStatus());
            if (lesson == null || !isTerminalLesson(lesson.getStatus())) {
                allTerminal = false;
            }
            if (!derived.equals(item.getStatus())) {
                item.setStatus(derived);
                itemMapper.updateById(item);
            }
        }
        String status = plan.getStatus();
        if (PlanStatus.GENERATING.name().equals(status) && allTerminal
                && planMapper.casUpdateStatus(planId, PlanStatus.GENERATING.name(),
                PlanStatus.DONE.name()) > 0) {
            status = PlanStatus.DONE.name();
            log.info("[teach-plan] 全部课时已生成完成，路线收敛为 DONE planId={}", planId);
        }

        int doneCount = 0;
        List<PlanStageVO> stageVOs = new ArrayList<>();
        Map<Long, List<TeachPlanItem>> byStage = items.stream()
                .collect(Collectors.groupingBy(TeachPlanItem::getStageId));
        for (TeachPlanStage stage : stages) {
            PlanStageVO stageVO = new PlanStageVO();
            stageVO.setId(stage.getId());
            stageVO.setSeq(stage.getSeq());
            stageVO.setTitle(stage.getTitle());
            stageVO.setObjective(stage.getObjective());
            stageVO.setOutcome(stage.getOutcome());
            stageVO.setEstHours(stage.getEstHours());
            List<PlanItemVO> itemVOs = new ArrayList<>();
            for (TeachPlanItem item : byStage.getOrDefault(stage.getId(), List.of())) {
                PlanItemVO itemVO = new PlanItemVO();
                itemVO.setId(item.getId());
                itemVO.setSeq(item.getSeq());
                itemVO.setTitle(item.getTitle());
                itemVO.setPoints(JsonUtils.parseList(item.getPoints(), String.class));
                itemVO.setPrereq(JsonUtils.parseList(item.getPrereq(), String.class));
                itemVO.setResourceTypes(JsonUtils.parseList(item.getResourceTypes(), String.class));
                itemVO.setStatus(item.getStatus());
                TeachLesson lesson = lessonByItem.get(item.getId());
                if (lesson != null) {
                    itemVO.setLessonId(lesson.getId());
                    itemVO.setLessonStatus(lesson.getStatus());
                    itemVO.setLearnStatus(lesson.getLearnStatus());
                }
                if ("DONE".equals(item.getStatus())) {
                    doneCount++;
                }
                itemVOs.add(itemVO);
            }
            stageVO.setItems(itemVOs);
            stageVOs.add(stageVO);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("planId", plan.getId());
        result.put("status", status);
        result.put("stageCount", stages.size());
        result.put("itemCount", items.size());
        result.put("doneItemCount", doneCount);
        result.put("stages", stageVOs);
        return result;
    }

    /** 删除路线：存在课时文档时拒绝（1412），随后清阶段/课时并逻辑删路线 */
    @Transactional
    public void delete(Long planId) {
        TeachPlan plan = requireOwned(planId);
        List<TeachPlanItem> items = itemMapper.selectList(Wrappers.<TeachPlanItem>lambdaQuery()
                .eq(TeachPlanItem::getPlanId, planId));
        if (!items.isEmpty()) {
            List<Long> itemIds = items.stream().map(TeachPlanItem::getId).toList();
            Long lessonCount = lessonMapper.selectCount(Wrappers.<TeachLesson>lambdaQuery()
                    .in(TeachLesson::getPlanItemId, itemIds));
            if (lessonCount != null && lessonCount > 0) {
                throw new BusinessException(ErrorCode.TEACH_PLAN_STATUS_ILLEGAL,
                        "路线下已有讲解文档，请先删除对应文档");
            }
        }
        itemMapper.delete(Wrappers.<TeachPlanItem>lambdaQuery().eq(TeachPlanItem::getPlanId, planId));
        stageMapper.delete(Wrappers.<TeachPlanStage>lambdaQuery().eq(TeachPlanStage::getPlanId, planId));
        planMapper.deleteById(planId);
        log.info("[teach-plan] 路线已删除 planId={}", planId);
    }

    /** 同 planItemId 的最新文档（按版本倒序取第一条）；itemIds 为空返回空表 */
    private Map<Long, TeachLesson> lessonsByItem(List<Long> itemIds) {
        if (itemIds.isEmpty()) {
            return Map.of();
        }
        return lessonMapper.selectList(Wrappers.<TeachLesson>lambdaQuery()
                        .in(TeachLesson::getPlanItemId, itemIds)
                        .orderByDesc(TeachLesson::getVersion))
                .stream()
                .collect(Collectors.toMap(TeachLesson::getPlanItemId, l -> l, (a, b) -> a));
    }

    /** 课时文档终态：DONE/PARTIAL/FAILED/CANCELED */
    private boolean isTerminalLesson(String lessonStatus) {
        return "DONE".equals(lessonStatus) || "PARTIAL".equals(lessonStatus)
                || "FAILED".equals(lessonStatus) || "CANCELED".equals(lessonStatus);
    }

    /** 文档状态 → 课时状态映射 */
    private String mapLessonToItemStatus(String lessonStatus) {
        return switch (lessonStatus == null ? "" : lessonStatus) {
            case "DONE" -> "DONE";
            case "PARTIAL" -> "PARTIAL";
            case "FAILED", "CANCELED" -> "FAILED";
            case "DRAFT" -> "PENDING";
            default -> "GENERATING";
        };
    }

    /** 用户编辑结构归一化：剔除空阶段/空课时、重排 seq、截断超长、封顶（与 LLM 归一化同规则） */
    private void normalizeEdit(PlanOutlineSaveRequest request, TeachPlan plan,
                               List<TeachPlanStage> stages, List<List<TeachPlanItem>> itemsByStage) {
        if (request.getStages() == null) {
            return;
        }
        int maxStages = Math.max(1, properties.getGeneration().getMaxPlanStages());
        int maxItems = Math.max(1, properties.getGeneration().getMaxPlanItems());
        int stageSeq = 0;
        int totalItems = 0;
        for (PlanOutlineSaveRequest.StageSpec stage : request.getStages()) {
            if (stage == null || stage.getTitle() == null || stage.getTitle().isBlank()
                    || stageSeq >= maxStages) {
                continue;
            }
            TeachPlanStage stageEntity = new TeachPlanStage();
            stageEntity.setTenantId(plan.getTenantId());
            stageEntity.setPlanId(plan.getId());
            stageEntity.setSeq(++stageSeq);
            stageEntity.setTitle(truncate(stage.getTitle(), 128));
            stageEntity.setObjective(truncate(stage.getObjective(), 512));
            stageEntity.setOutcome(truncate(stage.getOutcome(), 512));
            stageEntity.setEstHours(stage.getEstHours() == null ? null
                    : java.math.BigDecimal.valueOf(Math.max(0, stage.getEstHours())));
            stages.add(stageEntity);

            List<TeachPlanItem> stageItems = new ArrayList<>();
            int itemSeq = 0;
            if (stage.getItems() != null) {
                for (PlanOutlineSaveRequest.ItemSpec item : stage.getItems()) {
                    if (item == null || item.getTitle() == null || item.getTitle().isBlank()
                            || totalItems >= maxItems) {
                        continue;
                    }
                    TeachPlanItem itemEntity = new TeachPlanItem();
                    itemEntity.setTenantId(plan.getTenantId());
                    itemEntity.setPlanId(plan.getId());
                    itemEntity.setSeq(++itemSeq);
                    itemEntity.setTitle(truncate(item.getTitle(), 128));
                    itemEntity.setPoints(JsonUtils.toJson(item.getPoints() == null ? List.of() : item.getPoints()));
                    itemEntity.setPrereq(JsonUtils.toJson(item.getPrereq() == null ? List.of() : item.getPrereq()));
                    itemEntity.setResourceTypes(JsonUtils.toJson(
                            item.getResourceTypes() == null ? List.of("DOC", "CODE") : item.getResourceTypes()));
                    itemEntity.setStatus("PENDING");
                    stageItems.add(itemEntity);
                    totalItems++;
                }
            }
            itemsByStage.add(stageItems);
        }
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    public TeachPlan requireOwned(Long planId) {        TeachPlan plan = planMapper.selectOne(Wrappers.<TeachPlan>lambdaQuery()
                .eq(TeachPlan::getId, planId)
                .eq(TeachPlan::getTenantId, tenantId())
                .eq(TeachPlan::getUserId, userId()));
        if (plan == null) {
            throw new BusinessException(ErrorCode.TEACH_PLAN_NOT_FOUND);
        }
        return plan;
    }

    private PlanVO toVO(TeachPlan plan) {
        PlanVO vo = new PlanVO();
        vo.setId(plan.getId());
        vo.setGoalId(plan.getGoalId());
        vo.setTitle(plan.getTitle());
        vo.setSummary(plan.getSummary());
        vo.setLearnerLevel(plan.getLearnerLevel());
        vo.setStageCount(plan.getStageCount());
        vo.setItemCount(plan.getItemCount());
        vo.setStatus(plan.getStatus());
        vo.setVersion(plan.getVersion());

        List<TeachPlanStage> stages = stageMapper.selectList(Wrappers.<TeachPlanStage>lambdaQuery()
                .eq(TeachPlanStage::getPlanId, plan.getId())
                .orderByAsc(TeachPlanStage::getSeq));
        Map<Long, List<TeachPlanItem>> itemsByStage = itemMapper.selectList(
                        Wrappers.<TeachPlanItem>lambdaQuery()
                                .eq(TeachPlanItem::getPlanId, plan.getId())
                                .orderByAsc(TeachPlanItem::getStageId)
                                .orderByAsc(TeachPlanItem::getSeq))
                .stream()
                .collect(Collectors.groupingBy(TeachPlanItem::getStageId));

        List<PlanStageVO> stageVOs = new ArrayList<>();
        for (TeachPlanStage stage : stages) {
            PlanStageVO stageVO = new PlanStageVO();
            stageVO.setId(stage.getId());
            stageVO.setSeq(stage.getSeq());
            stageVO.setTitle(stage.getTitle());
            stageVO.setObjective(stage.getObjective());
            stageVO.setOutcome(stage.getOutcome());
            stageVO.setEstHours(stage.getEstHours());
            List<PlanItemVO> itemVOs = new ArrayList<>();
            for (TeachPlanItem item : itemsByStage.getOrDefault(stage.getId(), List.of())) {
                PlanItemVO itemVO = new PlanItemVO();
                itemVO.setId(item.getId());
                itemVO.setSeq(item.getSeq());
                itemVO.setTitle(item.getTitle());
                itemVO.setPoints(JsonUtils.parseList(item.getPoints(), String.class));
                itemVO.setPrereq(JsonUtils.parseList(item.getPrereq(), String.class));
                itemVO.setResourceTypes(JsonUtils.parseList(item.getResourceTypes(), String.class));
                itemVO.setStatus(item.getStatus());
                itemVOs.add(itemVO);
            }
            stageVO.setItems(itemVOs);
            stageVOs.add(stageVO);
        }
        vo.setStages(stageVOs);
        return vo;
    }

    /** TEACH-06：用户/租户并发限额（与文档生成一致） */
    private void checkActiveQuota(Long tenantId, Long userId) {
        TeachProperties.Generation config = properties.getGeneration();
        if (jobService.countActiveByUser(userId) >= config.getMaxActiveJobsPerUser()) {
            throw new BusinessException(ErrorCode.TEACH_JOB_CONCURRENCY_EXCEEDED, "已有任务进行中，请等待完成");
        }
        if (jobService.countActiveByTenant(tenantId) >= config.getMaxActiveJobsPerTenant()) {
            throw new BusinessException(ErrorCode.TEACH_JOB_CONCURRENCY_EXCEEDED, "当前租户任务较多，请稍后再试");
        }
    }

    private void publishAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private Long tenantId() {
        Long tenantId = UserContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return tenantId;
    }

    private Long userId() {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }
}
