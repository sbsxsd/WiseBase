package com.wisebase.teach.util;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 网页正文抽取与清洗回归（P1-B）。
 *
 * <p>用例覆盖正文根节点选择、模板噪音剔除、元信息提取、相对链接绝对化、
 * 危险标签/属性过滤、超长截断与正文过短降级。
 */
class WebContentExtractorTest {

    private static final String BASE_URL = "https://docs.example.com/spring/auto-config";

    /** 超过 MIN_TEXT_CHARS 的正文，保证多数用例不会触发「正文过短」 */
    private static final String LONG_TEXT =
            "自动配置通过条件注解决定配置类是否生效，并在启动阶段注册所需的 Bean。";

    private static String longText() {
        return LONG_TEXT.repeat(8);
    }

    private static final String ARTICLE_PAGE = """
            <!doctype html>
            <html>
            <head>
              <title>Spring Boot 自动配置原理 - Example Docs</title>
              <meta property="og:site_name" content="Example Docs">
              <meta property="og:description" content="讲解自动配置的加载流程与条件注解">
              <meta property="article:published_time" content="2026-03-01T10:00:00Z">
              <link rel="canonical" href="https://docs.example.com/spring/auto-config">
              <script>window.__INIT__ = {token: 'secret'};</script>
              <style>.ad {display:none}</style>
            </head>
            <body>
              <nav class="site-nav"><a href="/">首页</a><a href="/docs">文档</a></nav>
              <header class="site-header"><h1>Example Docs</h1></header>
              <div class="ad">限时优惠，立即购买</div>
              <div class="cookie">本站使用 Cookie，请同意</div>
              <article class="post-content">
                <h1>Spring Boot 自动配置原理</h1>
                <p>自动配置的核心是 condition 注解与 spring.factories 的配合，启动时由
                AutoConfigurationImportSelector 读取候选配置类，再交给条件评估器筛选。</p>
                <p>每个候选配置类都会经过 ConditionalOnClass、ConditionalOnMissingBean 等条件判断，
                只有条件成立时才会注册对应的 Bean，因此业务侧已有的定义不会被默认配置覆盖。</p>
                <p>理解这一机制后，就能通过自定义 starter 把依赖与默认配置一起交付，
                并在业务侧用属性开关覆盖默认行为，避免在多个项目中重复搭建基础设施。</p>
                <ul>
                  <li>条件注解决定是否生效</li>
                  <li>spring.factories 提供候选清单</li>
                </ul>
                <p><a href="/docs/condition">条件注解详解</a></p>
              </article>
              <aside class="sidebar"><h3>相关文章</h3><a href="/x">无关推荐</a></aside>
              <div class="comments"><p>评论区第一楼</p></div>
              <footer class="site-footer">版权所有 Example Docs</footer>
              <script>alert('xss')</script>
            </body>
            </html>
            """;

    @Test
    void extractsArticleAndDropsBoilerplate() {
        WebContentExtractor.ExtractedContent content =
                WebContentExtractor.extract(ARTICLE_PAGE, BASE_URL);

        assertEquals("Spring Boot 自动配置原理", content.title());
        assertEquals("Example Docs", content.siteName());
        assertEquals("https://docs.example.com/spring/auto-config", content.canonicalUrl());
        assertEquals("2026-03-01T10:00:00Z", content.publishedAt());
        assertTrue(content.description().contains("自动配置的加载流程"));

        assertTrue(content.text().contains("AutoConfigurationImportSelector"));
        assertTrue(content.text().contains("条件注解决定是否生效"));
        for (String noise : new String[]{"限时优惠", "无关推荐", "评论区第一楼", "版权所有", "首页", "本站使用 Cookie"}) {
            assertFalse(content.text().contains(noise), "正文不应包含模板噪音：" + noise);
        }

        assertFalse(content.html().contains("<script"), "清洗后不应保留 script");
        assertFalse(content.html().contains("alert("));
        assertFalse(content.html().contains("<nav"), "清洗后不应保留导航");
        assertTrue(content.html().contains("rel=\"noopener noreferrer\""));
    }

    @Test
    void resolvesRelativeLinksAndImages() {
        String html = """
                <html><head><title>相对链接</title></head><body>
                <article>
                  <h1>相对链接</h1>
                  <p>%s</p>
                  <p><a href="/docs/condition">条件注解</a></p>
                  <p><img src="../images/flow.png" srcset="../images/flow.png 1x, ../images/flow@2x.png 2x"></p>
                </article>
                </body></html>
                """.formatted(longText());

        WebContentExtractor.ExtractedContent content =
                WebContentExtractor.extract(html, "https://docs.example.com/spring/auto-config");

        assertTrue(content.html().contains("href=\"https://docs.example.com/docs/condition\""));
        assertTrue(content.html().contains("src=\"https://docs.example.com/images/flow.png\""));
        assertTrue(content.html().contains("https://docs.example.com/images/flow@2x.png 2x"));
    }

    @Test
    void stripsDangerousTagsAndAttributes() {
        String html = """
                <html><head><title>安全清洗</title></head><body>
                <article>
                  <h1>安全清洗</h1>
                  <p>%s</p>
                  <p>
                    <img src="javascript:alert(1)" onerror="alert(2)">
                    <a href="javascript:alert(3)" onclick="alert(4)">点我</a>
                    <iframe src="https://evil.example.com"></iframe>
                  </p>
                </article>
                </body></html>
                """.formatted(longText());

        WebContentExtractor.ExtractedContent content =
                WebContentExtractor.extract(html, "https://docs.example.com/security");

        assertFalse(content.html().contains("javascript:"));
        assertFalse(content.html().contains("onerror"));
        assertFalse(content.html().contains("onclick"));
        assertFalse(content.html().contains("<iframe"));
    }

    @Test
    void fallsBackToH1AndHostWhenMetaMissing() {
        String html = """
                <html><body>
                <div class="entry-content">
                  <h1>没有标题的页面</h1>
                  <p>%s</p>
                </div>
                </body></html>
                """.formatted(longText());

        WebContentExtractor.ExtractedContent content =
                WebContentExtractor.extract(html, "https://blog.example.org/posts/1");

        assertEquals("没有标题的页面", content.title());
        assertEquals("blog.example.org", content.siteName());
        assertEquals("https://blog.example.org/posts/1", content.canonicalUrl());
    }

    @Test
    void usesTimeDatetimeWhenMetaMissing() {
        String html = """
                <html><head><title>发布时间</title></head><body>
                <article>
                  <h1>发布时间</h1>
                  <time datetime="2025-05-06">2025 年 5 月 6 日</time>
                  <p>%s</p>
                </article>
                </body></html>
                """.formatted(longText());

        WebContentExtractor.ExtractedContent content =
                WebContentExtractor.extract(html, "https://docs.example.com/time");

        assertEquals("2025-05-06", content.publishedAt());
    }

    @Test
    void truncatesLongTextButKeepsFullHtml() {
        String html = """
                <html><head><title>长文</title></head><body>
                <article><h1>长文</h1><p>%s</p></article>
                </body></html>
                """.formatted(LONG_TEXT.repeat(20));

        WebContentExtractor.ExtractedContent content =
                WebContentExtractor.extract(html, "https://docs.example.com/long", 300);

        assertTrue(content.truncated());
        assertTrue(content.charCount() > 300);
        assertTrue(content.text().endsWith("…"));
        assertTrue(content.text().length() <= 302);
        assertTrue(content.html().length() > content.text().length());
    }

    @Test
    void rejectsEmptyOrTooShortContent() {
        assertThrows(WebContentExtractor.ContentExtractionException.class,
                () -> WebContentExtractor.extract("   ", BASE_URL));
        assertThrows(WebContentExtractor.ContentExtractionException.class,
                () -> WebContentExtractor.extract(
                        "<html><body><article><p>太短了</p></article></body></html>", BASE_URL));
    }

    @Test
    void normalizesWhitespaceAndBlankLines() {
        String normalized = WebContentExtractor.normalizeText("\n  第一段  \n\n\n\n第二段\t\n");
        assertEquals("第一段\n第二段", normalized);
    }

    @Test
    void resolvesSrcsetAgainstBaseUrl() {
        assertEquals(
                "https://cdn.example.com/dir/a.png 1x, https://cdn.example.com/b.png 2x",
                WebContentExtractor.resolveSrcset("a.png 1x, /b.png 2x", "https://cdn.example.com/dir/page"));
    }

    @Test
    void prefersArticleOverLinkHeavyContainer() {
        String html = """
                <html><head><title>正文选择</title></head><body>
                <div class="content">
                  <ul><li><a href="/1">链接一</a></li><li><a href="/2">链接二</a></li></ul>
                  <article><h1>正文选择</h1><p>%s</p></article>
                </div>
                </body></html>
                """.formatted(longText());

        WebContentExtractor.ExtractedContent content =
                WebContentExtractor.extract(html, "https://docs.example.com/pick");

        assertFalse(content.text().contains("链接一"));
        assertTrue(content.text().contains("条件注解"));
    }

    @Test
    void cleanedHtmlIsWellFormed() {
        WebContentExtractor.ExtractedContent content =
                WebContentExtractor.extract(ARTICLE_PAGE, BASE_URL);
        Document cleaned = Jsoup.parseBodyFragment(content.html());
        assertTrue(cleaned.body().select("h1").size() >= 1);
        assertFalse(cleaned.body().text().isBlank());
    }
}
