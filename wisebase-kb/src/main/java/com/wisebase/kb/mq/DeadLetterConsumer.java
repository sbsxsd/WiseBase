package com.wisebase.kb.mq;

import com.rabbitmq.client.Channel;
import com.wisebase.kb.mapper.KbDocumentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 死信消费者：自动重试耗尽的文档在此统一落 FAILED（含失败原因），交由用户手动重试。
 *
 * <p>若 markFailed 本身失败（DB 不可用），nack(requeue=true) 重新入队，
 * 恢复后自动补偿落库——状态只是短暂停留于运行态，无数据一致性风险。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeadLetterConsumer {

    private final KbDocumentMapper documentMapper;

    @RabbitListener(queues = RabbitConfig.QUEUE_DLQ, containerFactory = "docListenerFactory")
    public void onDead(DeadLetterMessage msg, Message raw, Channel channel) throws IOException {
        long tag = raw.getMessageProperties().getDeliveryTag();
        try {
            String reason = "重试 " + msg.retryCount() + " 次后失败[" + msg.stage() + "]：" + msg.reason();
            String truncated = reason.length() <= 500 ? reason : reason.substring(0, 500);
            documentMapper.markFailed(msg.docId(), truncated);
            log.error("[死信] 已落 FAILED docId={}, stage={}, 原因={}", msg.docId(), msg.stage(), msg.reason());
            channel.basicAck(tag, false);
        } catch (Exception e) {
            log.error("[死信] markFailed 失败，重新入队待恢复后补偿 docId={}", msg.docId(), e);
            channel.basicNack(tag, false, true);
        }
    }
}
