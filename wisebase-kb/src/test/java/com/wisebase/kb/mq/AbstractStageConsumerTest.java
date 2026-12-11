package com.wisebase.kb.mq;

import com.rabbitmq.client.Channel;
import com.wisebase.kb.exception.NonRetryableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P2 管道增强：消费骨架的失败路由矩阵——
 * 一般异常按次数走「指数退避重试 → 死信」，确定性异常直接跳过重试转死信。
 */
class AbstractStageConsumerTest {

    private DocMessageSender sender;
    private Channel channel;
    private TestConsumer consumer;

    /** 固定失败的可控实现 */
    static class TestConsumer extends AbstractStageConsumer {
        private final boolean fail;
        private final RuntimeException error;
        private boolean forwarded;

        TestConsumer(DocMessageSender sender, boolean fail, RuntimeException error) {
            super(sender, new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
            this.fail = fail;
            this.error = error;
        }

        @Override
        protected boolean process(Long docId) {
            if (fail) {
                throw error;
            }
            return true;
        }

        @Override
        protected void forward(Long docId) {
            forwarded = true;
        }

        @Override
        protected String stage() {
            return "测试";
        }

        @Override
        protected String routingKey() {
            return "doc.parse";
        }
    }

    @BeforeEach
    void setUp() {
        sender = Mockito.mock(DocMessageSender.class);
        channel = Mockito.mock(Channel.class);
        when(sender.maxRetry()).thenReturn(3);
    }

    private Message raw() {
        return new Message(new byte[0], new MessageProperties());
    }

    @Test
    void successForwardsAndAcks() throws Exception {
        consumer = new TestConsumer(sender, false, null);
        consumer.handleMessage(DocMessage.first(1L), raw(), channel);

        verify(sender, never()).sendRetry(anyString(), any(), anyString());
        verify(sender, never()).sendDead(any(), anyString(), anyString());
        verify(channel).basicAck(anyLong(), eq(false));
        org.junit.jupiter.api.Assertions.assertTrue(consumer.forwarded);
    }

    @Test
    void transientFailureUnderLimitRetries() throws Exception {
        consumer = new TestConsumer(sender, true, new IllegalStateException("db timeout"));
        consumer.handleMessage(DocMessage.first(1L), raw(), channel);

        verify(sender).sendRetry(eq("doc.parse"), any(), anyString());
        verify(sender, never()).sendDead(any(), anyString(), anyString());
        verify(channel).basicAck(anyLong(), eq(false));
    }

    @Test
    void transientFailureExhaustedGoesDead() throws Exception {
        consumer = new TestConsumer(sender, true, new IllegalStateException("db timeout"));
        consumer.handleMessage(new DocMessage(1L, 3, "前因"), raw(), channel);

        verify(sender, never()).sendRetry(anyString(), any(), anyString());
        verify(sender).sendDead(any(), eq("doc.parse"), anyString());
        verify(channel).basicAck(anyLong(), eq(false));
    }

    @Test
    void nonRetryableSkipsAllRetriesImmediately() throws Exception {
        // 确定性失败：第 1 次失败就直接死信，不走任何自动重试
        consumer = new TestConsumer(sender, true, new NonRetryableException("文档已加密"));
        consumer.handleMessage(DocMessage.first(1L), raw(), channel);

        verify(sender, never()).sendRetry(anyString(), any(), anyString());
        verify(sender).sendDead(any(), eq("doc.parse"),
                eq("确定性失败：文档已加密"));
        verify(channel).basicAck(anyLong(), eq(false));
    }

    @Test
    void deliveryFailureNacksToFallbackDlx() throws Exception {
        // 重试投递本身失败（Broker 不可用）：nack 交由业务队列 DLX 兜底
        consumer = new TestConsumer(sender, true, new IllegalStateException("db timeout"));
        doThrow(new RuntimeException("broker down")).when(sender)
                .sendRetry(anyString(), any(), anyString());
        consumer.handleMessage(DocMessage.first(1L), raw(), channel);

        verify(channel).basicNack(anyLong(), eq(false), eq(false));
        verify(channel, never()).basicAck(anyLong(), eq(false));
    }

    private static long anyLong() {
        return org.mockito.ArgumentMatchers.anyLong();
    }
}
