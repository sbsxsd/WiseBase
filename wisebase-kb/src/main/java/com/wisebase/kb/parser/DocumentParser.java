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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 文档解析器：用 Tika 统一抽取 PDF / Word / Markdown / HTML / 纯文本的正文。
 *
 * <p>Tika 通过 {@link AutoDetectParser} 自动识别格式，因此新增格式只需增加依赖，
 * 无需改代码（这也是这里不做策略模式的原因）。
 *
 * <p>抽取结果做了长度上限保护，避免超大文件把内存打满。
 *
 * <p>超时保护：Tika 2.9 的标准解析器并不消费 ParseContext 里的超时设置
 * （{@code TikaTaskTimeout} 仅被外部命令解析器使用），因此在本方法外层用
 * 「独立线程池 + 有界等待」实现超时：畸形/损坏文件不会长期占用 MQ 消费者线程
 * （prefetch=1 下单文件慢解析会阻塞整条队列）。
 * 局限：阻塞中的解析线程无法被 cancel 真正中断，会在解析自然结束后释放，
 * 因此线程池大小固定，避免畸形文件堆积把线程占满。
 */
@Slf4j
@Component
public class DocumentParser {

    /** 单文档抽取字符上限，超出部分截断并告警 */
    private static final int MAX_TEXT_LENGTH = 5_000_000;

    /** 单文档解析超时（毫秒）：超时判定为不可恢复的解析失败 */
    private static final long PARSE_TIMEOUT_MS = 120_000L;

    /** 解析线程命名序号（仅用于日志可读性） */
    private static final AtomicInteger PARSE_THREAD_SEQ = new AtomicInteger();

    /**
     * 解析线程池：解析是阻塞 IO + 重 CPU，且超时后线程无法中断，
     * 故用固定小池而非公共池，异常文件最多占用 4 个线程且不影响其它请求。
     */
    private static final ExecutorService PARSE_EXECUTOR = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "wb-parse-" + PARSE_THREAD_SEQ.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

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
        Future<String> task = PARSE_EXECUTOR.submit(() -> {
            parser.parse(inputStream, handler, metadata, new ParseContext());
            return handler.toString();
        });

        String text;
        try {
            text = task.get(PARSE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // 超时后关闭上游流可让仍在解析的线程尽快因 IOException 退出
            task.cancel(true);
            log.error("[文档解析] 超时 {}ms，判定解析失败（文件可能损坏或结构异常）", PARSE_TIMEOUT_MS);
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED,
                    "文档解析超时（超过 " + PARSE_TIMEOUT_MS + "ms），请检查文件是否损坏");
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "文档解析被中断");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.error("[文档解析] 失败", cause);
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "文档解析失败：" + cause.getMessage());
        }

        if (text.length() >= MAX_TEXT_LENGTH) {
            log.warn("[文档解析] 内容超过上限 {} 字符，已截断，mimeType={}",
                    MAX_TEXT_LENGTH, metadata.get(Metadata.CONTENT_TYPE));
        }
        log.info("[文档解析] 完成 mimeType={}, 字符数={}", metadata.get(Metadata.CONTENT_TYPE), text.length());
        return text;
    }
}
