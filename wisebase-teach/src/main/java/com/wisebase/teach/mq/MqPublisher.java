package com.wisebase.teach.mq;

import com.wisebase.teach.config.RabbitConfig;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/** 教学任务消息发送器 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MqPublisher {

    private final RabbitTemplate rabbitTemplate;

    public void publishPlan(TeachMessage message) {
        send(RabbitConfig.PLAN_ROUTING, message);
    }

    public void publishSection(TeachMessage message) {
        send(RabbitConfig.SECTION_ROUTING, message);
    }

    public void publishRender(TeachMessage message) {
        send(RabbitConfig.RENDER_ROUTING, message);
    }

    private void send(String routingKey, TeachMessage message) {
        String json = JsonUtils.toJson(message);
        log.info("[teach-mq] send routingKey={}, jobId={}, lessonId={}, sectionId={}",
                routingKey, message.getJobId(), message.getLessonId(), message.getSectionId());
        rabbitTemplate.convertAndSend(RabbitConfig.EXCHANGE, routingKey, json);
    }
}
