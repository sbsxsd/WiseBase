package com.wisebase.agent.client;

import com.wisebase.agent.config.DigestProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * RSS 2.0 / Atom 采集客户端。
 *
 * <p>只依赖 JDK（HttpClient + DOM），不引入额外解析库；XML 解析关闭 DTD 与外部实体，
 * 避免恶意源通过外部实体读取本地文件。单个源故障只记日志并跳过，不影响整份简报。
 */
@Slf4j
@Component
public class DigestFeedClient {

    /** RSS pubDate 常见两种时区写法：GMT 等时区名 / +0800 偏移 */
    private static final List<DateTimeFormatter> RSS_DATE_FORMATTERS = List.of(
            DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss zzz", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss Z", Locale.ENGLISH));

    private final DigestProperties properties;
    private final HttpClient httpClient;

    public DigestFeedClient(DigestProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** 拉取单个源；失败返回空列表 */
    public List<FeedItem> fetch(String feedUrl) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(feedUrl))
                    .timeout(Duration.ofMillis(properties.getReadTimeoutMs()))
                    .header("User-Agent", "WiseBase-Digest/1.0")
                    .GET()
                    .build();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() / 100 != 2) {
                log.warn("[简报] 拉取源失败 status={}, url={}", response.statusCode(), feedUrl);
                return Collections.emptyList();
            }
            return parse(response.body());
        } catch (Exception e) {
            log.warn("[简报] 拉取源异常 url={}: {}", feedUrl, e.getMessage());
            return Collections.emptyList();
        }
    }

    /** 解析 RSS/Atom 文档；package-private 以便单元测试直接喂样本 XML */
    List<FeedItem> parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        // 关闭 DTD / 外部实体，防止 XXE
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);

        DocumentBuilder builder = factory.newDocumentBuilder();
        Document document = builder.parse(new ByteArrayInputStream(xml));
        document.getDocumentElement().normalize();

        NodeList nodes = document.getElementsByTagName("item");
        boolean atom = nodes.getLength() == 0;
        if (atom) {
            nodes = document.getElementsByTagName("entry");
        }

        List<FeedItem> items = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element element = (Element) node;
            String title = text(element, "title");
            String link = atom ? atomLink(element) : text(element, "link");
            String summary = atom
                    ? firstText(element, "summary", "content")
                    : text(element, "description");
            Instant publishedAt = parseInstant(atom
                    ? firstText(element, "published", "updated")
                    : text(element, "pubDate"));
            if (title == null || link == null) {
                continue;
            }
            items.add(new FeedItem(title, link, shorten(cleanHtml(summary)), publishedAt));
        }
        return items;
    }

    /** Atom 的 link 是属性形式（可能多条），优先 rel=alternate */
    private String atomLink(Element entry) {
        NodeList links = entry.getElementsByTagName("link");
        String fallback = null;
        for (int i = 0; i < links.getLength(); i++) {
            Element link = (Element) links.item(i);
            String href = link.getAttribute("href");
            if (href == null || href.isBlank()) {
                continue;
            }
            if ("alternate".equals(link.getAttribute("rel")) || link.getAttribute("rel").isBlank()) {
                return href.trim();
            }
            fallback = href.trim();
        }
        return fallback;
    }

    private String text(Element parent, String tag) {
        NodeList list = parent.getElementsByTagName(tag);
        if (list.getLength() == 0) {
            return null;
        }
        String value = list.item(0).getTextContent();
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String firstText(Element parent, String... tags) {
        for (String tag : tags) {
            String value = text(parent, tag);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /**
     * 宽松解析时间：RSS 用 RFC 1123（时区可能是 GMT 或 +0800），Atom 用 ISO-8601。
     * 先剥掉星期前缀再解析，避免源站星期写错导致整条素材时间丢失。
     */
    private Instant parseInstant(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim().replaceFirst("^[A-Za-z]{3},\\s*", "");
        for (DateTimeFormatter formatter : RSS_DATE_FORMATTERS) {
            try {
                return ZonedDateTime.parse(text, formatter).toInstant();
            } catch (Exception ignored) {
                // 尝试下一种格式
            }
        }
        try {
            return Instant.parse(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    /** 去掉摘要里的 HTML 标签与常见实体，压缩空白 */
    private String cleanHtml(String value) {
        if (value == null) {
            return "";
        }
        String text = value.replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
        return text.replaceAll("\\s+", " ").trim();
    }

    private String shorten(String value) {
        if (value == null) {
            return "";
        }
        int max = Math.max(50, properties.getMaxSummaryChars());
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    /** 单条素材 */
    public record FeedItem(String title, String link, String summary, Instant publishedAt) {
    }
}
