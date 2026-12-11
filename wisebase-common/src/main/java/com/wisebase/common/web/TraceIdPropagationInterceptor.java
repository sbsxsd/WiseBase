package com.wisebase.common.web;

import org.slf4j.MDC;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

/**
 * 出站链路追踪透传：把当前请求线程 MDC 中的 traceId 写入下游请求头。
 *
 * <p>服务间调用（chat/agent/teach → kb）是 lb 直连、不经网关，
 * 若不主动透传，下游会为新请求生成新 traceId，跨服务链路在该跳断开。
 *
 * <p>局限：只能读到当前线程的 MDC。异步任务（如 teach 的生成 Job 线程）中
 * MDC 可能为空，此时不透传、由下游自行生成，不影响主链路可用性。
 */
public class TraceIdPropagationInterceptor implements ClientHttpRequestInterceptor {

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
                                        ClientHttpRequestExecution execution) throws IOException {
        String traceId = MDC.get(TraceIdFilter.TRACE_ID);
        if (traceId != null && !traceId.isBlank() && !request.getHeaders().containsKey(TraceIdFilter.HEADER_TRACE_ID)) {
            request.getHeaders().set(TraceIdFilter.HEADER_TRACE_ID, traceId);
        }
        return execution.execute(request, body);
    }
}
