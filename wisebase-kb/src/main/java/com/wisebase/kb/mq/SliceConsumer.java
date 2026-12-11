package com.wisebase.kb.mq;

import com.rabbitmq.client.Channel;
import com.wisebase.kb.service.DocumentProcessService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * 阶段二消费者：切片（清旧向量/旧切片 → 切片批量落库）
 */
@Component
public class SliceConsumer extends AbstractStageConsumer {

    private final DocumentProcessService processService;

    public SliceConsumer(DocumentProcessService processService, DocMessageSender sender,
                         MeterRegistry meterRegistry) {
        super(sender, meterRegistry);
        this.processService = processService;
    }

    @Override
    @RabbitListener(queues = RabbitConfig.QUEUE_SLICE, containerFactory = "docListenerFactory")
    public void handleMessage(DocMessage msg, Message raw, Channel channel) throws Exception {
        super.handleMessage(msg, raw, channel);
    }

    @Override
    protected boolean process(Long docId) throws Exception {
        return processService.sliceStage(docId);
    }

    @Override
    protected void forward(Long docId) {
        sender.sendIndex(docId);
    }

    @Override
    protected String stage() {
        return "切片";
    }

    @Override
    protected String routingKey() {
        return RabbitConfig.RK_SLICE;
    }
}
