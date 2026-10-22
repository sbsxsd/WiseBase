package com.wisebase.kb.mq;

import com.rabbitmq.client.Channel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;

import java.io.IOException;

/**
 * 三段式消费者的公共骨架：手动 ACK + 失败自动重试/死信投递 + 投递失败兜底 nack。
 *
 * <p>消费结果控制：
 * <ul>
 *   <li>业务成功（含幂等拒绝）→ ACK</li>
 *   <li>业务异常 → 未超限投延迟重试 / 超限投死信，然后 ACK 原消息</li>
 *   <li>重试/死信投递本身失败（Broker 不可用等）→ nack(requeue=false)，
 *       由业务队列预配置的 DLX 兜底进入死信队列，避免无界重投</li>
 * </ul>
 */
@Slf4j
public abstract class AbstractStageConsumer {

    protected final DocMessageSender sender;

    protected AbstractStageConsumer(DocMessageSender sender) {
        this.sender = sender;
    }

    protected void handleMessage(DocMessage msg, Message raw, Channel channel) throws Exception {
        long tag = raw.getMessageProperties().getDeliveryTag();
        try {
            boolean accepted = process(msg.docId());
            if (accepted) {
                forward(msg.docId());
            } else {
                log.info("[{}] 幂等拒绝：状态不符或文档已删，任务丢弃 docId={}", stage(), msg.docId());
            }
            channel.basicAck(tag, false);
        } catch (Exception e) {
            String error = summarize(e);
            log.error("[{}] 处理失败 docId={}, 第 {} 次尝试, 原因={}",
                    stage(), msg.docId(), msg.retryCount() + 1, error, e);
            try {
                if (msg.retryCount() < sender.maxRetry()) {
                    sender.sendRetry(routingKey(), msg, error);
                } else {
                    sender.sendDead(msg, routingKey(), error);
                }
                channel.basicAck(tag, false);
            } catch (Exception sendErr) {
                log.error("[{}] 重试/死信消息投递失败，nack 交由队列 DLX 兜底 docId={}",
                        stage(), msg.docId(), sendErr);
                channel.basicNack(tag, false, false);
            }
        }
    }

    /** 执行本阶段业务，抛异常视为失败 */
    protected abstract boolean process(Long docId) throws Exception;

    /** 本阶段成功后的下一段投递，默认无（末段） */
    protected void forward(Long docId) {
    }

    /** 阶段名（日志用） */
    protected abstract String stage();

    /** 本阶段的业务 routing key（重试消息据此路由到对应延迟重试队列） */
    protected abstract String routingKey();

    private static String summarize(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() <= 500 ? msg : msg.substring(0, 500);
    }
}
