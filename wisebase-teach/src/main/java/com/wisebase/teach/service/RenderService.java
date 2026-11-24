package com.wisebase.teach.service;

import com.vladsch.flexmark.html.HtmlRenderer;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.data.MutableDataSet;
import com.wisebase.teach.dto.CitationVO;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.util.List;

/**
 * Markdown → 安全 HTML，以及整篇文档拼装。
 *
 * <p>P0 不落 MinIO，GET /html 时按章节实时渲染；P1 再把结果写入对象存储。
 */
@Service
public class RenderService {

    /**
     * 白名单（SEC-09）：
     * - img 仅允许 https 外链（relaxed 默认还放行 http，明文图链可被中间人替换内容）；
     * - a 标签强制注入 rel="noopener noreferrer"，防止外链页面拿到 window.opener；
     * - 其余保持 relaxed 基线（禁 script/iframe/事件属性）。
     */
    private static final Safelist SAFELIST = Safelist.relaxed()
            .addTags("sup", "pre", "code", "table", "thead", "tbody", "tr", "th", "td", "hr", "br", "span")
            .addAttributes("sup", "class", "data-source-id")
            .addAttributes("code", "class")
            .addAttributes("pre", "class")
            .addAttributes("a", "href", "title", "rel")
            .addProtocols("a", "href", "http", "https")
            .removeProtocols("img", "src", "http")
            .addEnforcedAttribute("a", "rel", "noopener noreferrer");

    /**
     * 整篇 HTML 的 CSP（SEC-09）：正文含内联样式，故 style-src 放行 'unsafe-inline'；
     * 不放行任何脚本与第三方连接，图片限 https。meta 与响应头双保险，
     * 直接访问 /html 端点时由响应头生效，前端 v-html 注入场景由 meta 生效。
     */
    static final String CSP_META =
            "<meta http-equiv=\"Content-Security-Policy\" content=\""
                    + "default-src 'none'; style-src 'unsafe-inline'; img-src https: data:; "
                    + "base-uri 'none'; form-action 'none'\">";

    private final Parser parser;
    private final HtmlRenderer renderer;

    public RenderService() {
        MutableDataSet options = new MutableDataSet();
        this.parser = Parser.builder(options).build();
        this.renderer = HtmlRenderer.builder(options).build();
    }

    /** 单段 Markdown → 安全 HTML */
    public String renderMarkdown(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        String html = renderer.render(parser.parse(markdown));
        return Jsoup.clean(html, SAFELIST);
    }

    /**
     * 把正文中的 [S1] 替换为可点击角标：
     * &lt;sup class="cite" data-source-id="12"&gt;[S1]&lt;/sup&gt;
     */
    public String attachCitations(String html, List<CitationVO> citations) {
        if (html == null || html.isEmpty() || citations == null || citations.isEmpty()) {
            return html;
        }
        String result = html;
        for (CitationVO citation : citations) {
            if (citation.getIndex() == null || citation.getSourceId() == null) {
                continue;
            }
            String marker = "[S" + citation.getIndex() + "]";
            String sup = "<sup class=\"cite\" data-source-id=\"" + citation.getSourceId() + "\">"
                    + marker + "</sup>";
            result = result.replace(marker, sup);
        }
        return result;
    }

    /** 拼装整篇讲解文档（含目录、占位块、免责声明） */
    public String assemble(TeachLesson lesson, List<TeachLessonSection> sections) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">")
                .append(CSP_META)
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<title>").append(esc(lesson.getTitle())).append("</title>")
                .append("<style>")
                .append("body{max-width:920px;margin:0 auto;padding:32px 20px;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Microsoft YaHei',sans-serif;line-height:1.8;color:#1f2328}")
                .append("h1{font-size:30px;margin-bottom:8px} h2{font-size:23px;margin-top:36px;border-bottom:1px solid #eaecef;padding-bottom:8px}")
                .append("h3{font-size:18px;margin-top:24px} p{margin:12px 0} ul,ol{padding-left:24px}")
                .append("pre{background:#f6f8fa;padding:14px;border-radius:8px;overflow:auto} code{font-family:ui-monospace,SFMono-Regular,Consolas,monospace}")
                .append("blockquote{border-left:4px solid #d0d7de;margin:12px 0;padding:4px 12px;color:#57606a;background:#f6f8fa}")
                .append(".toc{background:#f6f8fa;border-radius:8px;padding:16px 20px;margin:20px 0}.toc ol{margin:0}")
                .append(".cite{color:#0969da;cursor:help;font-size:12px}.section{margin-top:28px}")
                .append(".placeholder{border:1px dashed #d0d7de;border-radius:8px;padding:16px;color:#57606a;background:#fafafa}")
                .append(".footer{margin-top:48px;padding-top:16px;border-top:1px solid #eaecef;color:#8b949e;font-size:13px}")
                .append("</style></head><body>");

        sb.append("<h1>").append(esc(lesson.getTitle())).append("</h1>");
        if (lesson.getSummary() != null && !lesson.getSummary().isBlank()) {
            sb.append("<p>").append(esc(lesson.getSummary())).append("</p>");
        }
        if (lesson.getSubtitle() != null && !lesson.getSubtitle().isBlank()) {
            sb.append("<p><em>").append(esc(lesson.getSubtitle())).append("</em></p>");
        }

        if (sections != null && !sections.isEmpty()) {
            sb.append("<nav class=\"toc\"><strong>目录</strong><ol>");
            for (TeachLessonSection section : sections) {
                sb.append("<li><a href=\"#sec-").append(section.getSeq()).append("\">")
                        .append(esc(section.getTitle())).append("</a></li>");
            }
            sb.append("</ol></nav>");
        }

        if (sections != null) {
            for (TeachLessonSection section : sections) {
                sb.append("<section class=\"section\" id=\"sec-").append(section.getSeq()).append("\">")
                        .append("<h2>").append(esc(section.getTitle())).append("</h2>");
                if ("DONE".equals(section.getStatus()) && section.getContentHtml() != null) {
                    // SEC-09：二次清洗——生成时已清洗过一次，这里对落库历史数据再兜底一遍，
                    // 防止旧版本数据或绕过路径的内容直接进入整篇 HTML
                    sb.append(Jsoup.clean(section.getContentHtml(), SAFELIST));
                } else {
                    sb.append("<div class=\"placeholder\">本章尚未生成成功")
                            .append(section.getError() == null ? "" : "：" + esc(section.getError()))
                            .append("，可在任务页重试。</div>");
                }
                sb.append("</section>");
            }
        }

        sb.append("<div class=\"footer\">本内容由 AI 生成，仅供学习参考，请以官方文档为准。</div>")
                .append("</body></html>");
        return sb.toString();
    }

    private String esc(String value) {
        return value == null ? "" : HtmlUtils.htmlEscape(value);
    }
}
