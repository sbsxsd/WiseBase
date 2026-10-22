package com.wisebase.kb.mq;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 文档处理 MQ 管道参数（W5）
 */
@Data
@Component
@ConfigurationProperties(prefix = "wisebase.mq")
public class MqProperties {

    /** 重试间隔 = 重试队列 TTL（毫秒），到期后经 DLX 回到业务队列重新消费 */
    private long retryIntervalMs = 30_000L;

    /** 首次失败后的最大自动重试次数，耗尽后进死信队列统一落 FAILED */
    private int maxRetry = 3;
}
