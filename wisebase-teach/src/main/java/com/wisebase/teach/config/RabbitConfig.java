package com.wisebase.teach.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 教学生成任务 MQ 拓扑。
 *
 * <p>P0 使用字符串 JSON 消息，避免引入额外消息转换器；消费端自行反序列化。
 */
@Configuration
public class RabbitConfig {

    public static final String EXCHANGE = "teach.exchange";

    public static final String PLAN_QUEUE = "teach.plan.queue";
    public static final String SECTION_QUEUE = "teach.section.queue";
    public static final String RENDER_QUEUE = "teach.render.queue";
    public static final String DLQ = "teach.dlq.queue";

    public static final String PLAN_ROUTING = "plan";
    public static final String SECTION_ROUTING = "section";
    public static final String RENDER_ROUTING = "render";
    public static final String DEAD_ROUTING = "dead";

    @Bean
    public DirectExchange teachExchange() {
        return new DirectExchange(EXCHANGE, true, false);
    }

    @Bean
    public Queue teachPlanQueue() {
        return QueueBuilder.durable(PLAN_QUEUE)
                .deadLetterExchange(EXCHANGE)
                .deadLetterRoutingKey(DEAD_ROUTING)
                .build();
    }

    @Bean
    public Queue teachSectionQueue() {
        return QueueBuilder.durable(SECTION_QUEUE)
                .deadLetterExchange(EXCHANGE)
                .deadLetterRoutingKey(DEAD_ROUTING)
                .build();
    }

    @Bean
    public Queue teachRenderQueue() {
        return QueueBuilder.durable(RENDER_QUEUE)
                .deadLetterExchange(EXCHANGE)
                .deadLetterRoutingKey(DEAD_ROUTING)
                .build();
    }

    @Bean
    public Queue teachDlq() {
        return QueueBuilder.durable(DLQ).build();
    }

    @Bean
    public Binding planBinding(DirectExchange teachExchange, Queue teachPlanQueue) {
        return BindingBuilder.bind(teachPlanQueue).to(teachExchange).with(PLAN_ROUTING);
    }

    @Bean
    public Binding sectionBinding(DirectExchange teachExchange, Queue teachSectionQueue) {
        return BindingBuilder.bind(teachSectionQueue).to(teachExchange).with(SECTION_ROUTING);
    }

    @Bean
    public Binding renderBinding(DirectExchange teachExchange, Queue teachRenderQueue) {
        return BindingBuilder.bind(teachRenderQueue).to(teachExchange).with(RENDER_ROUTING);
    }

    @Bean
    public Binding dlqBinding(DirectExchange teachExchange, Queue teachDlq) {
        return BindingBuilder.bind(teachDlq).to(teachExchange).with(DEAD_ROUTING);
    }
}
