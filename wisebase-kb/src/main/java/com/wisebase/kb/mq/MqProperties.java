package com.wisebase.kb.mq;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 文档处理 MQ 管道参数（W5，P2 增强：指数退避重试）
 */
@Data
@Component
@ConfigurationProperties(prefix = "wisebase.mq")
public class MqProperties {

    /**
     * 指数退避基准间隔（毫秒）：第 n 次重试延迟 = retryIntervalMs × multiplier^(n-1)，
     * 上限 retryMaxIntervalMs。到期后经 DLX 回到业务队列重新消费。
     */
    private long retryIntervalMs = 30_000L;

    /** 退避倍率：2 = 30s → 60s → 120s 的经典指数曲线 */
    private double retryBackoffMultiplier = 2.0;

    /** 单次重试延迟上限（毫秒），同时是重试队列的固定 TTL（两者取小者生效） */
    private long retryMaxIntervalMs = 300_000L;

    /** 首次失败后的最大自动重试次数，耗尽后进死信队列统一落 FAILED */
    private int maxRetry = 3;

    /**
     * 消费者并发数：向量化与索引是外部 API / 中间件瓶颈，默认 1（串行削峰）。
     * 压测吞吐时可按下游限流与 CPU 情况调大（如 2~4），注意 Embedding API 的并发限制。
     */
    private int concurrentConsumers = 1;

    /** 每个消费者的预取条数（手动 ACK 下的在途上限）：1 = 处理完再取，保持削峰语义 */
    private int prefetchCount = 1;
}
