package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.enums.SectionStatus;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 讲解文档导出（P3，设计 §4.4）：format=html/md/pdf 三种格式同步下载。
 *
 * <p>html/md 直接复用整篇渲染与章节 Markdown；pdf 复用 {@link RenderService#assemble}
 * 的自包含 HTML，仅替换样式表为打印布局（A4 分页、页脚页码、章节起新页），
 * 用 openhtmltopdf 纯 Java 渲染，中文字体运行时从系统字体目录探测注册。
 * 导出为同步接口（单篇渲染毫秒级，无需走 MQ EXPORT 任务）。
 */
@Slf4j
@Service
public class TeachExportService {

    /** PDF 打印样式：替换 assemble 输出的屏幕样式；字体族 CJK 由运行时注册的系统中文字体提供 */
    private static final String PDF_STYLE =
            "<style>"
                    + "@page{size:A4;margin:20mm 16mm;"
                    + "@bottom-center{content:\"第 \" counter(page) \" 页\";font-size:9pt;color:#8b949e;font-family:CJK}}"
                    + "body{font-family:CJK;font-size:11pt;line-height:1.75;color:#1f2328;margin:0;word-wrap:break-word}"
                    + "h1{font-size:22pt;margin:0 0 8pt} h2{font-size:16pt;margin:14pt 0 8pt;border-bottom:1pt solid #eaecef;padding-bottom:4pt}"
                    + "h3{font-size:13pt;margin:12pt 0 6pt} p{margin:8pt 0} ul,ol{padding-left:18pt;margin:8pt 0}"
                    + "pre{background:#f6f8fa;padding:8pt;border-radius:4pt;white-space:pre-wrap;word-wrap:break-word}"
                    + "code{font-family:CJK;font-size:9.5pt}"
                    + "blockquote{border-left:3pt solid #d0d7de;margin:8pt 0;padding:2pt 8pt;color:#57606a;background:#f6f8fa}"
                    + ".toc{background:#f6f8fa;border-radius:4pt;padding:10pt 12pt;margin:12pt 0}.toc ol{margin:0}"
                    + ".cite{color:#0969da;font-size:8pt;text-decoration:none}"
                    + ".section{page-break-before:always;margin-top:0}"
                    + ".placeholder{border:1pt dashed #d0d7de;border-radius:4pt;padding:10pt;color:#57606a;background:#fafafa}"
                    + ".footer{margin-top:20pt;padding-top:8pt;border-top:1pt solid #eaecef;color:#8b949e;font-size:9pt}"
                    + "a{color:#0969da;text-decoration:none}"
                    + "</style>";

    /**
     * 中文字体探测候选（TTF 优先——openhtmltopdf 对 TTC 支持不稳定）：
     * Windows 黑体/宋体/雅黑，Linux 常见 Noto CJK 与文泉驿。
     */
    private static final String[] FONT_CANDIDATES = {
            "C:/Windows/Fonts/simhei.ttf",
            "C:/Windows/Fonts/simkai.ttf",
            "C:/Windows/Fonts/msyh.ttc",
            "C:/Windows/Fonts/simsun.ttc",
            "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
            "/usr/share/fonts/truetype/wqy/wqy-microhei.ttc",
            "/usr/share/fonts/wqy-microhei/wqy-microhei.ttc"
    };

    private final TeachLessonService lessonService;
    private final RenderService renderService;

    public TeachExportService(TeachLessonService lessonService, RenderService renderService) {
        this.lessonService = lessonService;
        this.renderService = renderService;
    }

    /** 导出结果：文件名按 RFC 5987 编码后放入 Content-Disposition */
    public record ExportFile(String filename, byte[] content, String contentType) {
    }

    /** 按格式导出：html 自包含 HTML / md 纯 Markdown / pdf 打印布局 */
    public ExportFile export(Long lessonId, String format) {
        TeachLesson lesson = lessonService.requireOwned(lessonId);
        List<TeachLessonSection> sections = lessonService.sectionsOf(lesson);
        boolean anyDone = sections.stream()
                .anyMatch(s -> SectionStatus.DONE.name().equals(s.getStatus()));
        if (!anyDone) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "暂无已完成章节，无法导出");
        }
        String safeTitle = lesson.getTitle() == null || lesson.getTitle().isBlank()
                ? "讲解文档" : lesson.getTitle();
        return switch (format == null ? "" : format.toLowerCase()) {
            case "html" -> new ExportFile(safeTitle + ".html",
                    renderService.assemble(lesson, sections).getBytes(StandardCharsets.UTF_8),
                    "text/html;charset=UTF-8");
            case "md" -> new ExportFile(safeTitle + ".md",
                    buildMarkdown(lesson, sections).getBytes(StandardCharsets.UTF_8),
                    "text/markdown;charset=UTF-8");
            case "pdf" -> new ExportFile(safeTitle + ".pdf", buildPdf(lesson, sections), "application/pdf");
            default -> throw new BusinessException(ErrorCode.PARAM_ERROR, "format 仅支持 html/md/pdf");
        };
    }

    /** Markdown 导出：标题 + 摘要 + 各章正文（失败章节放占位提示） */
    String buildMarkdown(TeachLesson lesson, List<TeachLessonSection> sections) {
        StringBuilder sb = new StringBuilder(8192);
        sb.append("# ").append(lesson.getTitle()).append("\n\n");
        if (lesson.getSubtitle() != null && !lesson.getSubtitle().isBlank()) {
            sb.append(lesson.getSubtitle()).append("\n\n");
        }
        if (lesson.getSummary() != null && !lesson.getSummary().isBlank()) {
            sb.append("> ").append(lesson.getSummary()).append("\n\n");
        }
        sb.append("---\n\n");
        for (TeachLessonSection section : sections) {
            sb.append("## ").append(section.getSeq()).append(". ")
                    .append(section.getTitle()).append("\n\n");
            if (SectionStatus.DONE.name().equals(section.getStatus())
                    && section.getContentMd() != null && !section.getContentMd().isBlank()) {
                sb.append(section.getContentMd()).append("\n\n");
            } else {
                sb.append("*本章尚未生成成功").append(section.getError() == null ? "" : "：" + section.getError())
                        .append("。*\n\n");
            }
        }
        sb.append("---\n\n*本内容由 AI 生成，仅供学习参考，请以官方文档为准。*\n");
        return sb.toString();
    }

    /** PDF 渲染：assemble 整篇 HTML → 替换样式为打印布局 → 规范化为 XHTML → openhtmltopdf 输出 */
    byte[] buildPdf(TeachLesson lesson, List<TeachLessonSection> sections) {
        String screenHtml = renderService.assemble(lesson, sections);
        String pdfHtml = swapStyleBlock(screenHtml);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            registerCjkFont(builder);
            // openhtmltopdf 按 XML 解析输入，HTML5 的 void 标签（<meta>/<br> 等）必须自闭合，
            // 否则 SAX 报「元素类型 "meta" 必须由匹配的结束标记终止」
            builder.withHtmlContent(toXhtml(pdfHtml), null);
            builder.toStream(out);
            builder.run();
            log.info("[teach-export] PDF 导出完成 lessonId={}, size={}", lesson.getId(), out.size());
            return out.toByteArray();
        } catch (Exception e) {
            log.error("[teach-export] PDF 渲染失败 lessonId={}", lesson.getId(), e);
            throw new BusinessException(ErrorCode.TEACH_RENDER_FAILED, "PDF 渲染失败，请稍后重试");
        }
    }

    /** HTML5 → XHTML（void 标签自闭合）。package-private 以便单元测试 */
    String toXhtml(String html) {
        org.jsoup.nodes.Document doc = Jsoup.parse(html);
        doc.outputSettings()
                .syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml)
                .escapeMode(org.jsoup.nodes.Entities.EscapeMode.xhtml)
                .charset(StandardCharsets.UTF_8);
        return doc.html();
    }

    /** 替换 assemble 输出中唯一的 <style>…</style> 块为 PDF 打印样式。package-private 以便单元测试 */
    String swapStyleBlock(String html) {
        int start = html.indexOf("<style>");
        int end = html.indexOf("</style>");
        if (start < 0 || end <= start) {
            return html;
        }
        return html.substring(0, start) + PDF_STYLE + html.substring(end + "</style>".length());
    }

    /** 注册系统中文字体为 "CJK" 字体族；全部候选不可用时明确报错，避免输出乱码方块 */
    private void registerCjkFont(PdfRendererBuilder builder) {
        for (String path : FONT_CANDIDATES) {
            File font = new File(path);
            if (!font.isFile()) {
                continue;
            }
            try {
                builder.useFont(font, "CJK");
                log.info("[teach-export] PDF 字体注册成功 path={}", path);
                return;
            } catch (Exception e) {
                // TTC 等不支持格式逐个跳过，尝试下一个候选
                log.warn("[teach-export] 字体注册失败，尝试下一个候选 path={}: {}", path, e.getMessage());
            }
        }
        throw new BusinessException(ErrorCode.TEACH_RENDER_FAILED,
                "未找到可用的中文字体，无法导出 PDF");
    }
}
