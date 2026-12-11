package com.wisebase.kb.mq;

import com.rabbitmq.client.Channel;
import com.wisebase.kb.exception.NonRetryableException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * 三段式消费者的公共骨架：手动 ACK + 失败自动重试/死信投递 + 投递失败兜底 nack。
 *
 * <p>消费结果控制：
 * <ul>
 *   <li>业务成功（含幂等拒绝）→ ACK</li>
 *   <li>确定性失败（{@link NonRetryableException}，如文档损坏/加密）→ 跳过自动重试直接投死信（P2）</li>
 *   <li>一般业务异常 → 未超限投指数退避重试 / 超限投死信，然后 ACK 原消息</li>
 *   <li>重试/死信投递本身失败（Broker 不可用等）→ nack(requeue=false)，
 *       由业务队列预配置的 DLX 兜底进入死信队列，避免无界重投</li>
 * </ul>
 */
@Slf4j
public abstract class AbstractStageConsumer {

    protected final DocMessageSender sender;

    private final MeterRegistry meterRegistry;

    protected AbstractStageConsumer(DocMessageSender sender, MeterRegistry meterRegistry) {
        this.sender = sender;
        this.meterRegistry = meterRegistry;
    }

    protected void handleMessage(DocMessage msg, Message raw, Channel channel) throws Exception {
        long tag = raw.getMessageProperties().getDeliveryTag();
        long startedAt = System.nanoTime();
        String outcome = "success";
        try {
            boolean accepted = process(msg.docId());
            if (accepted) {
                forward(msg.docId());
            } else {
                log.info("[{}] 幂等拒绝：状态不符或文档已删，任务丢弃 docId={}", stage(), msg.docId());
            }
            channel.basicAck(tag, false);
        } catch (Exception e) {
            outcome = "failure";
            String error = summarize(e);
            // P2 确定性错误短路：同类输入重跑必然同因失败，跳过全部自动重试直接转死信
            boolean nonRetryable = e instanceof NonRetryableException;
            log.error("[{}] 处理失败 docId={}, 第 {} 次尝试, {}原因={}",
                    stage(), msg.docId(), msg.retryCount() + 1,
                    nonRetryable ? "确定性失败(跳过重试), " : "", error, e);
            try {
                if (!nonRetryable && msg.retryCount() < sender.maxRetry()) {
                    sender.sendRetry(routingKey(), msg, error);
                } else if (nonRetryable) {
                    sender.sendDead(msg, routingKey(), "确定性失败：" + error);
                } else {
                    sender.sendDead(msg, routingKey(), error);
                }
                channel.basicAck(tag, false);
            } catch (Exception sendErr) {
                log.error("[{}] 重试/死信消息投递失败，nack 交由队列 DLX 兜底 docId={}",
                        stage(), msg.docId(), sendErr);
                channel.basicNack(tag, false, false);
            }
        } finally {
            // 阶段耗时指标：文档处理是异步链路（无 HTTP 请求），这是观察「卡在哪个阶段」的唯一入口
            recordConsumeMetrics(outcome, startedAt);
        }
    }

    /** 记录本阶段消费耗时与结果（指标属旁路，异常不得影响 ACK/NACK 语义） */
    private void recordConsumeMetrics(String outcome, long startedAt) {
        try {
            Timer.builder("wisebase.kb.mq.consume.duration")
                    .description("文档处理各阶段消费耗时")
                    .tag("stage", stage())
                    .tag("outcome", outcome)
                    .register(meterRegistry)
                    .record(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS);
        } catch (Exception e) {
            log.debug("[{}] 指标记录失败: {}", stage(), e.getMessage());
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
