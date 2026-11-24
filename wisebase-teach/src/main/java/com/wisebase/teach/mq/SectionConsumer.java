package com.wisebase.teach.mq;

import com.wisebase.teach.config.RabbitConfig;
import com.wisebase.teach.service.SectionGenerationService;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** 单章生成消费者 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SectionConsumer {

    private final SectionGenerationService sectionGenerationService;

    @RabbitListener(queues = RabbitConfig.SECTION_QUEUE)
    public void onMessage(String payload) {
        TeachMessage message = null;
        try {
            message = JsonUtils.parse(payload, TeachMessage.class);
            if (message == null || message.getSectionId() == null) {
                log.warn("[teach-section] 非法消息：{}", payload);
                return;
            }
            sectionGenerationService.generate(message);
        } catch (Exception e) {
            log.error("[teach-section] 消费失败 payload={}", payload, e);
            throw new AmqpRejectAndDontRequeueException("section consume failed", e);
        }
    }
}
