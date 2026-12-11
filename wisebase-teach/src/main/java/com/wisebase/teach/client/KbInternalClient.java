package com.wisebase.teach.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.wisebase.common.web.TraceIdPropagationInterceptor;
import com.wisebase.teach.config.TeachProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.client.loadbalancer.DeferringLoadBalancerInterceptor;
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
 *
 * <p>服务发现（P1 微服务化）：{@link DeferringLoadBalancerInterceptor} +
 * {@code http://{服务名}}，按 Nacos 实例负载均衡；/api/internal/** 不经网关暴露，
 * 仅限服务间 lb 直调（纵深防御）。
 */
@Slf4j
@Component
public class KbInternalClient {

    private final RestClient restClient;
    private final TeachProperties properties;

    public KbInternalClient(DeferringLoadBalancerInterceptor lbInterceptor,
                            TraceIdPropagationInterceptor traceIdInterceptor,
                            TeachProperties properties) {
        this.properties = properties;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getKb().getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(properties.getKb().getReadTimeoutMs()));
        // 独立 Builder：AiConfig 中的 Builder 为单例且供 Spring AI 使用，不能在此追加拦截器
        this.restClient = RestClient.builder()
                .requestInterceptor(lbInterceptor)
                .requestInterceptor(traceIdInterceptor)
                .requestFactory(factory)
                .baseUrl("http://" + properties.getKb().getServiceName())
                .build();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ApiResp<T>(int code, String message, T data, boolean success) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KbRef(Long chunkId, Long docId, String docName, Integer seq,
                        String content, Double score, Double rerankScore) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ResearchKbVO(Long kbId, boolean reused) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ResearchDocVO(Long docId, boolean reused) {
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

    /**
     * 确保租户存在研究素材库，返回 kbId；失败返回 null（入库降级跳过）。
     */
    public Long ensureResearchKb(Long tenantId, Long userId) {
        if (tenantId == null) {
            return null;
        }
        try {
            ApiResp<ResearchKbVO> resp = restClient.post()
                    .uri("/api/internal/research/kb")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .header("X-Internal-Token", safe(properties.getKb().getInternalToken()))
                    .header("X-Tenant-Id", String.valueOf(tenantId))
                    .header("X-User-Id", String.valueOf(userId == null ? 0L : userId))
                    .retrieve()
                    .body(new ParameterizedTypeReference<ApiResp<ResearchKbVO>>() {
                    });
            if (resp == null || !resp.success() || resp.data() == null || resp.data().kbId() == null) {
                log.warn("[teach-kb] 研究素材库建库异常: {}", resp == null ? "空响应" : resp.message());
                return null;
            }
            return resp.data().kbId();
        } catch (Exception e) {
            log.warn("[teach-kb] 研究素材库建库失败，入库降级跳过: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 网页素材入库（kb 侧按来源去重键幂等），返回 docId；失败或命中复用语义由 kb 返回。
     * 失败返回 null，仅影响素材沉淀，不影响本次章节生成。
     */
    public Long ingestResearchDoc(Long tenantId, Long userId, Long kbId,
                                  String title, String url, String content) {
        if (kbId == null || url == null || url.isBlank() || content == null || content.isBlank()) {
            return null;
        }
        try {
            ApiResp<ResearchDocVO> resp = restClient.post()
                    .uri("/api/internal/research/doc")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .header("X-Internal-Token", safe(properties.getKb().getInternalToken()))
                    .header("X-Tenant-Id", String.valueOf(tenantId))
                    .header("X-User-Id", String.valueOf(userId == null ? 0L : userId))
                    .body(Map.of("kbId", kbId, "title", safe(title), "url", url, "content", content))
                    .retrieve()
                    .body(new ParameterizedTypeReference<ApiResp<ResearchDocVO>>() {
                    });
            if (resp == null || !resp.success() || resp.data() == null) {
                log.warn("[teach-kb] 素材入库异常 url={}: {}", url, resp == null ? "空响应" : resp.message());
                return null;
            }
            return resp.data().docId();
        } catch (Exception e) {
            log.warn("[teach-kb] 素材入库失败，仅影响素材沉淀 url={}: {}", url, e.getMessage());
            return null;
        }
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
