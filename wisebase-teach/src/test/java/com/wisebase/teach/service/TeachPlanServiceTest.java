package com.wisebase.teach.service;

import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.entity.TeachGoal;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachPlan;
import com.wisebase.teach.entity.TeachPlanItem;
import com.wisebase.teach.enums.GoalStatus;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.JobType;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachPlanItemMapper;
import com.wisebase.teach.mapper.TeachPlanMapper;
import com.wisebase.teach.mapper.TeachPlanStageMapper;
import com.wisebase.teach.mq.MqPublisher;
import com.wisebase.teach.mq.TeachMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 学习路线服务：生成入口状态机（目标确认门禁、并发限额、重规划覆盖）。
 */
class TeachPlanServiceTest {

    private final TeachPlanMapper planMapper = mock(TeachPlanMapper.class);
    private final TeachPlanStageMapper stageMapper = mock(TeachPlanStageMapper.class);
    private final TeachPlanItemMapper itemMapper = mock(TeachPlanItemMapper.class);
    private final TeachGoalService goalService = mock(TeachGoalService.class);
    private final TeachJobService jobService = mock(TeachJobService.class);
    private final TeachLessonMapper lessonMapper = mock(TeachLessonMapper.class);
    private final TeachLessonService lessonService = mock(TeachLessonService.class);
    private final MqPublisher mqPublisher = mock(MqPublisher.class);

    private final TeachPlanService service = new TeachPlanService(planMapper, stageMapper,
            itemMapper, goalService, jobService, lessonMapper, lessonService, mqPublisher,
            new TeachProperties());

    @BeforeEach
    void login() {
        UserContext.set(new UserContext.LoginUser(3L, 2L, "tester", "USER"));
    }

    @AfterEach
    void logout() {
        UserContext.clear();
    }

    private TeachGoal goal(String status) {
        TeachGoal goal = new TeachGoal();
        goal.setId(9L);
        goal.setTenantId(2L);
        goal.setUserId(3L);
        goal.setTitle("学习 AI 全栈");
        goal.setTopic("AI 全栈开发");
        goal.setLearnerLevel("零基础");
        goal.setStatus(status);
        return goal;
    }

    private TeachPlan plan(String status) {
        TeachPlan plan = new TeachPlan();
        plan.setId(6001L);
        plan.setTenantId(2L);
        plan.setUserId(3L);
        plan.setGoalId(9L);
        plan.setStatus(status);
        plan.setVersion(1);
        plan.setStageCount(3);
        plan.setItemCount(6);
        return plan;
    }

    @Test
    void createPlanSubmitsPlanJobForConfirmedGoal() {
        when(goalService.requireOwned(9L)).thenReturn(goal(GoalStatus.CONFIRMED.name()));
        when(jobService.countActiveByUser(3L)).thenReturn(0L);
        when(jobService.countActiveByTenant(2L)).thenReturn(0L);
        when(planMapper.selectOne(any())).thenReturn(null);
        when(planMapper.insert(any(TeachPlan.class))).thenAnswer(inv -> {
            ((TeachPlan) inv.getArgument(0)).setId(6001L);
            return 1;
        });
        when(jobService.createJob(eq(2L), eq(3L), eq(9L), eq(6001L), eq(null),
                eq(JobType.PLAN.name()), any(), eq(1), any())).thenReturn(queuedJob());

        Map<String, Object> result = service.createPlan(9L);

        assertEquals(6001L, result.get("planId"));
        assertEquals(5001L, result.get("jobId"));
        ArgumentCaptor<TeachMessage> captor = ArgumentCaptor.forClass(TeachMessage.class);
        verify(mqPublisher).publishPlan(captor.capture());
        assertEquals(JobType.PLAN.name(), captor.getValue().getJobType());
        assertEquals(6001L, captor.getValue().getPlanId());
        assertEquals(1, captor.getValue().getVersion());
    }

    @Test
    void createPlanRejectsUnconfirmedGoal() {
        when(goalService.requireOwned(9L)).thenReturn(goal(GoalStatus.READY.name()));

        assertThrows(BusinessException.class, () -> service.createPlan(9L));
        verify(mqPublisher, never()).publishPlan(any());
    }

    @Test
    void createPlanRejectsWhenConfirmedPlanExists() {
        when(goalService.requireOwned(9L)).thenReturn(goal(GoalStatus.CONFIRMED.name()));
        when(jobService.countActiveByUser(3L)).thenReturn(0L);
        when(jobService.countActiveByTenant(2L)).thenReturn(0L);
        when(planMapper.selectOne(any())).thenReturn(plan("CONFIRMED"));

        assertThrows(BusinessException.class, () -> service.createPlan(9L));
    }

    @Test
    void confirmRequiresGeneratedItems() {
        when(planMapper.selectOne(any())).thenReturn(plan("DRAFT"));
        // itemCount 未生成
        TeachPlan empty = plan("DRAFT");
        empty.setItemCount(0);
        when(planMapper.selectOne(any())).thenReturn(empty);

        assertThrows(BusinessException.class, () -> service.confirm(6001L));
        verify(planMapper, never()).casUpdateStatus(any(), any(), any());
    }

    @Test
    void confirmTransitionsDraftToConfirmed() {
        when(planMapper.selectOne(any())).thenReturn(plan("DRAFT"));
        when(planMapper.casUpdateStatus(6001L, "DRAFT", "CONFIRMED")).thenReturn(1);

        service.confirm(6001L);

        verify(planMapper).casUpdateStatus(6001L, "DRAFT", "CONFIRMED");
    }

    @Test
    void deleteRejectsWhenLessonsExist() {
        when(planMapper.selectOne(any())).thenReturn(plan("CONFIRMED"));
        TeachPlanItem item = new TeachPlanItem();
        item.setId(1L);
        when(itemMapper.selectList(any())).thenReturn(List.of(item));
        when(lessonMapper.selectCount(any())).thenReturn(1L);

        assertThrows(BusinessException.class, () -> service.delete(6001L));
        verify(planMapper, never()).deleteById(6001L);
    }

    @Test
    void deleteRemovesStructureWhenNoLessons() {
        when(planMapper.selectOne(any())).thenReturn(plan("CONFIRMED"));
        when(itemMapper.selectList(any())).thenReturn(List.of());
        when(lessonMapper.selectCount(any())).thenReturn(0L);

        service.delete(6001L);

        verify(itemMapper).delete(any());
        verify(stageMapper).delete(any());
        verify(planMapper).deleteById(6001L);
    }

    @Test
    void requireOwnedChecksTenantAndUser() {
        when(planMapper.selectOne(any())).thenReturn(null);

        BusinessException e = assertThrows(BusinessException.class, () -> service.detail(6001L));
        assertTrue(e.getMessage().contains("学习路线不存在") || e.getCode() == 1411,
                "跨租户/不存在一律按 1411 处理");
    }

    @Test
    void generateLessonsRejectsDraftPlan() {
        when(planMapper.selectOne(any())).thenReturn(plan("DRAFT"));

        assertThrows(BusinessException.class,
                () -> service.generateLessons(6001L, new com.wisebase.teach.dto.PlanGenerateRequest()));
        verify(lessonService, never()).create(any());
    }

    @Test
    void generateLessonsSkipsItemsWithExistingLesson() {
        when(planMapper.selectOne(any())).thenReturn(plan("CONFIRMED"));
        TeachPlanItem item1 = item(1L);
        TeachPlanItem item2 = item(2L);
        when(itemMapper.selectList(any())).thenReturn(List.of(item1, item2));
        TeachLesson lesson = new TeachLesson();
        lesson.setId(7001L);
        lesson.setPlanItemId(1L);
        when(lessonMapper.selectList(any())).thenReturn(List.of(lesson));
        when(planMapper.casUpdateStatus(6001L, "CONFIRMED", "GENERATING")).thenReturn(1);
        com.wisebase.teach.dto.LessonVO vo = new com.wisebase.teach.dto.LessonVO();
        vo.setId(7002L);
        when(lessonService.create(any(com.wisebase.teach.dto.CreateLessonRequest.class))).thenReturn(vo);
        when(lessonService.outlineForPlanItem(7002L)).thenReturn(5002L);

        Map<String, Object> result = service.generateLessons(6001L, null);

        assertEquals(1, result.get("createdCount"), "已有文档的课时跳过");
        assertEquals(1, result.get("existingCount"));
        verify(lessonService, times(1)).create(any(com.wisebase.teach.dto.CreateLessonRequest.class));
        verify(lessonService).outlineForPlanItem(7002L);
        verify(planMapper).casUpdateStatus(6001L, "CONFIRMED", "GENERATING");
    }

    @Test
    void generateLessonsRejectsForeignItemIds() {
        when(planMapper.selectOne(any())).thenReturn(plan("CONFIRMED"));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L)));
        com.wisebase.teach.dto.PlanGenerateRequest request = new com.wisebase.teach.dto.PlanGenerateRequest();
        request.setItemIds(List.of(999L));

        assertThrows(BusinessException.class, () -> service.generateLessons(6001L, request));
    }

    @Test
    void progressReconcilesPlanToDoneWhenAllLessonsTerminal() {
        TeachPlan generating = plan("GENERATING");
        when(planMapper.selectOne(any())).thenReturn(generating);
        TeachPlanItem item = item(1L);
        item.setStatus("GENERATING");
        when(itemMapper.selectList(any())).thenReturn(List.of(item));
        com.wisebase.teach.entity.TeachPlanStage stageEntity = new com.wisebase.teach.entity.TeachPlanStage();
        stageEntity.setId(100L);
        stageEntity.setSeq(1);
        when(stageMapper.selectList(any())).thenReturn(List.of(stageEntity));
        TeachLesson lesson = new TeachLesson();
        lesson.setId(7001L);
        lesson.setPlanItemId(1L);
        lesson.setStatus("DONE");
        lesson.setLearnStatus("NOT_STARTED");
        when(lessonMapper.selectList(any())).thenReturn(List.of(lesson));
        when(planMapper.casUpdateStatus(6001L, "GENERATING", "DONE")).thenReturn(1);

        Map<String, Object> result = service.progress(6001L);

        assertEquals("DONE", result.get("status"), "全部课时终态后路线收敛为 DONE");
        assertEquals(1, result.get("doneItemCount"));
        assertEquals("DONE", item.getStatus(), "课时状态按文档状态回写");
        verify(itemMapper).updateById(item);
    }

    @Test
    void saveOutlineRejectsWhenLessonsExist() {
        when(planMapper.selectOne(any())).thenReturn(plan("DRAFT"));
        TeachPlanItem item = item(1L);
        when(itemMapper.selectList(any())).thenReturn(List.of(item));
        when(lessonMapper.selectCount(any())).thenReturn(1L);
        com.wisebase.teach.dto.PlanOutlineSaveRequest request =
                new com.wisebase.teach.dto.PlanOutlineSaveRequest();

        assertThrows(BusinessException.class, () -> service.saveOutline(6001L, request));
    }

    @Test
    void saveOutlineReplacesStructureForDraftPlan() {
        when(planMapper.selectOne(any())).thenReturn(plan("DRAFT"));
        when(itemMapper.selectList(any())).thenReturn(List.of());
        when(lessonMapper.selectCount(any())).thenReturn(0L);
        when(stageMapper.insert(any(com.wisebase.teach.entity.TeachPlanStage.class))).thenAnswer(inv -> {
            ((com.wisebase.teach.entity.TeachPlanStage) inv.getArgument(0)).setId(100L);
            return 1;
        });
        when(itemMapper.insert(any(com.wisebase.teach.entity.TeachPlanItem.class))).thenReturn(1);
        com.wisebase.teach.dto.PlanOutlineSaveRequest request =
                new com.wisebase.teach.dto.PlanOutlineSaveRequest();
        request.setTitle("新标题");
        com.wisebase.teach.dto.PlanOutlineSaveRequest.StageSpec stage =
                new com.wisebase.teach.dto.PlanOutlineSaveRequest.StageSpec();
        stage.setTitle("第一阶段");
        com.wisebase.teach.dto.PlanOutlineSaveRequest.ItemSpec spec =
                new com.wisebase.teach.dto.PlanOutlineSaveRequest.ItemSpec();
        spec.setTitle("第一课");
        stage.setItems(List.of(spec));
        request.setStages(List.of(stage));
        when(planMapper.selectOne(any())).thenReturn(plan("DRAFT"));
        when(stageMapper.selectList(any())).thenReturn(List.of());
        when(itemMapper.selectList(any())).thenReturn(List.of());

        service.saveOutline(6001L, request);

        verify(stageMapper).insert(any(com.wisebase.teach.entity.TeachPlanStage.class));
        verify(itemMapper).insert(any(com.wisebase.teach.entity.TeachPlanItem.class));
        verify(planMapper).updateById(any(com.wisebase.teach.entity.TeachPlan.class));
    }

    private TeachPlanItem item(Long id) {
        TeachPlanItem item = new TeachPlanItem();
        item.setId(id);
        item.setPlanId(6001L);
        item.setStageId(100L);
        item.setSeq(1);
        item.setTitle("课时 " + id);
        item.setStatus("PENDING");
        return item;
    }

    private TeachJob queuedJob() {
        TeachJob job = new TeachJob();
        job.setId(5001L);
        job.setGoalId(9L);
        job.setPlanId(6001L);
        job.setJobType(JobType.PLAN.name());
        job.setStatus(JobStatus.QUEUED.name());
        return job;
    }
}
