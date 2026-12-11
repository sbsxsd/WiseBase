package com.wisebase.kb.mq;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 管道消息发送器：段间投递 / 失败重试投递 / 死信投递的统一出口。
 *
 * <p>每次投递都带上 docId（消息头 + CorrelationData id），
 * 供 Publisher Confirm 的「未确认 / 不可路由」回调定位文档并做补偿（见 RabbitConfig）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocMessageSender {

    private final RabbitTemplate rabbitTemplate;
    private final MqProperties mqProperties;

    /** 段首投递（上传成功 / 手动重试） */
    public void sendParse(Long docId) {
        send(RabbitConfig.EXCHANGE, RabbitConfig.RK_PARSE, DocMessage.first(docId), docId);
        log.info("[管道] 已投递解析任务 docId={}", docId);
    }

    /** 解析成功 → 切片 */
    public void sendSlice(Long docId) {
        send(RabbitConfig.EXCHANGE, RabbitConfig.RK_SLICE, DocMessage.first(docId), docId);
    }

    /** 切片成功 → 索引 */
    public void sendIndex(Long docId) {
        send(RabbitConfig.EXCHANGE, RabbitConfig.RK_INDEX, DocMessage.first(docId), docId);
    }

    /**
     * 失败重试：投递到对应阶段的延迟重试队列，按已重试次数指数退避（P2）。
     * 消息级 expiration 覆盖队列 TTL（两者取小者），实际延迟 = min(base×m^(n-1), cap)。
     *
     * @param stageRoutingKey 失败发生的业务阶段 routing key（doc.parse / doc.slice / doc.index）
     */
    public void sendRetry(String stageRoutingKey, DocMessage failed, String error) {
        DocMessage retryMsg = failed.nextRetry(error);
        long delayMs = retryDelayMs(retryMsg.retryCount());
        send(RabbitConfig.EXCHANGE, retryRoutingKey(stageRoutingKey), retryMsg, failed.docId(),
                message -> {
                    message.getMessageProperties().setExpiration(String.valueOf(delayMs));
                    return message;
                });
        log.warn("[管道] 第 {} 次自动重试已排队 docId={}, stage={}, {}ms 后重跑, 原因={}",
                retryMsg.retryCount(), failed.docId(), stageRoutingKey, delayMs, error);
    }

    /** 重试耗尽：投递死信，由死信消费者统一落 FAILED */
    public void sendDead(DocMessage failed, String stageRoutingKey, String reason) {
        send(RabbitConfig.DLX_EXCHANGE, RabbitConfig.RK_DEAD,
                new DeadLetterMessage(failed.docId(), stageName(stageRoutingKey), failed.retryCount(), reason),
                failed.docId());
        log.error("[管道] 自动重试耗尽，转死信 docId={}, stage={}, 已重试 {} 次, 原因={}",
                failed.docId(), stageRoutingKey, failed.retryCount(), reason);
    }

    /**
     * S3#37：死信 stage 存业务阶段名（解析/切片/索引）而非 routing key（doc.parse），
     * 落库后的失败原因（"重试 N 次后失败[解析]"）对用户可读。
     */
    private static String stageName(String stageRoutingKey) {
        return switch (stageRoutingKey) {
            case RabbitConfig.RK_PARSE -> "解析";
            case RabbitConfig.RK_SLICE -> "切片";
            case RabbitConfig.RK_INDEX -> "索引";
            default -> stageRoutingKey;
        };
    }

    public int maxRetry() {
        return mqProperties.getMaxRetry();
    }

    /**
     * 第 n 次重试的延迟（毫秒）：base × multiplier^(n-1)，封顶 retryMaxIntervalMs。
     * long 连乘避免 Math.pow 的浮点精度与溢出问题。package-private 以便单元测试。
     */
    long retryDelayMs(int attempt) {
        long delay = mqProperties.getRetryIntervalMs();
        for (int i = 1; i < attempt && delay < mqProperties.getRetryMaxIntervalMs(); i++) {
            delay = Math.min(delay * (long) mqProperties.getRetryBackoffMultiplier(),
                    mqProperties.getRetryMaxIntervalMs());
        }
        return Math.min(delay, mqProperties.getRetryMaxIntervalMs());
    }

    /** 统一投递出口：写入 docId 消息头与 CorrelationData，供投递补偿回调使用 */
    private void send(String exchange, String routingKey, Object payload, Long docId) {
        send(exchange, routingKey, payload, docId, null);
    }

    /** 带额外消息后处理的投递出口（重试路径用它写消息级 expiration） */
    private void send(String exchange, String routingKey, Object payload, Long docId,
                      org.springframework.amqp.core.MessagePostProcessor postProcessor) {
        String id = String.valueOf(docId);
        rabbitTemplate.convertAndSend(exchange, routingKey, payload,
                message -> {
                    message.getMessageProperties().setHeader(RabbitConfig.HEADER_DOC_ID, id);
                    return postProcessor == null ? message : postProcessor.postProcessMessage(message);
                },
                new CorrelationData(id));
    }

    private static String retryRoutingKey(String stageRoutingKey) {
        return stageRoutingKey + ".retry";
    }
}
