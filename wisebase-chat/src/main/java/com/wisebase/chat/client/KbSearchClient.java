package com.wisebase.chat.client;

import com.wisebase.chat.config.SearchProperties;
import com.wisebase.chat.dto.RefVO;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.web.TraceIdPropagationInterceptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.client.loadbalancer.DeferringLoadBalancerInterceptor;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * kb 服务调用客户端：混合检索 + 知识库校验。
 *
 * <p>服务发现（P1 微服务化）：注入 {@link DeferringLoadBalancerInterceptor} 作为请求拦截器，
 * baseUrl 为 {@code http://{服务名}}，由 Spring Cloud LoadBalancer 按 Nacos 实例负载均衡——
 * kb 可水平扩容，不再依赖硬编码地址。
 *
 * <p>鉴权透传：从当前请求线程取 Authorization 头原样转发——chat 与 kb 共用同一 JWT secret，
 * kb 的鉴权拦截器验签后即可拿到用户/租户上下文，实现服务间身份传递。
 * 因此检索调用必须发生在 HTTP 请求线程内（本项目同步管道满足）。
 */
@Slf4j
@Component
public class KbSearchClient {

    private final RestClient restClient;

    public KbSearchClient(DeferringLoadBalancerInterceptor lbInterceptor,
                          TraceIdPropagationInterceptor traceIdInterceptor,
                          SearchProperties properties) {
        // 显式设置连接/读取超时：RestClient 默认无超时，kb 挂起会把 chat 的请求线程逐个拖死
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));
        // 用独立 Builder（不注入全局 Builder）：避免影响 Spring AI 等使用无限定符 RestClient.Builder 的组件
        this.restClient = RestClient.builder()
                .requestInterceptor(lbInterceptor)
                .requestInterceptor(traceIdInterceptor)
                .requestFactory(requestFactory)
                .baseUrl("http://" + properties.getServiceName())
                .build();
    }

    /** kb 服务统一返回体（仅解析需要的字段） */
    record ApiResp<T>(int code, String message, T data, boolean success) {
    }

    /** kb 知识库详情（校验用） */
    record KbBasicVO(Long id, String name) {
    }

    /** 混合检索，失败（HTTP 异常 / 连接或读取超时）抛 SEARCH_FAILED */
    public List<RefVO> search(Long kbId, String query, int topK) {
        try {
            ApiResp<List<RefVO>> resp = restClient.post()
                    .uri("/api/search")
                    .header(HttpHeaders.AUTHORIZATION, authHeader())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("kbId", kbId, "query", query, "topK", topK))
                    .retrieve()
                    .body(new ParameterizedTypeReference<ApiResp<List<RefVO>>>() {
                    });
            if (resp == null || !resp.success() || resp.data() == null) {
                throw new BusinessException(ErrorCode.SEARCH_FAILED,
                        "检索服务返回异常：" + (resp == null ? "空响应" : resp.message()));
            }
            return resp.data();
        } catch (RestClientResponseException e) {
            // S4#43：kb 的 401/403 不能被统一报成"检索失败/参数错误"，
            // 否则登录过期或越权会被前端当成普通业务错误，无法触发跳登录
            throw httpError(e, ErrorCode.SEARCH_FAILED, "检索服务调用");
        } catch (ResourceAccessException e) {
            log.error("[检索] kb 服务不可用（连接失败或超时）kbId={}", kbId, e);
            throw new BusinessException(ErrorCode.SEARCH_FAILED, "检索服务暂时不可用，请稍后重试");
        }
    }

    /** 校验知识库存在且当前用户可见（越权时 kb 按 1101 返回），失败抛对应业务异常 */
    public void requireKb(Long kbId) {
        try {
            ApiResp<KbBasicVO> resp = restClient.get()
                    .uri("/api/kb/{id}", kbId)
                    .header(HttpHeaders.AUTHORIZATION, authHeader())
                    .retrieve()
                    .body(new ParameterizedTypeReference<ApiResp<KbBasicVO>>() {
                    });
            if (resp != null && resp.success() && resp.data() != null) {
                return;
            }
            int code = resp == null ? 0 : resp.code();
            String message = resp == null ? "空响应" : resp.message();
            if (code == ErrorCode.KB_NOT_FOUND.getCode()) {
                throw new BusinessException(ErrorCode.KB_NOT_FOUND);
            }
            throw new BusinessException(ErrorCode.PARAM_ERROR, "知识库校验失败：" + message);
        } catch (RestClientResponseException e) {
            throw httpError(e, ErrorCode.SERVICE_UNAVAILABLE, "知识库校验调用");
        } catch (ResourceAccessException e) {
            log.error("[知识库校验] kb 服务不可用（连接失败或超时）kbId={}", kbId, e);
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "知识库服务暂时不可用，请稍后重试");
        }
    }

    /**
     * HTTP 状态 → 业务错误码（S4#43）：鉴权类错误保持原语义，5xx 用调用方给的降级码，
     * 其余 4xx 视为参数/资源问题。message 保留 HTTP 状态便于排查。
     */
    private BusinessException httpError(RestClientResponseException e, ErrorCode fallback, String action) {
        int status = e.getStatusCode().value();
        return switch (status) {
            case 401 -> new BusinessException(ErrorCode.UNAUTHORIZED);
            case 403 -> new BusinessException(ErrorCode.FORBIDDEN);
            case 404 -> new BusinessException(ErrorCode.KB_NOT_FOUND);
            default -> {
                ErrorCode code = status >= 500 ? fallback : ErrorCode.PARAM_ERROR;
                yield new BusinessException(code, action + "失败：HTTP " + status);
            }
        };
    }

    private String authHeader() {
        ServletRequestAttributes attrs =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        String auth = attrs.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
        if (!StringUtils.hasText(auth)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return auth;
    }
}
