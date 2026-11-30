package com.wisebase.teach.service;

import com.wisebase.common.exception.BusinessException;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 导出纯逻辑回归：Markdown 拼接（占位/摘要）、PDF 样式替换、格式与状态校验。
 */
class TeachExportServiceTest {

    private final TeachLessonService lessonService = mock(TeachLessonService.class);
    private final RenderService renderService = new RenderService();

    private final TeachExportService service = new TeachExportService(lessonService, renderService);

    @Test
    void buildMarkdownJoinsSectionsAndPlaceholder() {
        TeachLesson lesson = lesson("数据分析入门", "副标题");
        List<TeachLessonSection> sections = new ArrayList<>();
        sections.add(doneSection(1, "# 数据收集\n\n正文A"));
        TeachLessonSection failed = doneSection(2, null);
        failed.setStatus("FAILED");
        failed.setError("模型超时");
        sections.add(failed);

        String md = service.buildMarkdown(lesson, sections);
        assertTrue(md.startsWith("# 数据分析入门"));
        assertTrue(md.contains("## 1. 章节1"));
        assertTrue(md.contains("## 2. 章节2"));
        assertTrue(md.contains("正文A"));
        assertTrue(md.contains("*本章尚未生成成功：模型超时。*"));
        assertTrue(md.contains("仅供学习参考"));
    }

    @Test
    void swapStyleBlockReplacesScreenStyleWithPrintStyle() {
        String html = "<html><head><style>body{max-width:920px}</style></head><body>内容</body></html>";
        String swapped = service.swapStyleBlock(html);
        assertTrue(swapped.contains("size:A4"), "打印样式已注入");
        assertTrue(!swapped.contains("max-width:920px"), "屏幕样式已移除");
        assertTrue(swapped.contains("<body>内容</body>"), "正文保持不变");
        assertEquals(1, swapped.split("<style>", -1).length - 1, "仅一个 style 块");
    }

    @Test
    void swapStyleBlockToleratesMissingStyle() {
        String html = "<html><body>无样式</body></html>";
        assertEquals(html, service.swapStyleBlock(html));
    }

    @Test
    void toXhtmlSelfClosesVoidTags() {
        String xhtml = service.toXhtml(
                "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"></head>"
                        + "<body><p>标题<br>换行</p><hr></body></html>");
        assertTrue(xhtml.contains("<meta charset=\"UTF-8\" />"), "meta 必须自闭合");
        assertTrue(xhtml.contains("<br />"), "br 必须自闭合");
        assertTrue(xhtml.contains("<hr />"), "hr 必须自闭合");
        assertTrue(xhtml.contains("标题"), "正文保持不变");
    }

    @Test
    void exportRejectsUnknownFormat() {
        when(lessonService.requireOwned(1L)).thenReturn(lesson("标题", null));
        when(lessonService.sectionsOf(Mockito.any())).thenReturn(List.of(doneSection(1, "正文")));
        BusinessException ex = null;
        try {
            service.export(1L, "docx");
        } catch (BusinessException e) {
            ex = e;
        }
        assertTrue(ex != null, "非法格式应拒绝");
    }

    @Test
    void exportRejectsWhenNoDoneSection() {
        when(lessonService.requireOwned(1L)).thenReturn(lesson("标题", null));
        TeachLessonSection pending = doneSection(1, "正文");
        pending.setStatus("PENDING");
        when(lessonService.sectionsOf(Mockito.any())).thenReturn(List.of(pending));
        BusinessException ex = null;
        try {
            service.export(1L, "pdf");
        } catch (BusinessException e) {
            ex = e;
        }
        assertTrue(ex != null, "无已完成章节应拒绝导出");
    }

    @Test
    void exportMarkdownReturnsFileMeta() {
        when(lessonService.requireOwned(1L)).thenReturn(lesson("我的课程", null));
        when(lessonService.sectionsOf(Mockito.any())).thenReturn(List.of(doneSection(1, "正文")));
        TeachExportService.ExportFile file = service.export(1L, "md");
        assertEquals("我的课程.md", file.filename());
        assertEquals("text/markdown;charset=UTF-8", file.contentType());
        assertTrue(new String(file.content(), java.nio.charset.StandardCharsets.UTF_8).contains("正文"));
    }

    private TeachLesson lesson(String title, String subtitle) {
        TeachLesson lesson = new TeachLesson();
        lesson.setId(1L);
        lesson.setTenantId(9L);
        lesson.setUserId(1L);
        lesson.setVersion(1);
        lesson.setTitle(title);
        lesson.setSubtitle(subtitle);
        lesson.setSummary("课程摘要");
        return lesson;
    }

    private TeachLessonSection doneSection(int seq, String contentMd) {
        TeachLessonSection section = new TeachLessonSection();
        section.setId((long) seq);
        section.setLessonId(1L);
        section.setVersion(1);
        section.setSeq(seq);
        section.setTitle("章节" + seq);
        section.setContentMd(contentMd);
        section.setContentHtml("<p>" + (contentMd == null ? "" : contentMd) + "</p>");
        section.setStatus("DONE");
        return section;
    }
}
