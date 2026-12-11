package com.wisebase.agent.client;

import com.wisebase.agent.config.DigestProperties;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RSS/Atom 解析单测：不访问网络，直接喂样本 XML。
 */
class DigestFeedClientTest {

    private DigestFeedClient client(int maxSummaryChars) {
        DigestProperties properties = new DigestProperties();
        properties.setMaxSummaryChars(maxSummaryChars);
        return new DigestFeedClient(properties);
    }

    @Test
    void parsesRssItemsAndCleansHtmlSummary() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0">
                  <channel>
                    <title>测试源</title>
                    <item>
                      <title>标题一</title>
                      <link>https://example.com/a</link>
                      <description><![CDATA[<p>这是<b>摘要</b>内容&amp;更多</p>]]></description>
                      <pubDate>Tue, 09 Dec 2026 08:00:00 GMT</pubDate>
                    </item>
                    <item>
                      <title>标题二</title>
                      <link>https://example.com/b</link>
                      <description>没有发布时间的条目</description>
                    </item>
                  </channel>
                </rss>
                """;

        List<DigestFeedClient.FeedItem> items = client(500).parse(xml.getBytes(StandardCharsets.UTF_8));

        assertEquals(2, items.size());
        assertEquals("标题一", items.get(0).title());
        assertEquals("https://example.com/a", items.get(0).link());
        assertEquals("这是摘要内容&更多", items.get(0).summary(), "HTML 标签应被清理");
        assertNotNull(items.get(0).publishedAt());
        assertNull(items.get(1).publishedAt(), "缺失时间应为 null，排序时置底");
    }

    @Test
    void parsesAtomEntriesWithHrefLink() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <title>Atom 源</title>
                  <entry>
                    <title>Atom 条目</title>
                    <link rel="alternate" href="https://example.com/atom1"/>
                    <link rel="self" href="https://example.com/self"/>
                    <summary>Atom 摘要</summary>
                    <updated>2026-12-09T08:00:00Z</updated>
                  </entry>
                </feed>
                """;

        List<DigestFeedClient.FeedItem> items = client(500).parse(xml.getBytes(StandardCharsets.UTF_8));

        assertEquals(1, items.size());
        assertEquals("Atom 条目", items.get(0).title());
        assertEquals("https://example.com/atom1", items.get(0).link(), "优先取 rel=alternate");
        assertEquals("Atom 摘要", items.get(0).summary());
        assertNotNull(items.get(0).publishedAt());
    }

    @Test
    void truncatesLongSummary() throws Exception {
        String longText = "长".repeat(200);
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0"><channel>
                  <item><title>长摘要</title><link>https://example.com/long</link>
                  <description>%s</description></item>
                </channel></rss>
                """.formatted(longText);

        List<DigestFeedClient.FeedItem> items = client(60).parse(xml.getBytes(StandardCharsets.UTF_8));

        assertEquals(1, items.size());
        assertTrue(items.get(0).summary().length() <= 61, "超长摘要应被截断");
        assertTrue(items.get(0).summary().endsWith("…"));
    }

    @Test
    void skipsItemsWithoutTitleOrLink() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0"><channel>
                  <item><title>无链接</title></item>
                  <item><link>https://example.com/no-title</link></item>
                  <item><title>有效</title><link>https://example.com/ok</link></item>
                </channel></rss>
                """;

        List<DigestFeedClient.FeedItem> items = client(500).parse(xml.getBytes(StandardCharsets.UTF_8));

        assertEquals(1, items.size());
        assertEquals("有效", items.get(0).title());
    }
}
