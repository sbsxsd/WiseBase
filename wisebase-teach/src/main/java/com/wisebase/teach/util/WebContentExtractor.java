package com.wisebase.teach.util;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Safelist;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 网页正文抽取与清洗（P1-B）。
 *
 * <p>输入 {@link com.wisebase.teach.client.SafeWebFetcher} 抓回的原始 HTML，输出：
 * <ul>
 *   <li>正文纯文本（供 Prompt 使用，超过上限截断）；</li>
 *   <li>清洗后的安全 HTML（供 MinIO 快照与知识库入库）；</li>
 *   <li>标题、站点名、canonical、发布时间、摘要等元信息。</li>
 * </ul>
 *
 * <p>清洗策略：先按语义容器挑选正文根节点（article/main/常见正文 class），
 * 再剔除导航、页头页脚、侧栏、广告、评论、分享、弹窗等模板噪音，
 * 最后用 jsoup Safelist 白名单过滤脚本、事件属性与危险协议。
 */
public final class WebContentExtractor {

    /** 正文进入 Prompt 的默认上限 */
    public static final int DEFAULT_MAX_TEXT_CHARS = 8000;
    /** 少于该字符视为抽取失败，调用方应降级为检索摘要 */
    public static final int MIN_TEXT_CHARS = 200;
    private static final int MAX_TITLE_CHARS = 300;
    private static final int MAX_DESCRIPTION_CHARS = 500;

    /** 模板噪音：导航、页头页脚、侧栏、广告、评论、分享、推荐、订阅、弹窗等 */
    private static final String NOISE_SELECTOR = String.join(", ",
            "script", "style", "noscript", "iframe", "object", "embed", "form", "svg", "canvas", "template",
            "nav", "header", "footer", "aside",
            "[role=navigation]", "[role=banner]", "[role=contentinfo]", "[role=search]",
            ".nav", ".navbar", ".menu", ".sidebar", ".side-bar", ".widget",
            ".site-header", ".site-footer", ".header", ".footer",
            ".breadcrumb", ".breadcrumbs", ".pagination", ".pager", ".toc", ".table-of-contents",
            ".ad", ".ads", ".advert", ".advertisement", ".adsbygoogle", ".sponsor", ".promo",
            ".comment", ".comments", ".comment-list", ".share", ".social",
            ".related", ".recommend", ".recommended", ".popular", ".hot",
            ".cookie", ".cookies", ".consent", ".subscribe", ".newsletter", ".subscription",
            ".modal", ".popup", ".dialog", ".toolbar");

    /** 正文候选容器，按常见语义与 class 命名覆盖主流站点 */
    private static final String[] ROOT_SELECTORS = {
            "article", "main", "[role=main]",
            "#content", "#main-content", ".content", ".main-content",
            ".article-content", ".article-body", ".article__content", ".post-content", ".post-body",
            ".entry-content", ".markdown-body", ".doc-content", ".rich-text", ".prose"
    };

    private static final Set<String> BLOCK_TAGS = Set.of(
            "p", "div", "section", "article", "main", "header", "footer", "aside",
            "h1", "h2", "h3", "h4", "h5", "h6", "li", "ul", "ol", "dl", "dt", "dd",
            "blockquote", "pre", "table", "thead", "tbody", "tfoot", "tr", "td", "th",
            "figure", "figcaption", "hr", "details", "summary", "address");

    /** 白名单：在 relaxed 基线上补充教学正文常用标签，禁用脚本与事件属性 */
    private static final Safelist SAFELIST = Safelist.relaxed()
            .addTags("figure", "figcaption", "picture", "source", "details", "summary",
                    "mark", "hr", "br", "pre", "code", "table", "thead", "tbody", "tfoot",
                    "tr", "th", "td", "span", "sup", "sub", "kbd", "samp", "var", "del", "ins")
            .addAttributes("code", "class")
            .addAttributes("pre", "class")
            .addAttributes("span", "class")
            .addAttributes("a", "href", "title", "rel")
            .addAttributes("img", "src", "srcset", "alt", "title", "width", "height", "loading")
            .addAttributes("source", "src", "srcset", "type", "media")
            .addProtocols("a", "href", "http", "https")
            .addProtocols("img", "src", "http", "https")
            .addProtocols("source", "src", "http", "https")
            .addEnforcedAttribute("a", "rel", "noopener noreferrer");

    private static final Pattern INLINE_SPACE = Pattern.compile("[\\t\\x0B\\f ]+");

    private WebContentExtractor() {
    }

    /** 抽取结果；{@code charCount} 为截断前正文长度，{@code truncated} 表示文本是否被截断 */
    public record ExtractedContent(String title, String siteName, String canonicalUrl,
                                   String publishedAt, String description, String text,
                                   String html, int charCount, boolean truncated) {
    }

    public static ExtractedContent extract(String rawHtml, String baseUrl) {
        return extract(rawHtml, baseUrl, DEFAULT_MAX_TEXT_CHARS);
    }

    /**
     * 抽取正文。
     *
     * @param rawHtml      原始 HTML
     * @param baseUrl      最终 URL，用于解析相对链接与补充站点信息
     * @param maxTextChars 纯文本上限，超出截断（清洗后的 HTML 不截断）
     * @throws ContentExtractionException 内容为空或正文过短
     */
    public static ExtractedContent extract(String rawHtml, String baseUrl, int maxTextChars) {
        if (rawHtml == null || rawHtml.isBlank()) {
            throw new ContentExtractionException("网页内容为空");
        }
        String base = baseUrl == null ? "" : baseUrl.trim();
        Document doc = Jsoup.parse(rawHtml, base);
        doc.outputSettings().prettyPrint(false);

        String siteName = metaContent(doc, "meta[property=og:site_name]");
        String title = cleanTitle(metaContent(doc, "meta[property=og:title]"));
        if (title.isEmpty()) {
            title = cleanTitle(doc.title());
        }
        if (title.isEmpty()) {
            title = cleanTitle(textOf(doc.selectFirst("h1")));
        }
        title = stripSiteSuffix(title, siteName);
        String canonicalUrl = canonicalUrl(doc, base);
        if (siteName.isEmpty()) {
            siteName = hostOf(canonicalUrl);
        }
        String publishedAt = publishedAt(doc);
        String description = truncate(cleanInline(metaContent(doc,
                "meta[property=og:description]", "meta[name=description]", "meta[itemprop=description]")),
                MAX_DESCRIPTION_CHARS);

        removeNoise(doc);
        Element root = pickRoot(doc);
        removeNoise(root);
        absolutize(root);

        String html = Jsoup.clean(root.html(), base, SAFELIST,
                new Document.OutputSettings().prettyPrint(false));
        String text = normalizeText(plainText(root));
        if (text.length() < MIN_TEXT_CHARS) {
            throw new ContentExtractionException("正文过短：" + text.length() + " 字符");
        }
        int charCount = text.length();
        boolean truncated = charCount > Math.max(0, maxTextChars);
        if (truncated) {
            text = text.substring(0, Math.max(0, maxTextChars)) + "\n…";
        }
        return new ExtractedContent(title, siteName, canonicalUrl, publishedAt, description,
                text, html, charCount, truncated);
    }

    private static void removeNoise(Element root) {
        root.select(NOISE_SELECTOR).remove();
        root.select("[hidden]").remove();
        root.select("[aria-hidden=true]").remove();
    }

    /** 选正文根节点：按「文本长度 - 链接文本长度」打分，并向内收敛到更精确的正文容器 */
    private static Element pickRoot(Document doc) {
        Set<Element> candidates = new LinkedHashSet<>();
        for (String selector : ROOT_SELECTORS) {
            candidates.addAll(doc.select(selector));
        }
        Element best = null;
        int bestScore = 0;
        for (Element candidate : candidates) {
            int score = contentScore(candidate);
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        if (best == null || bestScore < MIN_TEXT_CHARS) {
            return doc.body() != null ? doc.body() : doc;
        }
        // 父容器往往包含导航/推荐等噪音，若后代候选仍覆盖 80% 以上正文，则向下收敛
        while (true) {
            Element deeper = null;
            int deeperScore = 0;
            List<Element> descendants = best.getAllElements();
            for (Element candidate : candidates) {
                if (candidate == best || !descendants.contains(candidate)) {
                    continue;
                }
                int score = contentScore(candidate);
                if (score >= bestScore * 0.8 && score > deeperScore) {
                    deeper = candidate;
                    deeperScore = score;
                }
            }
            if (deeper == null) {
                return best;
            }
            best = deeper;
            bestScore = deeperScore;
        }
    }

    static int contentScore(Element element) {
        int textLength = element.text().length();
        if (textLength == 0) {
            return 0;
        }
        int linkLength = 0;
        for (Element link : element.select("a")) {
            linkLength += link.text().length();
        }
        return Math.max(0, textLength - linkLength);
    }

    /** 相对链接转绝对，便于快照与入库后仍可点击 */
    private static void absolutize(Element root) {
        if (root.baseUri() == null || root.baseUri().isBlank()) {
            return;
        }
        for (Element link : root.select("a[href]")) {
            String abs = link.absUrl("href");
            if (!abs.isBlank()) {
                link.attr("href", abs);
            }
        }
        for (Element img : root.select("img[src]")) {
            String abs = img.absUrl("src");
            if (!abs.isBlank()) {
                img.attr("src", abs);
            }
        }
        for (Element source : root.select("source[src]")) {
            String abs = source.absUrl("src");
            if (!abs.isBlank()) {
                source.attr("src", abs);
            }
        }
        for (Element img : root.select("img[srcset]")) {
            String resolved = resolveSrcset(img.attr("srcset"), root.baseUri());
            if (!resolved.isBlank()) {
                img.attr("srcset", resolved);
            } else {
                img.removeAttr("srcset");
            }
        }
    }

    static String resolveSrcset(String srcset, String baseUri) {
        if (srcset == null || srcset.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String part : srcset.split(",")) {
            String item = part.trim();
            if (item.isEmpty()) {
                continue;
            }
            int space = item.indexOf(' ');
            String url = space < 0 ? item : item.substring(0, space);
            String descriptor = space < 0 ? "" : item.substring(space);
            try {
                url = URI.create(baseUri).resolve(url).toString();
            } catch (Exception ignored) {
                // 解析失败时保留原值
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(url).append(descriptor);
        }
        return sb.toString();
    }

    /** 迭代拼接块级文本，块元素前补换行，保留段落层次（避免深层嵌套导致递归栈溢出） */
    private static String plainText(Element root) {
        StringBuilder sb = new StringBuilder();
        Deque<Node> stack = new ArrayDeque<>();
        pushChildren(stack, root);
        while (!stack.isEmpty()) {
            Node node = stack.pop();
            if (node instanceof TextNode textNode) {
                sb.append(textNode.text());
                continue;
            }
            if (!(node instanceof Element element)) {
                continue;
            }
            String tag = element.tagName();
            if ("br".equals(tag)) {
                sb.append('\n');
                continue;
            }
            if (BLOCK_TAGS.contains(tag)) {
                sb.append('\n');
            }
            pushChildren(stack, element);
        }
        return sb.toString();
    }

    /** 逆序压栈，保证弹出顺序与文档顺序一致 */
    private static void pushChildren(Deque<Node> stack, Element element) {
        List<Node> children = element.childNodes();
        for (int i = children.size() - 1; i >= 0; i--) {
            stack.push(children.get(i));
        }
    }

    /** 行内空白归一：去行首尾空白、压缩连续空格、最多保留一个空行 */
    static String normalizeText(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replace('\r', '\n').replace('\u00A0', ' ');
        StringBuilder sb = new StringBuilder(text.length());
        boolean lastBlank = true;
        for (String line : text.split("\n", -1)) {
            String cleaned = INLINE_SPACE.matcher(line.strip()).replaceAll(" ").strip();
            if (cleaned.isEmpty()) {
                if (!lastBlank && sb.length() > 0) {
                    sb.append('\n');
                }
                lastBlank = true;
                continue;
            }
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
                sb.append('\n');
            }
            sb.append(cleaned);
            lastBlank = false;
        }
        return sb.toString().strip();
    }

    private static String metaContent(Document doc, String... selectors) {
        for (String selector : selectors) {
            Element element = doc.selectFirst(selector);
            if (element == null) {
                continue;
            }
            String value = element.hasAttr("content") ? element.attr("content") : element.text();
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private static String canonicalUrl(Document doc, String baseUrl) {
        Element canonical = doc.selectFirst("link[rel=canonical]");
        if (canonical != null) {
            String abs = canonical.absUrl("href");
            if (!abs.isBlank()) {
                return abs;
            }
        }
        return baseUrl;
    }

    private static String publishedAt(Document doc) {
        String value = metaContent(doc,
                "meta[property=article:published_time]",
                "meta[name=article:published_time]",
                "meta[itemprop=datePublished]",
                "meta[name=date]",
                "meta[property=og:updated_time]");
        if (!value.isBlank()) {
            return value;
        }
        Element time = doc.selectFirst("time[datetime]");
        return time == null ? "" : time.attr("datetime").trim();
    }

    private static String stripSiteSuffix(String title, String siteName) {
        if (title.isBlank() || siteName.isBlank()) {
            return title;
        }
        for (String separator : List.of(" - ", " | ", " – ", " — ", "_")) {
            String suffix = separator + siteName;
            if (title.endsWith(suffix)) {
                String trimmed = title.substring(0, title.length() - suffix.length()).strip();
                if (!trimmed.isEmpty()) {
                    return trimmed;
                }
            }
        }
        return title;
    }

    private static String cleanTitle(String value) {
        return truncate(cleanInline(value), MAX_TITLE_CHARS);
    }

    private static String cleanInline(String value) {
        return value == null ? "" : INLINE_SPACE.matcher(value.replace('\u00A0', ' ')).replaceAll(" ").strip();
    }

    private static String textOf(Element element) {
        return element == null ? "" : element.text();
    }

    private static String hostOf(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        try {
            String host = URI.create(url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 网页内容为空或正文过短，调用方应降级为检索摘要 */
    public static class ContentExtractionException extends RuntimeException {
        public ContentExtractionException(String message) {
            super(message);
        }
    }
}
