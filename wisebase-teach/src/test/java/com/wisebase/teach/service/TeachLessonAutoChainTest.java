package com.wisebase.teach.service;

import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.JobType;
import com.wisebase.teach.mapper.TeachLessonCitationMapper;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.mapper.TeachSourceMapper;
import com.wisebase.teach.mq.MqPublisher;
import com.wisebase.teach.mq.TeachMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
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
 * 路线课时自动链路回归：大纲完成后免人工确认，直接提交全文生成。
 */
class TeachLessonAutoChainTest {

    private final TeachLessonMapper lessonMapper = mock(TeachLessonMapper.class);
    private final TeachLessonSectionMapper sectionMapper = mock(TeachLessonSectionMapper.class);
    private final TeachLessonCitationMapper citationMapper = mock(TeachLessonCitationMapper.class);
    private final TeachSourceMapper sourceMapper = mock(TeachSourceMapper.class);
    private final WebSnapshotService webSnapshotService = mock(WebSnapshotService.class);
    private final TeachJobService jobService = mock(TeachJobService.class);
    private final MqPublisher mqPublisher = mock(MqPublisher.class);
    private final RenderService renderService = mock(RenderService.class);

    private final TeachLessonService service = new TeachLessonService(lessonMapper, sectionMapper,
            citationMapper, sourceMapper, webSnapshotService, null, jobService, mqPublisher,
            new TeachProperties(), renderService);

    private TeachLesson planItemLesson() {
        TeachLesson lesson = new TeachLesson();
        lesson.setId(7001L);
        lesson.setTenantId(2L);
        lesson.setUserId(3L);
        lesson.setGoalId(9L);
        lesson.setPlanItemId(1L);
        lesson.setStatus("OUTLINE_READY");
        lesson.setVersion(1);
        lesson.setOutline("[{\"seq\":1,\"title\":\"概念\",\"objective\":\"理解\"},"
                + "{\"seq\":2,\"title\":\"实践\",\"objective\":\"上手\"}]");
        return lesson;
    }

    private TeachJob queuedJob() {
        TeachJob job = new TeachJob();
        job.setId(8001L);
        job.setLessonId(7001L);
        job.setJobType(JobType.LESSON.name());
        job.setStatus(JobStatus.QUEUED.name());
        return job;
    }

    @Test
    void autoGenerateConfirmsOutlineAndSubmitsLessonJob() {
        when(lessonMapper.selectById(7001L)).thenReturn(planItemLesson());
        when(lessonMapper.confirmOutline(7001L, 1)).thenReturn(1);
        when(sectionMapper.selectCount(any())).thenReturn(0L);
        when(jobService.createJob(eq(2L), eq(3L), eq(9L), eq(null), eq(7001L),
                eq(JobType.LESSON.name()), eq("lesson-7001-v1"), eq(4), anyLong()))
                .thenReturn(queuedJob());
        when(sectionMapper.insert(any(com.wisebase.teach.entity.TeachLessonSection.class)))
                .thenAnswer(inv -> {
                    ((com.wisebase.teach.entity.TeachLessonSection) inv.getArgument(0)).setId(900L);
                    return 1;
                });

        service.autoGenerateForPlanItem(7001L);

        verify(lessonMapper).confirmOutline(7001L, 1);
        verify(sectionMapper, times(2)).insert(any(com.wisebase.teach.entity.TeachLessonSection.class));
        // 章节 2 个 + 全局审校 + 渲染 = 4 步
        verify(jobService, times(4)).addStep(eq(2L), eq(8001L), anyInt(), any(), anyLong(), any());
        ArgumentCaptor<TeachMessage> captor = ArgumentCaptor.forClass(TeachMessage.class);
        verify(mqPublisher).publishPlan(captor.capture());
        assertEquals(JobType.LESSON.name(), captor.getValue().getJobType());
        assertEquals(7001L, captor.getValue().getLessonId());
    }

    @Test
    void ignoresNonPlanItemLesson() {
        TeachLesson lesson = planItemLesson();
        lesson.setPlanItemId(null);
        when(lessonMapper.selectById(7001L)).thenReturn(lesson);

        service.autoGenerateForPlanItem(7001L);

        verify(lessonMapper, never()).confirmOutline(anyLong(), anyInt());
        verify(mqPublisher, never()).publishPlan(any());
    }

    @Test
    void ignoresWhenConfirmOutlineCasMisses() {
        when(lessonMapper.selectById(7001L)).thenReturn(planItemLesson());
        when(lessonMapper.confirmOutline(7001L, 1)).thenReturn(0);

        service.autoGenerateForPlanItem(7001L);

        verify(jobService, never()).createJob(any(), any(), any(), any(), any(), any(),
                any(), anyInt(), any());
        assertNotNull(sectionMapper);
    }

    @Test
    void outlineForPlanItemRejectsNonPlanItemLesson() {
        TeachLesson lesson = planItemLesson();
        lesson.setPlanItemId(null);
        lesson.setStatus("DRAFT");
        when(lessonMapper.selectOne(any())).thenReturn(lesson);
        com.wisebase.common.context.UserContext.set(
                new com.wisebase.common.context.UserContext.LoginUser(3L, 2L, "tester", "USER"));
        try {
            org.junit.jupiter.api.Assertions.assertThrows(
                    com.wisebase.common.exception.BusinessException.class,
                    () -> service.outlineForPlanItem(7001L));
        } finally {
            com.wisebase.common.context.UserContext.clear();
        }
    }
}
