package com.wisebase.teach.client;

import com.wisebase.teach.config.TeachProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 受控网页抓取客户端（P1-B 抓取层）。
 *
 * <p>所有请求先经 {@link SsrfGuard} 校验，再以「关闭自动重定向 + 逐跳复检」的方式抓取：
 * 每次 3xx 都重新校验 Location，避免公网地址跳转到内网；同时限制响应体大小、
 * 请求超时与内容类型，只接受文本/HTML，抓取结果交给上层做 jsoup 清洗与快照。
 *
 * <p>抓取失败统一抛 {@link IllegalStateException}，由上层降级为「仅使用检索摘要」。
 */
@Slf4j
@Component
public class SafeWebFetcher {

    private static final Set<Integer> REDIRECT_STATUS = Set.of(301, 302, 303, 307, 308);
    private static final String USER_AGENT = "WiseBaseFetcher/1.0 (+https://wisebase.local/bot)";
    private static final Pattern CHARSET_PATTERN =
            Pattern.compile("charset\\s*=\\s*\"?([\\w.\\-]+)", Pattern.CASE_INSENSITIVE);

    private final TeachProperties.Research config;
    private final SsrfGuard guard;
    private final HttpClient httpClient;

    public SafeWebFetcher(TeachProperties properties) {
        this.config = properties.getResearch();
        this.guard = new SsrfGuard(config.getFetchAllowedPorts());
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(config.getConnectTimeoutMs()))
                // 关闭自动重定向：每一跳必须重新做 SSRF 校验
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** 抓取结果：最终地址、状态码、内容类型与原始 HTML */
    public record FetchedPage(URI uri, int status, String contentType, String html) {
    }

    /**
     * 抓取网页原始 HTML。
     *
     * @throws IllegalStateException 抓取关闭、校验不通过、HTTP 异常或超限
     */
    public FetchedPage fetch(String rawUrl) {
        if (!config.isFetchEnabled()) {
            throw new IllegalStateException("网页抓取未开启");
        }
        URI uri = guard.check(rawUrl);
        int maxRedirects = Math.max(0, config.getFetchMaxRedirects());
        for (int hop = 0; hop <= maxRedirects; hop++) {
            HttpResponse<InputStream> response = send(uri);
            int status = response.statusCode();
            if (REDIRECT_STATUS.contains(status)) {
                if (hop == maxRedirects) {
                    closeQuietly(response);
                    throw new IllegalStateException("重定向次数超过上限：" + maxRedirects);
                }
                String location = response.headers().firstValue("Location").orElse("").trim();
                closeQuietly(response);
                if (location.isEmpty()) {
                    throw new IllegalStateException("重定向缺少 Location");
                }
                uri = guard.check(resolve(uri, location));
                continue;
            }
            if (status < 200 || status >= 300) {
                closeQuietly(response);
                throw new IllegalStateException("网页抓取失败：HTTP " + status);
            }
            String contentType = response.headers().firstValue("Content-Type").orElse("");
            if (!textual(contentType)) {
                closeQuietly(response);
                throw new IllegalStateException("不支持的内容类型：" + contentType);
            }
            try (InputStream body = response.body()) {
                byte[] data = readLimited(body);
                return new FetchedPage(uri, status, contentType, decode(data, contentType));
            } catch (IOException e) {
                throw new IllegalStateException("读取网页内容失败：" + e.getMessage(), e);
            }
        }
        throw new IllegalStateException("重定向处理异常");
    }

    private HttpResponse<InputStream> send(URI uri) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(Math.max(1000, config.getReadTimeoutMs())))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.1")
                .GET()
                .build();
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("网页抓取被中断", e);
        } catch (IOException e) {
            throw new IllegalStateException("网页抓取失败：" + e.getMessage(), e);
        }
    }

    private static String resolve(URI base, String location) {
        try {
            return base.resolve(location).toString();
        } catch (IllegalArgumentException e) {
            throw new SsrfGuard.BlockedException("重定向地址非法：" + location);
        }
    }

    private byte[] readLimited(InputStream in) throws IOException {
        int maxBytes = Math.max(1024, config.getFetchMaxBytes());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IllegalStateException("网页内容超过大小上限：" + maxBytes + " 字节");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /** 仅接受文本类内容，避免抓取二进制流 */
    static boolean textual(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return true;
        }
        String lower = contentType.toLowerCase(Locale.ROOT);
        return lower.startsWith("text/") || lower.contains("html") || lower.contains("xml");
    }

    /** 优先使用响应头声明的字符集，缺失或非法时回退 UTF-8 */
    static String decode(byte[] data, String contentType) {
        Charset charset = StandardCharsets.UTF_8;
        if (contentType != null) {
            Matcher matcher = CHARSET_PATTERN.matcher(contentType);
            if (matcher.find()) {
                try {
                    charset = Charset.forName(matcher.group(1).trim());
                } catch (Exception ignored) {
                    // 非法字符集名按 UTF-8 处理
                }
            }
        }
        return new String(data, charset);
    }

    private static void closeQuietly(HttpResponse<InputStream> response) {
        try (InputStream ignored = response.body()) {
            // 主动关闭连接，避免非 2xx/重定向响应占用连接池
        } catch (IOException e) {
            log.debug("[teach-fetch] 关闭响应体失败: {}", e.getMessage());
        }
    }
}
