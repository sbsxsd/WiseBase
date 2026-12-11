package com.wisebase.agent.client;

import com.wisebase.agent.config.AgentProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.wisebase.common.web.TraceIdPropagationInterceptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.client.loadbalancer.DeferringLoadBalancerInterceptor;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * kb 服务调用客户端：供 kb_stats / kb_search 两个工具使用。
 *
 * <p>与 chat 服务 KbSearchClient 的关键差异：agent 的工具执行发生在 Spring AI 的
 * Reactor 线程（非 HTTP 请求线程），{@code RequestContextHolder} 早已失效，
 * 无法在工具方法内从当前线程取 Authorization 头。因此改为
 * <b>请求线程同步段捕获 authHeader → 作为参数传入工具 → 工具转发给本客户端</b>，
 * 鉴权透传机制本身不变（agent 与 kb 共用同一 JWT secret）。
 *
 * <p>服务发现（P1 微服务化）：{@link DeferringLoadBalancerInterceptor} +
 * {@code http://{服务名}}，按 Nacos 实例负载均衡，kb 可水平扩容。
 */
@Slf4j
@Component
public class KbClient {

    private final RestClient restClient;

    public KbClient(DeferringLoadBalancerInterceptor lbInterceptor,
                    TraceIdPropagationInterceptor traceIdInterceptor,
                    AgentProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getKb().getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getKb().getReadTimeoutMs()));
        this.restClient = RestClient.builder()
                .requestInterceptor(lbInterceptor)
                .requestInterceptor(traceIdInterceptor)
                .requestFactory(requestFactory)
                .baseUrl("http://" + properties.getKb().getServiceName())
                .build();
    }

    /** kb 服务统一返回体（仅解析需要的字段） */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ApiResp<T>(int code, String message, T data, boolean success) {
    }

    /** 知识库条目（kb_stats 工具返回给模型） */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KbSummary(Long id, String name, String description,
                            Integer docCount, String visibility) {
    }

    /** 检索命中切片（kb_search 工具返回给模型，字段与 kb /api/search 对齐） */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KbRef(Long chunkId, String docName, Integer seq,
                        String content, Double score, Double rerankScore) {
    }

    /**
     * 混合检索指定知识库。失败（HTTP 异常 / 超时 / 业务码非 0）抛 RuntimeException，
     * 由工具层捕获转为给模型的错误说明文本。
     */
    public List<KbRef> search(String authHeader, Long kbId, String query, int topK) {
        try {
            ApiResp<List<KbRef>> resp = restClient.post()
                    .uri("/api/search")
                    .header(HttpHeaders.AUTHORIZATION, authHeader)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("kbId", kbId, "query", query, "topK", topK))
                    .retrieve()
                    .body(new ParameterizedTypeReference<ApiResp<List<KbRef>>>() {
                    });
            if (resp == null || !resp.success() || resp.data() == null) {
                throw new IllegalStateException("检索服务返回异常："
                        + (resp == null ? "空响应" : resp.message() + "（code=" + resp.code() + "）"));
            }
            return resp.data();
        } catch (RestClientResponseException e) {
            // 越权/不存在时 kb 按 KB_NOT_FOUND 返回，把业务信息透给模型用于向用户解释
            throw new IllegalStateException("检索调用失败：HTTP " + e.getStatusCode().value()
                    + "，" + e.getResponseBodyAsString());
        } catch (ResourceAccessException e) {
            log.error("[kb_search] kb 服务不可用（连接失败或超时）kbId={}", kbId, e);
            throw new IllegalStateException("检索服务暂时不可用");
        }
    }

    /**
     * 查询当前用户可访问的知识库列表（我创建的 + 租户共享），单页取 50 条。
     */
    public List<KbSummary> listMyKb(String authHeader) {
        try {
            ApiResp<List<KbSummary>> resp = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/api/kb")
                            .queryParam("pageNum", 1)
                            .queryParam("pageSize", 50)
                            .build())
                    .header(HttpHeaders.AUTHORIZATION, authHeader)
                    .retrieve()
                    .body(new ParameterizedTypeReference<ApiResp<List<KbSummary>>>() {
                    });
            if (resp == null || !resp.success() || resp.data() == null) {
                throw new IllegalStateException("知识库列表返回异常："
                        + (resp == null ? "空响应" : resp.message() + "（code=" + resp.code() + "）"));
            }
            return resp.data();
        } catch (RestClientResponseException e) {
            throw new IllegalStateException("知识库列表调用失败：HTTP " + e.getStatusCode().value()
                    + "，" + e.getResponseBodyAsString());
        } catch (ResourceAccessException e) {
            log.error("[kb_stats] kb 服务不可用（连接失败或超时）", e);
            throw new IllegalStateException("知识库服务暂时不可用");
        }
    }
}
