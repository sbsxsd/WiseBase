package com.wisebase.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * 链路追踪入口（W9 可观测性）：为每个进入网关的请求确定 traceId 并透传给下游。
 *
 * <p>背景：业务服务的 {@code TraceIdFilter} 位于 wisebase-common（Servlet 栈），
 * 网关是 WebFlux 且刻意不依赖 common，因此必须在这里补上追踪起点，
 * 否则同一次请求会在每个后端服务里各自生成不同的 traceId，日志无法串联。
 *
 * <p>规则：上游已带 {@code X-Trace-Id}（如前端埋点、压测工具）则复用，否则生成 16 位短 ID；
 * 请求头与响应头同时回写，便于用户报障时直接提供。
 *
 * <p>注意：Reactor 线程模型下 MDC 不可靠，网关不写 MDC，只做请求头透传；
 * 日志侧由各后端服务自己的过滤器写入 MDC。
 */
@Component
public class TraceIdGlobalFilter implements GlobalFilter, Ordered {

    public static final String HEADER_TRACE_ID = "X-Trace-Id";

    /** 先于 Sentinel（Integer.MIN_VALUE）之后的业务链路执行，但本身要尽早 */
    private static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String traceId = request.getHeaders().getFirst(HEADER_TRACE_ID);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        String finalTraceId = traceId;
        ServerHttpRequest mutated = request.mutate()
                .headers(headers -> headers.set(HEADER_TRACE_ID, finalTraceId))
                .build();
        // 用 beforeCommit 覆盖写入：下游服务也会回写同名响应头，网关转发后会出现重复值，
        // set 在提交前执行可保证最终只有一个 traceId
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(HEADER_TRACE_ID, finalTraceId);
            return Mono.empty();
        });
        return chain.filter(exchange.mutate().request(mutated).build());
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
