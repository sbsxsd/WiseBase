package com.wisebase.gateway.config;

import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.GatewayCallbackManager;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sentinel 限流/熔断统一降级响应：被 Block 的请求返回统一 JSON（HTTP 429）。
 *
 * <p>不用 starter 自带的 DefaultBlockRequestHandler（返回 "Blocked by Sentinel" 纯文本），
 * 改写为与 wisebase-common {@code Result} 同构的 JSON（code/message/data/traceId/timestamp），
 * 前端按 code 分支提示，与业务错误响应一致。网关刻意不依赖 wisebase-common
 * （避免其 Servlet 侧自动装配进入响应式栈），故这里内联构造同构结构而不引用该类。
 *
 * <p>状态码用 429（限流）而非 503：503 留给下游整体不可用（SERVICE_UNAVAILABLE），
 * 前端可据此区分"稍后重试"与"稍后再试并检查网络"。code 1321 与
 * wisebase-common ErrorCode.RATE_LIMIT_EXCEEDED 保持一致。
 */
@Slf4j
@Configuration
public class SentinelFallbackConfig {

    /** 与 wisebase-common ErrorCode.RATE_LIMIT_EXCEEDED 对齐的业务码 */
    private static final int CODE_RATE_LIMIT_EXCEEDED = 1321;
    private static final String MSG_RATE_LIMIT_EXCEEDED = "请求过于频繁，请稍后重试";

    @PostConstruct
    public void initBlockHandler() {
        BlockRequestHandler handler = this::handleBlock;
        GatewayCallbackManager.setBlockHandler(handler);
        log.info("[Sentinel] 网关统一降级响应已注册（HTTP 429 + Result 同构 JSON）");
    }

    /** 限流/熔断命中：返回统一 Result 同构 JSON，HTTP 429 */
    private Mono<ServerResponse> handleBlock(ServerWebExchange exchange, Throwable throwable) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", CODE_RATE_LIMIT_EXCEEDED);
        body.put("message", MSG_RATE_LIMIT_EXCEEDED);
        body.put("data", null);
        body.put("timestamp", System.currentTimeMillis());
        return ServerResponse.status(HttpStatus.TOO_MANY_REQUESTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body);
    }
}
