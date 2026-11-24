package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachJobStep;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.LessonStatus;
import com.wisebase.teach.enums.SectionStatus;
import com.wisebase.teach.enums.StepType;
import com.wisebase.teach.mapper.TeachLessonCitationMapper;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.mq.TeachMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 整篇渲染：汇总章节 → HTML → 任务收口。
 *
 * <p>渲染是不可重入的终态动作：任务已终态/已取消直接返回；文档状态与统计
 * 用带 version 与 status 条件的单条 SQL 收口，取消后不会被晚到的渲染覆盖。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LessonRenderService {

    private static final String RENDER_LOCK = "teach:lesson:%d:render-lock";

    private final TeachLessonMapper lessonMapper;
    private final TeachLessonSectionMapper sectionMapper;
    private final TeachLessonCitationMapper citationMapper;
    private final TeachJobService jobService;
    private final RenderService renderService;
    private final StringRedisTemplate redisTemplate;

    public void render(TeachMessage message) {
        TeachLesson lesson = lessonMapper.selectById(message.getLessonId());
        if (lesson == null) {
            jobService.markFailed(message.getJobId(), "文档不存在");
            return;
        }
        if (!lesson.getVersion().equals(message.getVersion())) {
            log.info("[teach-render] 忽略过期版本 lessonId={}, msgVersion={}, current={}",
                    lesson.getId(), message.getVersion(), lesson.getVersion());
            return;
        }
        TeachJob job = jobService.require(message.getJobId());
        if (isTerminal(job.getStatus())) {
            log.info("[teach-render] 任务已终态/取消，跳过 jobId={}, status={}", job.getId(), job.getStatus());
            return;
        }
        if (LessonStatus.CANCELED.name().equals(lesson.getStatus())) {
            return;
        }
        if (!jobService.markRunning(job, "RENDER")) {
            return;
        }
        if (lessonMapper.markRendering(lesson.getId(), lesson.getVersion()) == 0) {
            log.info("[teach-render] 文档已取消，跳过 lessonId={}", lesson.getId());
            return;
        }

        TeachJobStep renderStep = jobService.findStep(job.getId(), StepType.RENDER, lesson.getId());
        jobService.stepRunning(renderStep);

        long start = System.currentTimeMillis();
        try {
            List<TeachLessonSection> sections = sectionMapper.selectList(
                    Wrappers.<TeachLessonSection>lambdaQuery()
                            .eq(TeachLessonSection::getLessonId, lesson.getId())
                            .eq(TeachLessonSection::getVersion, lesson.getVersion())
                            .orderByAsc(TeachLessonSection::getSeq));

            String html = renderService.assemble(lesson, sections);
            boolean anyDone = sections.stream()
                    .anyMatch(s -> SectionStatus.DONE.name().equals(s.getStatus()));
            boolean anyIncomplete = sections.stream()
                    .anyMatch(s -> !SectionStatus.DONE.name().equals(s.getStatus()));

            int wordCount = sections.stream()
                    .filter(s -> s.getContentMd() != null)
                    .mapToInt(s -> s.getContentMd().length())
                    .sum();
            int genMs = (int) (System.currentTimeMillis() - start);

            String status = !anyDone ? LessonStatus.FAILED.name()
                    : anyIncomplete ? LessonStatus.PARTIAL.name() : LessonStatus.DONE.name();
            int rows = lessonMapper.finishRender(lesson.getId(), lesson.getVersion(), status,
                    (long) html.getBytes(StandardCharsets.UTF_8).length, wordCount,
                    citationMapper.countDistinctSources(lesson.getId(), lesson.getVersion()),
                    citationMapper.countByLessonVersion(lesson.getId(), lesson.getVersion()), genMs);
            if (rows == 0) {
                log.info("[teach-render] 文档已取消或版本变更，丢弃渲染结果 lessonId={}", lesson.getId());
                jobService.markFailed(job.getId(), "文档版本已变更或任务已取消");
                return;
            }

            jobService.stepDone(renderStep, 0L, genMs);
            jobService.refreshProgress(job.getId());
            if (LessonStatus.FAILED.name().equals(status)) {
                jobService.markFailed(job.getId(), "全部章节生成失败");
            } else {
                jobService.markDone(job.getId(), anyIncomplete, anyIncomplete ? "部分章节生成失败" : null);
            }
            log.info("[teach-render] 完成 lessonId={}, status={}, sections={}",
                    lesson.getId(), status, sections.size());
        } catch (Exception e) {
            jobService.stepFailed(renderStep, e.getMessage(), (int) (System.currentTimeMillis() - start));
            lessonMapper.updateStatusIfNotCanceled(lesson.getId(), lesson.getVersion(), LessonStatus.FAILED.name());
            jobService.markFailed(job.getId(), "渲染失败：" + e.getMessage());
            log.error("[teach-render] 失败 lessonId={}", lesson.getId(), e);
        } finally {
            try {
                redisTemplate.delete(String.format(RENDER_LOCK, lesson.getId()));
            } catch (Exception ignored) {
                // 锁释放失败不影响渲染结果，等待 TTL 自动过期
            }
        }
    }

    private boolean isTerminal(String status) {
        return JobStatus.DONE.name().equals(status)
                || JobStatus.PARTIAL.name().equals(status)
                || JobStatus.FAILED.name().equals(status)
                || JobStatus.CANCELED.name().equals(status);
    }
}
