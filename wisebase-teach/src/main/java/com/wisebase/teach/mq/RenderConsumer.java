package com.wisebase.teach.mq;

import com.wisebase.teach.config.RabbitConfig;
import com.wisebase.teach.service.LessonRenderService;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** 整篇渲染消费者 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RenderConsumer {

    private final LessonRenderService lessonRenderService;

    @RabbitListener(queues = RabbitConfig.RENDER_QUEUE)
    public void onMessage(String payload) {
        try {
            TeachMessage message = JsonUtils.parse(payload, TeachMessage.class);
            if (message == null || message.getLessonId() == null) {
                log.warn("[teach-render] 非法消息：{}", payload);
                return;
            }
            lessonRenderService.render(message);
        } catch (Exception e) {
            log.error("[teach-render] 消费失败 payload={}", payload, e);
            throw new AmqpRejectAndDontRequeueException("render consume failed", e);
        }
    }
}
