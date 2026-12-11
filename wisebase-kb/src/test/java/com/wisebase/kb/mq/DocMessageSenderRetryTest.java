package com.wisebase.kb.mq;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

/**
 * P2 指数退避：第 n 次重试延迟 = base × multiplier^(n-1)，封顶 max；
 * 消息级 expiration 正确写入（覆盖队列固定 TTL）。
 */
@ExtendWith(MockitoExtension.class)
class DocMessageSenderRetryTest {

    @Mock
    private RabbitTemplate rabbitTemplate;

    private DocMessageSender newSender(long base, double multiplier, long max, int maxRetry) {
        MqProperties props = new MqProperties();
        props.setRetryIntervalMs(base);
        props.setRetryBackoffMultiplier(multiplier);
        props.setRetryMaxIntervalMs(max);
        props.setMaxRetry(maxRetry);
        return new DocMessageSender(rabbitTemplate, props);
    }

    @Test
    void backoffDelayGrowsExponentiallyAndCaps() {
        // 30s 基准、2 倍率、5min 上限：30s → 60s → 120s → 240s → 300s(封顶)
        DocMessageSender sender = newSender(30_000L, 2.0, 300_000L, 5);
        assertEquals(30_000L, sender.retryDelayMs(1));
        assertEquals(60_000L, sender.retryDelayMs(2));
        assertEquals(120_000L, sender.retryDelayMs(3));
        assertEquals(240_000L, sender.retryDelayMs(4));
        assertEquals(300_000L, sender.retryDelayMs(5));
        assertEquals(300_000L, sender.retryDelayMs(10));
    }

    @Test
    void retryMessageCarriesExpirationAndDocId() {
        DocMessageSender sender = newSender(30_000L, 2.0, 300_000L, 3);
        sender.sendRetry(RabbitConfig.RK_PARSE, DocMessage.first(42L), "解析超时");

        ArgumentCaptor<org.springframework.amqp.core.MessagePostProcessor> captor =
                ArgumentCaptor.forClass(org.springframework.amqp.core.MessagePostProcessor.class);
        Mockito.verify(rabbitTemplate).convertAndSend(
                eq(RabbitConfig.EXCHANGE), eq("doc.parse.retry"), any(DocMessage.class),
                captor.capture(), any(org.springframework.amqp.rabbit.connection.CorrelationData.class));

        Message message = Mockito.mock(Message.class);
        Mockito.when(message.getMessageProperties()).thenReturn(new MessagePropertiesHolder().props());
        // postProcess 后应同时带上消息级 TTL（第一次重试 = 30s）与 docId 头
        Message processed = captor.getValue().postProcessMessage(message);
        assertEquals("30000", processed.getMessageProperties().getExpiration());
        assertEquals("42", processed.getMessageProperties().getHeader(RabbitConfig.HEADER_DOC_ID));
    }

    @Test
    void maxRetryExposesConfiguredLimit() {
        DocMessageSender sender = newSender(30_000L, 2.0, 300_000L, 7);
        assertEquals(7, sender.maxRetry());
        assertTrue(sender.retryDelayMs(1) > 0);
    }

    /** MessageProperties 直接可实例化（非接口） */
    private static class MessagePropertiesHolder {
        org.springframework.amqp.core.MessageProperties props() {
            return new org.springframework.amqp.core.MessageProperties();
        }
    }
}
