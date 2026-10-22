package com.wisebase.kb.mq;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 管道消息发送器：段间投递 / 失败重试投递 / 死信投递的统一出口。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocMessageSender {

    private final RabbitTemplate rabbitTemplate;
    private final MqProperties mqProperties;

    /** 段首投递（上传成功 / 手动重试） */
    public void sendParse(Long docId) {
        rabbitTemplate.convertAndSend(RabbitConfig.EXCHANGE, RabbitConfig.RK_PARSE, DocMessage.first(docId));
        log.info("[管道] 已投递解析任务 docId={}", docId);
    }

    /** 解析成功 → 切片 */
    public void sendSlice(Long docId) {
        rabbitTemplate.convertAndSend(RabbitConfig.EXCHANGE, RabbitConfig.RK_SLICE, DocMessage.first(docId));
    }

    /** 切片成功 → 索引 */
    public void sendIndex(Long docId) {
        rabbitTemplate.convertAndSend(RabbitConfig.EXCHANGE, RabbitConfig.RK_INDEX, DocMessage.first(docId));
    }

    /**
     * 失败重试：投递到对应阶段的延迟重试队列（TTL 到期后按该队列固定 DLK 回到业务队列）。
     *
     * @param stageRoutingKey 失败发生的业务阶段 routing key（doc.parse / doc.slice / doc.index）
     */
    public void sendRetry(String stageRoutingKey, DocMessage failed, String error) {
        DocMessage retryMsg = failed.nextRetry(error);
        rabbitTemplate.convertAndSend(RabbitConfig.EXCHANGE, retryRoutingKey(stageRoutingKey), retryMsg);
        log.warn("[管道] 第 {} 次自动重试已排队 docId={}, stage={}, {}ms 后重跑, 原因={}",
                retryMsg.retryCount(), failed.docId(), stageRoutingKey, mqProperties.getRetryIntervalMs(), error);
    }

    /** 重试耗尽：投递死信，由死信消费者统一落 FAILED */
    public void sendDead(DocMessage failed, String stageRoutingKey, String reason) {
        rabbitTemplate.convertAndSend(RabbitConfig.DLX_EXCHANGE, RabbitConfig.RK_DEAD,
                new DeadLetterMessage(failed.docId(), stageRoutingKey, failed.retryCount(), reason));
        log.error("[管道] 自动重试耗尽，转死信 docId={}, stage={}, 已重试 {} 次, 原因={}",
                failed.docId(), stageRoutingKey, failed.retryCount(), reason);
    }

    public int maxRetry() {
        return mqProperties.getMaxRetry();
    }

    private static String retryRoutingKey(String stageRoutingKey) {
        return stageRoutingKey + ".retry";
    }
}
