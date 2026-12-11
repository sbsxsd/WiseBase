package com.wisebase.teach.service;

import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TEACH-12 有界重试的瞬时错误判定回归：仅连接/超时/网关类错误重试，
 * Spring AI 内部重试耗尽（RetryExhausted）与参数类错误不重试。
 */
class LlmServiceTransientErrorTest {

    private final LlmService llmService = new LlmService(null, null, () -> "test-model");

    @Test
    void timeoutIsTransient() {
        assertTrue(llmService.transientError(new SocketTimeoutException("Read timed out")));
    }

    @Test
    void connectionRefusedIsTransient() {
        assertTrue(llmService.transientError(new ConnectException("Connection refused")));
    }

    @Test
    void gatewayErrorsAreTransient() {
        assertTrue(llmService.transientError(new RuntimeException("503 Service Unavailable")));
        assertTrue(llmService.transientError(new RuntimeException("HTTP 502 Bad Gateway")));
    }

    @Test
    void springAiRetryExhaustedIsNotRetriedAgain() {
        // 内部 RetryTemplate 已耗尽（最坏 10 次），外层再重试会造成 2×10 次调用
        assertFalse(llmService.transientError(
                new RuntimeException("Retry exhausted: 503 Service Unavailable")));
        assertTrue(new RuntimeException("Retry exhausted: x").getMessage().toLowerCase().contains("retry"));
    }

    @Test
    void parameterErrorsAreNotTransient() {
        assertFalse(llmService.transientError(new IllegalArgumentException("model not found")));
        assertFalse(llmService.transientError(new IllegalStateException("模型返回空内容")));
    }
}
