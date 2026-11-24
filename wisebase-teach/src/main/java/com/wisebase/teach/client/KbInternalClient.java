package com.wisebase.teach.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.wisebase.teach.config.TeachProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * kb 内部接口客户端。
 *
 * <p>P0 依赖 kb 侧后续补齐 {@code /api/internal/search}。接口不可用时降级为空结果，
 * 由生成链路使用模型通用知识并在文档中标注，不阻塞主流程。
 */
@Slf4j
@Component
public class KbInternalClient {

    private final RestClient restClient;
    private final TeachProperties properties;

    public KbInternalClient(TeachProperties properties) {
        this.properties = properties;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getKb().getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(properties.getKb().getReadTimeoutMs()));
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(properties.getKb().getBaseUrl())
                .build();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ApiResp<T>(int code, String message, T data, boolean success) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KbRef(Long chunkId, Long docId, String docName, Integer seq,
                        String content, Double score, Double rerankScore) {
    }

    /** 内部混合检索；失败返回空列表（P0 降级） */
    public List<KbRef> search(Long tenantId, Long userId, Long kbId, String query, int topK) {
        if (kbId == null || query == null || query.isBlank()) {
            return Collections.emptyList();
        }
        try {
            ApiResp<List<KbRef>> resp = restClient.post()
                    .uri("/api/internal/search")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .header("X-Internal-Token", safe(properties.getKb().getInternalToken()))
                    .header("X-Tenant-Id", String.valueOf(tenantId))
                    .header("X-User-Id", String.valueOf(userId))
                    .body(Map.of("kbId", kbId, "query", query, "topK", topK))
                    .retrieve()
                    .body(new ParameterizedTypeReference<ApiResp<List<KbRef>>>() {
                    });
            if (resp == null || !resp.success() || resp.data() == null) {
                log.warn("[teach-kb] 检索返回异常 kbId={}, message={}", kbId, resp == null ? "空响应" : resp.message());
                return Collections.emptyList();
            }
            return resp.data();
        } catch (Exception e) {
            log.warn("[teach-kb] 内部检索不可用，降级为空结果 kbId={}: {}", kbId, e.getMessage());
            return Collections.emptyList();
        }
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
