package com.wisebase.chat.client;

import com.wisebase.chat.config.SearchProperties;
import com.wisebase.chat.dto.RefVO;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;

/**
 * kb 服务调用客户端：混合检索 + 知识库校验。
 *
 * <p>鉴权透传：从当前请求线程取 Authorization 头原样转发——chat 与 kb 共用同一 JWT secret，
 * kb 的鉴权拦截器验签后即可拿到用户/租户上下文，实现服务间身份传递（M2 引网关后此机制不变）。
 * 因此检索调用必须发生在 HTTP 请求线程内（本项目同步管道满足）。
 */
@Slf4j
@Component
public class KbSearchClient {

    private final RestClient restClient;

    public KbSearchClient(SearchProperties properties) {
        this.restClient = RestClient.builder().baseUrl(properties.getBaseUrl()).build();
    }

    /** kb 服务统一返回体（仅解析需要的字段） */
    record ApiResp<T>(int code, String message, T data, boolean success) {
    }

    /** kb 知识库详情（校验用） */
    record KbBasicVO(Long id, String name) {
    }

    /** 混合检索，失败抛 SEARCH_FAILED */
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
            throw new BusinessException(ErrorCode.SEARCH_FAILED,
                    "检索服务调用失败：HTTP " + e.getStatusCode().value());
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
            throw new BusinessException(ErrorCode.PARAM_ERROR,
                    "知识库校验调用失败：HTTP " + e.getStatusCode().value());
        }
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
