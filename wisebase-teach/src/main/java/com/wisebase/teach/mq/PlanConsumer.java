package com.wisebase.teach.mq;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.teach.config.RabbitConfig;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.JobType;
import com.wisebase.teach.enums.SectionStatus;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.service.OutlineGenerationService;
import com.wisebase.teach.service.PlanGenerationService;
import com.wisebase.teach.service.TeachJobService;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.List;

/** 路线规划 / 大纲 / 整篇生成初始化消费者 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PlanConsumer {

    private final TeachJobService jobService;
    private final TeachLessonMapper lessonMapper;
    private final TeachLessonSectionMapper sectionMapper;
    private final OutlineGenerationService outlineGenerationService;
    private final PlanGenerationService planGenerationService;
    private final MqPublisher mqPublisher;

    @RabbitListener(queues = RabbitConfig.PLAN_QUEUE)
    public void onMessage(String payload) {
        try {
            TeachMessage message = JsonUtils.parse(payload, TeachMessage.class);
            if (message == null || message.getJobId() == null) {
                log.warn("[teach-plan] 非法消息：{}", payload);
                return;
            }
            TeachJob job = jobService.require(message.getJobId());
            if (JobStatus.CANCELED.name().equals(job.getStatus())) {
                return;
            }
            if (JobType.PLAN.name().equals(message.getJobType())) {
                planGenerationService.generate(job);
                return;
            }
            if (JobType.OUTLINE.name().equals(message.getJobType())) {
                outlineGenerationService.generate(job);
                return;
            }
            if (JobType.LESSON.name().equals(message.getJobType())) {
                startLesson(job, message);
                return;
            }
            log.info("[teach-plan] 暂不处理的 jobType={}, jobId={}", message.getJobType(), job.getId());
        } catch (Exception e) {
            log.error("[teach-plan] 消费失败 payload={}", payload, e);
            throw new AmqpRejectAndDontRequeueException("plan consume failed", e);
        }
    }

    private void startLesson(TeachJob job, TeachMessage message) {
        TeachLesson lesson = lessonMapper.selectById(message.getLessonId());
        if (lesson == null) {
            jobService.markFailed(job.getId(), "文档不存在");
            return;
        }
        if (message.getVersion() != null && !lesson.getVersion().equals(message.getVersion())) {
            log.info("[teach-plan] 忽略过期版本 jobId={}, msgVersion={}, current={}",
                    job.getId(), message.getVersion(), lesson.getVersion());
            return;
        }
        if (!jobService.markRunning(job, "GENERATE")) {
            log.info("[teach-plan] 任务已取消/终态，停止下发章节 jobId={}", job.getId());
            return;
        }
        List<TeachLessonSection> sections = sectionMapper.selectList(
                Wrappers.<TeachLessonSection>lambdaQuery()
                        .eq(TeachLessonSection::getLessonId, lesson.getId())
                        .eq(TeachLessonSection::getVersion, lesson.getVersion())
                        .orderByAsc(TeachLessonSection::getSeq));
        if (sections.isEmpty()) {
            jobService.markFailed(job.getId(), "没有可生成的章节");
            return;
        }
        for (TeachLessonSection section : sections) {
            if (!SectionStatus.PENDING.name().equals(section.getStatus())) {
                continue;
            }
            mqPublisher.publishSection(TeachMessage.builder()
                    .jobId(job.getId()).jobType(job.getJobType())
                    .goalId(lesson.getGoalId()).lessonId(lesson.getId())
                    .sectionId(section.getId()).seq(section.getSeq()).version(lesson.getVersion())
                    .tenantId(lesson.getTenantId()).userId(lesson.getUserId())
                    .build());
        }
    }
}
