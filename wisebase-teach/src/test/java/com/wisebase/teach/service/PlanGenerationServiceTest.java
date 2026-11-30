package com.wisebase.teach.service;

import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.dto.PlanDraft;
import com.wisebase.teach.entity.TeachGoal;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachJobStep;
import com.wisebase.teach.entity.TeachPlan;
import com.wisebase.teach.entity.TeachPlanItem;
import com.wisebase.teach.entity.TeachPlanStage;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.StepType;
import com.wisebase.teach.mapper.TeachGoalMapper;
import com.wisebase.teach.mapper.TeachPlanItemMapper;
import com.wisebase.teach.mapper.TeachPlanMapper;
import com.wisebase.teach.mapper.TeachPlanStageMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 学习路线规划：LLM 失败兜底、结构归一化与版本守卫。
 */
class PlanGenerationServiceTest {

    private final TeachPlanMapper planMapper = mock(TeachPlanMapper.class);
    private final TeachPlanStageMapper stageMapper = mock(TeachPlanStageMapper.class);
    private final TeachPlanItemMapper itemMapper = mock(TeachPlanItemMapper.class);
    private final TeachGoalMapper goalMapper = mock(TeachGoalMapper.class);
    private final TeachJobService jobService = mock(TeachJobService.class);
    private final LlmService llmService = mock(LlmService.class);

    private PlanGenerationService service() {
        return new PlanGenerationService(planMapper, stageMapper, itemMapper, goalMapper,
                jobService, llmService, new TeachProperties());
    }

    private TeachPlan plan() {
        TeachPlan plan = new TeachPlan();
        plan.setId(6001L);
        plan.setTenantId(2L);
        plan.setUserId(3L);
        plan.setGoalId(9L);
        plan.setTitle("AI 全栈开发");
        plan.setStatus("DRAFT");
        plan.setVersion(1);
        return plan;
    }

    private void stubJobFlow(TeachPlan plan) {
        TeachJob job = new TeachJob();
        job.setId(5001L);
        job.setStatus(JobStatus.QUEUED.name());
        when(jobService.require(5001L)).thenReturn(job);
        when(jobService.markRunning(any(TeachJob.class), eq("PLAN"))).thenReturn(true);
        when(jobService.findStep(eq(5001L), eq(StepType.PLAN), eq(plan.getId())))
                .thenReturn(new TeachJobStep());
        when(planMapper.selectById(plan.getId())).thenReturn(plan);
        when(goalMapper.selectById(plan.getGoalId())).thenReturn(new TeachGoal());
        when(llmService.complete(any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("llm 不可用"));
    }

    @Test
    void llmFailureFallsBackToGenericRouteAndPersists() {
        TeachPlan plan = plan();
        stubJobFlow(plan);
        when(planMapper.saveGeneration(eq(plan.getId()), eq(1), any(), any(), anyInt(), anyInt()))
                .thenReturn(1);
        // 阶段自增 ID 回填，用于课时挂载
        when(stageMapper.insert(any(TeachPlanStage.class))).thenAnswer(inv -> {
            TeachPlanStage stage = inv.getArgument(0);
            stage.setId(1000L + stage.getSeq());
            return 1;
        });
        when(itemMapper.insert(any(TeachPlanItem.class))).thenReturn(1);

        service().generate(job());

        verify(stageMapper, times(3)).insert(any(TeachPlanStage.class));
        verify(itemMapper, times(6)).insert(any(TeachPlanItem.class));
        ArgumentCaptor<TeachPlanItem> captor = ArgumentCaptor.forClass(TeachPlanItem.class);
        verify(itemMapper, times(6)).insert(captor.capture());
        // 课时必须挂到阶段 ID（表约束 stage_id 非空）
        captor.getAllValues().forEach(item -> assertNotNull(item.getStageId()));
        verify(planMapper).saveGeneration(eq(plan.getId()), eq(1), any(), contains("三阶段"),
                eq(3), eq(6));
        verify(jobService).markDone(5001L, false, null);
    }

    @Test
    void versionChangedDiscardsGenerationResult() {
        TeachPlan plan = plan();
        stubJobFlow(plan);
        when(planMapper.saveGeneration(eq(plan.getId()), eq(1), any(), any(), anyInt(), anyInt()))
                .thenReturn(0);

        service().generate(job());

        verify(jobService, never()).markDone(anyLong(), anyBoolean(), any());
        verify(jobService, never()).stepDone(any(), anyLong(), anyInt());
    }

    @Test
    void normalizeResequencesCapsAndFiltersResourceTypes() {
        TeachProperties props = new TeachProperties();
        PlanGenerationService service = new PlanGenerationService(planMapper, stageMapper,
                itemMapper, goalMapper, jobService, llmService, props);

        PlanDraft draft = new PlanDraft();
        draft.setTitle("路线");
        List<PlanDraft.Stage> stages = new ArrayList<>();
        for (int s = 0; s < 8; s++) {
            PlanDraft.Stage stage = new PlanDraft.Stage();
            stage.setSeq(s + 1);
            // 第 4 个阶段无标题，应被剔除；其余阶段带 3 个课时（其中 1 个无标题被剔除）
            stage.setTitle(s == 3 ? null : "阶段 " + (s + 1));
            List<PlanDraft.Item> items = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                PlanDraft.Item item = new PlanDraft.Item();
                item.setSeq(i + 1);
                item.setTitle(i == 2 ? null : "课时 " + (i + 1));
                item.setResourceTypes(List.of("VIDEO"));
                items.add(item);
            }
            stage.setItems(items);
            stages.add(stage);
        }
        draft.setStages(stages);

        TeachPlan plan = plan();
        List<TeachPlanStage> stageEntities = new ArrayList<>();
        List<List<TeachPlanItem>> itemsByStage = new ArrayList<>();
        service.normalize(draft, plan, stageEntities, itemsByStage);

        assertEquals(5, stageEntities.size(), "阶段数封顶 maxPlanStages");
        stageEntities.forEach(stage -> {
            assertNotNull(stage.getSeq());
            assertTrue(stage.getSeq() >= 1);
            assertNull(stage.getObjective(), "未提供目标时不填充");
        });
        int totalItems = itemsByStage.stream().mapToInt(List::size).sum();
        assertEquals(10, totalItems, "7 个有效阶段 × 2 个有效课时，封顶后 10");
        itemsByStage.stream().flatMap(List::stream).forEach(item -> {
            assertEquals("PENDING", item.getStatus());
            assertEquals("[\"DOC\",\"CODE\"]", item.getResourceTypes(),
                    "全部非法的资源类型回退为文档+代码");
        });
    }

    private TeachJob job() {
        TeachJob job = new TeachJob();
        job.setId(5001L);
        job.setPlanId(6001L);
        job.setJobType("PLAN");
        return job;
    }
}
