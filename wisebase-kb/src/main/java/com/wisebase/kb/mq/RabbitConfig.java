package com.wisebase.kb.mq;

import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 文档处理管道拓扑（W5 三段式 + 延迟重试 + 死信）：
 *
 * <pre>
 * 上传/重试 ──doc.parse──▶ kb.doc.parse   ──消费──▶ 发 doc.slice
 *            ──doc.slice──▶ kb.doc.slice  ──消费──▶ 发 doc.index
 *            ──doc.index──▶ kb.doc.index  ──消费──▶ COMPLETED
 *
 * 消费失败 → doc.{stage}.retry → 对应重试队列（TTL 30s）
 *          → 到期经 DLX(kb.doc.exchange) 按各队列固定 DLK 回到业务队列重试
 * 重试耗尽 → doc.dead → kb.doc.dlx → kb.doc.dlq → 死信消费者统一 markFailed 落库
 * </pre>
 *
 * <p>为什么每阶段一条重试队列：RabbitMQ 死信回路由只能用「队列级固定 DLK」或「消息原 routing key」。
 * 重试消息的原 routing key 是 doc.{stage}.retry，无法路由回业务队列，
 * 因此每阶段独立重试队列并显式声明 DLK，语义清晰且无需额外转发。
 */
@Configuration
@RequiredArgsConstructor
public class RabbitConfig {

    public static final String EXCHANGE = "kb.doc.exchange";
    public static final String DLX_EXCHANGE = "kb.doc.dlx";

    public static final String QUEUE_PARSE = "kb.doc.parse";
    public static final String QUEUE_SLICE = "kb.doc.slice";
    public static final String QUEUE_INDEX = "kb.doc.index";
    public static final String QUEUE_RETRY_PARSE = "kb.doc.parse.retry";
    public static final String QUEUE_RETRY_SLICE = "kb.doc.slice.retry";
    public static final String QUEUE_RETRY_INDEX = "kb.doc.index.retry";
    public static final String QUEUE_DLQ = "kb.doc.dlq";

    public static final String RK_PARSE = "doc.parse";
    public static final String RK_SLICE = "doc.slice";
    public static final String RK_INDEX = "doc.index";
    public static final String RK_RETRY_PARSE = "doc.parse.retry";
    public static final String RK_RETRY_SLICE = "doc.slice.retry";
    public static final String RK_RETRY_INDEX = "doc.index.retry";
    public static final String RK_DEAD = "doc.dead";

    private final MqProperties mqProperties;

    @Bean
    public DirectExchange docExchange() {
        return ExchangeBuilder.directExchange(EXCHANGE).durable(true).build();
    }

    @Bean
    public DirectExchange docDlx() {
        return ExchangeBuilder.directExchange(DLX_EXCHANGE).durable(true).build();
    }

    // ============ 业务队列：消费失败 nack 兜底走 DLX 进死信（主路径由消费者主动投递死信） ============

    @Bean
    public Queue parseQueue() {
        return QueueBuilder.durable(QUEUE_PARSE)
                .deadLetterExchange(DLX_EXCHANGE).deadLetterRoutingKey(RK_DEAD)
                .build();
    }

    @Bean
    public Queue sliceQueue() {
        return QueueBuilder.durable(QUEUE_SLICE)
                .deadLetterExchange(DLX_EXCHANGE).deadLetterRoutingKey(RK_DEAD)
                .build();
    }

    @Bean
    public Queue indexQueue() {
        return QueueBuilder.durable(QUEUE_INDEX)
                .deadLetterExchange(DLX_EXCHANGE).deadLetterRoutingKey(RK_DEAD)
                .build();
    }

    // ============ 延迟重试队列：TTL 到期经业务交换机按固定 DLK 回到各自业务队列 ============

    @Bean
    public Queue retryParseQueue() {
        return QueueBuilder.durable(QUEUE_RETRY_PARSE)
                .ttl((int) mqProperties.getRetryIntervalMs())
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey(RK_PARSE)
                .build();
    }

    @Bean
    public Queue retrySliceQueue() {
        return QueueBuilder.durable(QUEUE_RETRY_SLICE)
                .ttl((int) mqProperties.getRetryIntervalMs())
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey(RK_SLICE)
                .build();
    }

    @Bean
    public Queue retryIndexQueue() {
        return QueueBuilder.durable(QUEUE_RETRY_INDEX)
                .ttl((int) mqProperties.getRetryIntervalMs())
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey(RK_INDEX)
                .build();
    }

    // ============ 死信队列：重试耗尽后统一落 FAILED ============

    @Bean
    public Queue dlqQueue() {
        return QueueBuilder.durable(QUEUE_DLQ).build();
    }

    // ============ 绑定 ============

    @Bean
    public Binding parseBinding() {
        return BindingBuilder.bind(parseQueue()).to(docExchange()).with(RK_PARSE);
    }

    @Bean
    public Binding sliceBinding() {
        return BindingBuilder.bind(sliceQueue()).to(docExchange()).with(RK_SLICE);
    }

    @Bean
    public Binding indexBinding() {
        return BindingBuilder.bind(indexQueue()).to(docExchange()).with(RK_INDEX);
    }

    @Bean
    public Binding retryParseBinding() {
        return BindingBuilder.bind(retryParseQueue()).to(docExchange()).with(RK_RETRY_PARSE);
    }

    @Bean
    public Binding retrySliceBinding() {
        return BindingBuilder.bind(retrySliceQueue()).to(docExchange()).with(RK_RETRY_SLICE);
    }

    @Bean
    public Binding retryIndexBinding() {
        return BindingBuilder.bind(retryIndexQueue()).to(docExchange()).with(RK_RETRY_INDEX);
    }

    @Bean
    public Binding deadBinding() {
        return BindingBuilder.bind(dlqQueue()).to(docDlx()).with(RK_DEAD);
    }

    // ============ 消息转换与监听容器 ============

    /** 消息体 JSON 序列化（自动装配的 RabbitTemplate 会复用该转换器） */
    @Bean
    public MessageConverter jacksonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    /**
     * 监听容器：手动 ACK（消费结果完全由代码控制）+ prefetch=1（处理完再取，削峰语义）。
     * 并发默认 1，向量阶段是外部 API 瓶颈，多并发收益有限且易触发限流。
     */
    @Bean
    public SimpleRabbitListenerContainerFactory docListenerFactory(ConnectionFactory connectionFactory,
                                                                   MessageConverter jacksonMessageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(jacksonMessageConverter);
        factory.setAcknowledgeMode(org.springframework.amqp.core.AcknowledgeMode.MANUAL);
        factory.setPrefetchCount(1);
        return factory;
    }
}
