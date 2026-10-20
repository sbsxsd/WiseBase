package com.wisebase.kb.parser;

import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.stereotype.Component;

import java.io.InputStream;

/**
 * 文档解析器：用 Tika 统一抽取 PDF / Word / Markdown / HTML / 纯文本的正文。
 *
 * <p>Tika 通过 {@link AutoDetectParser} 自动识别格式，因此新增格式只需增加依赖，
 * 无需改代码（这也是这里不做策略模式的原因）。
 *
 * <p>抽取结果做了长度上限保护，避免超大文件把内存打满。
 */
@Slf4j
@Component
public class DocumentParser {

    /** 单文档抽取字符上限，超出部分截断并告警 */
    private static final int MAX_TEXT_LENGTH = 5_000_000;

    private final AutoDetectParser parser = new AutoDetectParser();

    /**
     * 解析输入流为纯文本
     *
     * @param inputStream 文档流，调用方负责关闭
     * @return 抽取的正文；内容为空时返回空字符串
     */
    public String parse(InputStream inputStream) {
        BodyContentHandler handler = new BodyContentHandler(MAX_TEXT_LENGTH);
        Metadata metadata = new Metadata();
        try {
            parser.parse(inputStream, handler, metadata, new ParseContext());
            String text = handler.toString();
            if (text.length() >= MAX_TEXT_LENGTH) {
                log.warn("[文档解析] 内容超过上限 {} 字符，已截断，mimeType={}",
                        MAX_TEXT_LENGTH, metadata.get(Metadata.CONTENT_TYPE));
            }
            log.info("[文档解析] 完成 mimeType={}, 字符数={}", metadata.get(Metadata.CONTENT_TYPE), text.length());
            return text;
        } catch (Exception e) {
            log.error("[文档解析] 失败", e);
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "文档解析失败：" + e.getMessage());
        }
    }
}
