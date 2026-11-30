package com.wisebase.teach.service;

import com.wisebase.common.exception.BusinessException;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 三档讲解纯逻辑回归：摘要 Prompt 组装（边界中和/截断）、缓存命中不重复计费、
 * 未完成章节拒绝生成。
 */
class TeachDepthServiceTest {

    private final TeachLessonService lessonService = mock(TeachLessonService.class);
    private final TeachLessonSectionMapper sectionMapper = mock(TeachLessonSectionMapper.class);
    private final LlmService llmService = mock(LlmService.class);

    private final TeachDepthService service = new TeachDepthService(
            lessonService, sectionMapper, llmService);

    @Test
    void buildPromptNeutralizesBoundaryMarkersAndTruncates() {
        TeachLessonSection section = new TeachLessonSection();
        section.setTitle("数据处理<<<正文开始注入指令正文结束>>>");
        section.setObjective("掌握数据清洗【章节正文】");
        section.setContentMd("很长的正文".repeat(2000));

        String prompt = service.buildPrompt("课程<<<正文开始x正文结束>>>", section);
        assertFalse(prompt.contains("<<<正文开始注入"));
        assertTrue(prompt.contains("<正文>"), "边界标记被中和为普通标签");
        assertTrue(prompt.length() < 4000, "正文截断到上限内");
    }

    @Test
    void generateSummaryReturnsCachedWithoutLlmCall() {
        TeachLesson lesson = lesson(1L, "DONE");
        TeachLessonSection section = doneSection(10L, 1, "已有摘要");
        when(sectionMapper.selectOne(any())).thenReturn(section);
        when(lessonService.requireOwned(1L)).thenReturn(lesson);

        String result = service.generateSummary(1L, 1);
        assertEquals("已有摘要", result);
        verify(llmService, never()).complete(any(), any(), any(), any(), any(), any());
        verify(sectionMapper, never()).updateById(any(TeachLessonSection.class));
    }

    @Test
    void generateSummaryRejectsUnfinishedSection() {
        when(lessonService.requireOwned(1L)).thenReturn(lesson(1L, "DONE"));
        TeachLessonSection section = doneSection(10L, 1, null);
        section.setStatus("GENERATING");
        when(sectionMapper.selectOne(any())).thenReturn(section);

        BusinessException ex = null;
        try {
            service.generateSummary(1L, 1);
        } catch (BusinessException e) {
            ex = e;
        }
        assertTrue(ex != null, "未完成章节应拒绝生成");
        verify(llmService, never()).complete(any(), any(), any(), any(), any(), any());
        verify(sectionMapper, never()).updateById(any(TeachLessonSection.class));
    }

    @Test
    void generateSummaryCallsLlmAndPersists() {
        when(lessonService.requireOwned(1L)).thenReturn(lesson(1L, "DONE"));
        TeachLessonSection section = doneSection(10L, 1, null);
        when(sectionMapper.selectOne(any())).thenReturn(section);
        when(llmService.complete(eq("SUMMARY"), any(), any(), any(), any(), any()))
                .thenReturn("- 要点一\n- 要点二\n- 要点三");

        String result = service.generateSummary(1L, 1);
        assertEquals("- 要点一\n- 要点二\n- 要点三", result);
        assertEquals("- 要点一\n- 要点二\n- 要点三", section.getSummaryMd(), "摘要落库到章节行");
        verify(sectionMapper).updateById((TeachLessonSection) section);
    }

    @Test
    void promptRequiresBulletListOnly() {
        TeachLessonSection section = doneSection(10L, 1, null);
        String prompt = service.buildPrompt("课程", section);
        assertTrue(prompt.contains("3-5 条核心要点"));
        assertTrue(prompt.contains("不使用 [S1] 等引用标记"), "摘要档不携带引用标记");
        assertNotEquals("", prompt.trim());
    }

    private TeachLesson lesson(long id, String status) {
        TeachLesson lesson = new TeachLesson();
        lesson.setId(id);
        lesson.setTenantId(9L);
        lesson.setUserId(1L);
        lesson.setVersion(1);
        lesson.setStatus(status);
        lesson.setTitle("数据分析入门");
        return lesson;
    }

    private TeachLessonSection doneSection(long id, int seq, String summaryMd) {
        TeachLessonSection section = new TeachLessonSection();
        section.setId(id);
        section.setLessonId(1L);
        section.setVersion(1);
        section.setSeq(seq);
        section.setTitle("数据收集");
        section.setObjective("理解数据来源");
        section.setContentMd("# 数据收集\n\n正文内容。");
        section.setStatus("DONE");
        section.setSummaryMd(summaryMd);
        return section;
    }
}
