package com.wisebase.kb.mq;

import com.wisebase.kb.mapper.KbDocumentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.amqp.RabbitTemplateCustomizer;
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
 * 消费失败 → doc.{stage}.retry → 对应重试队列（消息级 TTL 指数退避 30s→60s→120s，上限 5min）
 *          → 到期经 DLX(kb.doc.exchange) 按各队列固定 DLK 回到业务队列重试
 * 确定性失败 → 跳过重试直接 doc.dead（P2）
 * 重试耗尽 → doc.dead → kb.doc.dlx → kb.doc.dlq → 死信消费者统一 markFailed 落库
 * </pre>
 *
 * <p>为什么每阶段一条重试队列：RabbitMQ 死信回路由只能用「队列级固定 DLK」或「消息原 routing key」。
 * 重试消息的原 routing key 是 doc.{stage}.retry，无法路由回业务队列，
 * 因此每阶段独立重试队列并显式声明 DLK，语义清晰且无需额外转发。
 * 队列 TTL 设为重试延迟上限（5min），实际延迟用消息级 expiration 覆盖
 * （两者取小者生效）；文档管道消息量小，消息级 TTL 的队头阻塞影响可忽略。
 *
 * <p>投递可靠性（W7）：开启 correlated publisher confirm + mandatory，
 * Broker 未确认或消息不可路由时由 {@link #publisherConfirmCustomizer} 补偿落 FAILED。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class RabbitConfig {

    public static final String EXCHANGE = "kb.doc.exchange";
    public static final String DLX_EXCHANGE = "kb.doc.dlx";

    /** 消息头：投递时写入 docId，供 confirm/return 补偿回调定位文档 */
    public static final String HEADER_DOC_ID = "wb-doc-id";

    /** fail_reason 列长度 512，补偿原因截断上限（留出前缀与编码余量） */
    private static final int MAX_FAIL_REASON = 400;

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

    // ============ 延迟重试队列：TTL 上限 5min，实际延迟由消息级 expiration 按次数指数退避 ============

    @Bean
    public Queue retryParseQueue() {
        return QueueBuilder.durable(QUEUE_RETRY_PARSE)
                .ttl((int) mqProperties.getRetryMaxIntervalMs())
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey(RK_PARSE)
                .build();
    }

    @Bean
    public Queue retrySliceQueue() {
        return QueueBuilder.durable(QUEUE_RETRY_SLICE)
                .ttl((int) mqProperties.getRetryMaxIntervalMs())
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey(RK_SLICE)
                .build();
    }

    @Bean
    public Queue retryIndexQueue() {
        return QueueBuilder.durable(QUEUE_RETRY_INDEX)
                .ttl((int) mqProperties.getRetryMaxIntervalMs())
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
     * 监听容器：手动 ACK（消费结果完全由代码控制）+ prefetch 默认 1（处理完再取，削峰语义）。
     * 并发数与 prefetch 均可在 wisebase.mq 下配置，压测吞吐时按下游瓶颈调整
     * （默认并发 1：向量化是外部 API 瓶颈，多并发易触发限流）。
     */
    @Bean
    public SimpleRabbitListenerContainerFactory docListenerFactory(ConnectionFactory connectionFactory,
                                                                   MessageConverter jacksonMessageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(jacksonMessageConverter);
        factory.setAcknowledgeMode(org.springframework.amqp.core.AcknowledgeMode.MANUAL);
        factory.setPrefetchCount(mqProperties.getPrefetchCount());
        factory.setConcurrentConsumers(mqProperties.getConcurrentConsumers());
        factory.setMaxConcurrentConsumers(mqProperties.getConcurrentConsumers());
        return factory;
    }

    /**
     * Publisher Confirm 补偿（W7）：mandatory + correlated confirm 后，
     * 「Broker 未确认」或「消息不可路由」都意味着消息没能进入队列，不会有消费者被触发，
     * 文档将静默停在非终态（前端无限轮询），因此这里直接落 FAILED 供手动重试。
     */
    @Bean
    public RabbitTemplateCustomizer publisherConfirmCustomizer(KbDocumentMapper documentMapper) {
        return template -> {
            template.setMandatory(true);
            // 不可路由：消息未匹配任何队列被退回（队列/绑定缺失等配置问题）
            template.setReturnsCallback(returned -> {
                Long docId = docIdOf(returned.getMessage());
                log.error("[管道] 消息不可路由被退回，exchange={}, rk={}, docId={}, reply={}",
                        returned.getExchange(), returned.getRoutingKey(), docId, returned.getReplyText());
                compensate(documentMapper, docId, "消息不可路由：" + returned.getReplyText());
            });
            // Broker 未确认：exchanges/queues 持久化写入失败等
            template.setConfirmCallback((correlationData, ack, cause) -> {
                if (ack) {
                    return;
                }
                Long docId = docIdOf(correlationData);
                log.error("[管道] Broker 未确认投递，docId={}, cause={}", docId, cause);
                compensate(documentMapper, docId, "Broker 未确认投递：" + cause);
            });
        };
    }

    /** 投递补偿：仅当文档处于非终态时落 FAILED（已完成/已失败的文档不被覆盖） */
    private void compensate(KbDocumentMapper documentMapper, Long docId, String reason) {
        if (docId == null) {
            log.error("[管道] 投递失败但无法从消息中解析 docId，无法补偿");
            return;
        }
        String text = reason.length() <= MAX_FAIL_REASON ? reason : reason.substring(0, MAX_FAIL_REASON);
        int updated = documentMapper.markFailedIfUnfinished(docId, "任务投递失败（" + text + "）");
        if (updated > 0) {
            log.error("[管道] 投递失败补偿完毕：docId={} 已落 FAILED，可通过重试接口重新处理", docId);
        }
    }

    private Long docIdOf(Message message) {
        return parseDocId(message.getMessageProperties().getHeader(HEADER_DOC_ID));
    }

    private Long docIdOf(CorrelationData correlationData) {
        return correlationData == null ? null : parseDocId(correlationData.getId());
    }

    private Long parseDocId(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(raw));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
