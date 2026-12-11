package com.wisebase.agent.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.wisebase.agent.config.AgentProperties;
import com.wisebase.agent.config.DigestProperties;
import com.wisebase.common.web.TraceIdPropagationInterceptor;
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
import java.util.Map;

/**
 * kb 内部接口客户端（简报素材入库）：与 teach 的 KbInternalClient 同一套约定。
 *
 * <p>定时任务没有用户 JWT，只能走 /api/internal/**（X-Internal-Token 校验 +
 * X-Tenant-Id/X-User-Id 显式传身份）。任何失败都降级为 null，不影响简报正文生成。
 */
@Slf4j
@Component
public class KbInternalDigestClient {

    private final RestClient restClient;
    private final DigestProperties properties;

    public KbInternalDigestClient(DeferringLoadBalancerInterceptor lbInterceptor,
                                  TraceIdPropagationInterceptor traceIdInterceptor,
                                  AgentProperties agentProperties,
                                  DigestProperties properties) {
        this.properties = properties;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(agentProperties.getKb().getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(agentProperties.getKb().getReadTimeoutMs()));
        this.restClient = RestClient.builder()
                .requestInterceptor(lbInterceptor)
                .requestInterceptor(traceIdInterceptor)
                .requestFactory(factory)
                .baseUrl("http://" + agentProperties.getKb().getServiceName())
                .build();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ApiResp<T>(int code, String message, T data, boolean success) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ResearchKbVO(Long kbId, boolean reused) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ResearchDocVO(Long docId, boolean reused) {
    }

    /** 确保租户研究素材库存在，返回 kbId；失败返回 null */
    public Long ensureResearchKb(Long tenantId, Long userId) {
        try {
            ApiResp<ResearchKbVO> resp = restClient.post()
                    .uri("/api/internal/research/kb")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .header("X-Internal-Token", safe(properties.getInternalToken()))
                    .header("X-Tenant-Id", String.valueOf(tenantId))
                    .header("X-User-Id", String.valueOf(userId == null ? 0L : userId))
                    .retrieve()
                    .body(new ParameterizedTypeReference<ApiResp<ResearchKbVO>>() {
                    });
            if (resp == null || !resp.success() || resp.data() == null || resp.data().kbId() == null) {
                log.warn("[简报] 研究素材库不可用: {}", resp == null ? "空响应" : resp.message());
                return null;
            }
            return resp.data().kbId();
        } catch (Exception e) {
            log.warn("[简报] 研究素材库建库失败: {}", e.getMessage());
            return null;
        }
    }

    /** 素材入库（kb 侧按 URL 幂等去重），返回 docId；失败返回 null */
    public Long ingest(Long tenantId, Long userId, Long kbId, String title, String url, String content) {
        try {
            ApiResp<ResearchDocVO> resp = restClient.post()
                    .uri("/api/internal/research/doc")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .header("X-Internal-Token", safe(properties.getInternalToken()))
                    .header("X-Tenant-Id", String.valueOf(tenantId))
                    .header("X-User-Id", String.valueOf(userId == null ? 0L : userId))
                    .body(Map.of("kbId", kbId, "title", safe(title), "url", safe(url), "content", safe(content)))
                    .retrieve()
                    .body(new ParameterizedTypeReference<ApiResp<ResearchDocVO>>() {
                    });
            if (resp == null || !resp.success() || resp.data() == null) {
                log.warn("[简报] 素材入库异常 url={}: {}", url, resp == null ? "空响应" : resp.message());
                return null;
            }
            return resp.data().docId();
        } catch (Exception e) {
            log.warn("[简报] 素材入库失败 url={}: {}", url, e.getMessage());
            return null;
        }
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
