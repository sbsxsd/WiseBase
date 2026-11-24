package com.wisebase.teach.service;

import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachJobStep;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.SectionStatus;
import com.wisebase.teach.enums.StepStatus;
import com.wisebase.teach.enums.StepType;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.mq.MqPublisher;
import com.wisebase.teach.mq.TeachMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 失败/取消任务重试：只重置未完成的步骤，事务提交后再投递消息。
 *
 * <p>先改状态再投递，避免消费者先完成收口、随后又被改回 RUNNING；
 * 消息版本取章节自身的 version，防止文档已重生成时版本错配。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JobRetryService {

    private final TeachJobService jobService;
    private final TeachLessonMapper lessonMapper;
    private final TeachLessonSectionMapper sectionMapper;
    private final MqPublisher mqPublisher;

    @Transactional
    public void retry(Long jobId) {
        TeachJob job = jobService.requireOwned(jobId);
        boolean retryable = JobStatus.FAILED.name().equals(job.getStatus())
                || JobStatus.PARTIAL.name().equals(job.getStatus())
                || JobStatus.CANCELED.name().equals(job.getStatus());
        if (!retryable) {
            throw new BusinessException(ErrorCode.TEACH_JOB_STATUS_ILLEGAL,
                    "只有失败/部分成功/已取消的任务可以重试");
        }
        TeachLesson lesson = job.getLessonId() == null ? null : lessonMapper.selectById(job.getLessonId());
        if (lesson == null) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_NOT_FOUND);
        }

        List<TeachMessage> messages = new ArrayList<>();
        for (TeachJobStep step : jobService.steps(jobId)) {
            if (StepStatus.DONE.name().equals(step.getStatus())) {
                continue;
            }
            if (StepType.SECTION.name().equals(step.getStepType()) && step.getRefId() != null) {
                TeachLessonSection section = sectionMapper.selectById(step.getRefId());
                if (section == null || !lesson.getVersion().equals(section.getVersion())
                        || SectionStatus.DONE.name().equals(section.getStatus())) {
                    continue;
                }
                jobService.resetStep(step);
                sectionMapper.resetForRetry(section.getId(), section.getVersion());
                messages.add(TeachMessage.builder()
                        .jobId(job.getId()).jobType(job.getJobType())
                        .goalId(job.getGoalId()).lessonId(lesson.getId())
                        .sectionId(section.getId()).seq(section.getSeq()).version(section.getVersion())
                        .tenantId(job.getTenantId()).userId(job.getUserId())
                        .build());
            } else if (StepType.RENDER.name().equals(step.getStepType())) {
                jobService.resetStep(step);
                messages.add(TeachMessage.builder()
                        .jobId(job.getId()).jobType(job.getJobType())
                        .goalId(job.getGoalId()).lessonId(lesson.getId())
                        .version(lesson.getVersion())
                        .tenantId(job.getTenantId()).userId(job.getUserId())
                        .reason("RETRY")
                        .build());
            } else if (StepType.OUTLINE.name().equals(step.getStepType())) {
                jobService.resetStep(step);
                messages.add(TeachMessage.builder()
                        .jobId(job.getId()).jobType(job.getJobType())
                        .goalId(job.getGoalId()).lessonId(lesson.getId())
                        .version(lesson.getVersion())
                        .tenantId(job.getTenantId()).userId(job.getUserId())
                        .build());
            }
        }
        if (messages.isEmpty()) {
            throw new BusinessException(ErrorCode.TEACH_JOB_STATUS_ILLEGAL, "没有可重试的步骤");
        }
        if (!jobService.markRetry(job)) {
            throw new BusinessException(ErrorCode.TEACH_JOB_STATUS_ILLEGAL, "任务状态已变化，请刷新后重试");
        }
        lessonMapper.reactivateForRetry(lesson.getId(), lesson.getVersion());

        for (TeachMessage message : messages) {
            publishAfterCommit(message);
        }
        log.info("[teach-retry] 已重新投递 jobId={}, messages={}", jobId, messages.size());
    }

    /** MQ 消息必须在事务提交后发送，避免消费者读不到已恢复的章节状态 */
    private void publishAfterCommit(TeachMessage message) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(message);
                }
            });
        } else {
            dispatch(message);
        }
    }

    private void dispatch(TeachMessage message) {
        if (StepType.OUTLINE.name().equals(message.getJobType())) {
            mqPublisher.publishPlan(message);
        } else if (message.getSectionId() != null) {
            mqPublisher.publishSection(message);
        } else {
            mqPublisher.publishRender(message);
        }
    }
}
