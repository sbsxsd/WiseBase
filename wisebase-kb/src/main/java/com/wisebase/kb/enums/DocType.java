package com.wisebase.kb.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

/**
 * 支持的文档类型。
 *
 * <p>URL 类型为第 10 周（定时抓取简报）预留，本周上传接口不接受该类型。
 */
@Getter
@RequiredArgsConstructor
public enum DocType {

    PDF("PDF", Set.of("pdf")),
    DOCX("DOCX", Set.of("docx")),
    MD("MD", Set.of("md", "markdown")),
    TXT("TXT", Set.of("txt")),
    HTML("HTML", Set.of("html", "htm")),
    /** 网页链接，由抓取任务落库，非用户上传 */
    URL("URL", Set.of());

    @EnumValue
    private final String value;

    private final Set<String> extensions;

    /** 由文件名推断类型，无法识别返回 null */
    public static DocType fromFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return null;
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return null;
        }
        String ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(type -> type.extensions.contains(ext))
                .findFirst()
                .orElse(null);
    }

    /** 用户上传场景：不允许 URL 类型 */
    public static DocType fromUploadFilename(String filename) {
        DocType type = fromFilename(filename);
        return type == URL ? null : type;
    }
}
