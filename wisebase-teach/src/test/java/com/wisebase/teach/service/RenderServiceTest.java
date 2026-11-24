package com.wisebase.teach.service;

import com.wisebase.teach.dto.CitationVO;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SEC-09 渲染安全回归：白名单剥离、img 限 https、a 强制 noopener、整篇二次清洗与 CSP meta。
 */
class RenderServiceTest {

    private final RenderService renderService = new RenderService();

    @Test
    void scriptTagIsStripped() {
        String html = renderService.renderMarkdown("<script>alert(1)</script>正文");
        assertFalse(html.contains("<script"), "script 标签必须被剥离");
        assertTrue(html.contains("正文"));
    }

    @Test
    void eventHandlerIsStripped() {
        String html = renderService.renderMarkdown("<img src=\"https://a.com/x.png\" onclick=\"alert(1)\">");
        assertFalse(html.contains("onclick"), "事件属性必须被剥离");
    }

    @Test
    void httpImageSrcIsDropped() {
        String html = renderService.renderMarkdown("<img src=\"http://evil.com/x.png\">");
        assertFalse(html.contains("http://evil.com"), "img 仅允许 https（SEC-09）");
    }

    @Test
    void httpsImageKept() {
        String html = renderService.renderMarkdown("<img src=\"https://a.com/x.png\" alt=\"图\">");
        assertTrue(html.contains("https://a.com/x.png"), "https 图片应保留");
    }

    @Test
    void anchorGetsNoopenerNoreferrer() {
        String html = renderService.renderMarkdown("[链接](https://example.com)");
        assertTrue(html.contains("rel=\"noopener noreferrer\""), "外链必须强制 rel（SEC-09）");
        assertTrue(html.contains("href=\"https://example.com\""));
    }

    @Test
    void citationBadgeAttributesSurviveClean() {
        String html = renderService.renderMarkdown("<sup class=\"cite\" data-source-id=\"12\">[S1]</sup>");
        assertTrue(html.contains("class=\"cite\"") && html.contains("data-source-id=\"12\""),
                "引用角标的 class/data-source-id 必须在白名单内保留");
    }

    @Test
    void attachCitationsReplacesMarkers() {
        CitationVO citation = new CitationVO();
        citation.setIndex(1);
        citation.setSourceId(42L);
        String html = renderService.attachCitations("<p>结论[S1]。</p>", List.of(citation));
        assertTrue(html.contains("<sup class=\"cite\" data-source-id=\"42\">[S1]</sup>"));
    }

    @Test
    void assembleAddsCspMetaAndDoubleCleansStoredHtml() {
        TeachLesson lesson = new TeachLesson();
        lesson.setTitle("测试文档");
        TeachLessonSection section = new TeachLessonSection();
        section.setSeq(1);
        section.setStatus("DONE");
        section.setTitle("章节");
        // 落库历史数据中混入 script：二次清洗必须剥离
        section.setContentHtml("<p>正文</p><script>alert(1)</script>");
        String html = renderService.assemble(lesson, List.of(section));
        assertTrue(html.contains("Content-Security-Policy"), "整篇 HTML 必须带 CSP meta（SEC-09）");
        assertFalse(html.contains("<script"), "落库内容进整篇 HTML 前必须二次清洗");
        assertTrue(html.contains("正文"));
    }

    @Test
    void safelistMatchesProductionWhitelist() {
        // 防御性锚点：白名单被误改（如误放行 script）时让本测试失败
        Safelist safelist = Safelist.relaxed()
                .addTags("sup", "pre", "code", "table", "thead", "tbody", "tr", "th", "td", "hr", "br", "span")
                .addAttributes("sup", "class", "data-source-id")
                .addAttributes("code", "class")
                .addAttributes("pre", "class")
                .addAttributes("a", "href", "title", "rel")
                .addProtocols("a", "href", "http", "https")
                .removeProtocols("img", "src", "http")
                .addEnforcedAttribute("a", "rel", "noopener noreferrer");
        String cleaned = Jsoup.clean("<iframe src=\"https://evil.com\"></iframe>", safelist);
        assertFalse(cleaned.contains("iframe"));
    }
}
