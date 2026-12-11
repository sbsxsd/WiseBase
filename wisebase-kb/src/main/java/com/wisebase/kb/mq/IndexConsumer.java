package com.wisebase.kb.mq;

import com.rabbitmq.client.Channel;
import com.wisebase.kb.service.DocumentProcessService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * 阶段三消费者（末段）：向量化 + 双写 Milvus/ES → COMPLETED
 */
@Component
public class IndexConsumer extends AbstractStageConsumer {

    private final DocumentProcessService processService;

    public IndexConsumer(DocumentProcessService processService, DocMessageSender sender,
                         MeterRegistry meterRegistry) {
        super(sender, meterRegistry);
        this.processService = processService;
    }

    @Override
    @RabbitListener(queues = RabbitConfig.QUEUE_INDEX, containerFactory = "docListenerFactory")
    public void handleMessage(DocMessage msg, Message raw, Channel channel) throws Exception {
        super.handleMessage(msg, raw, channel);
    }

    @Override
    protected boolean process(Long docId) throws Exception {
        return processService.indexStage(docId);
    }

    @Override
    protected String stage() {
        return "索引";
    }

    @Override
    protected String routingKey() {
        return RabbitConfig.RK_INDEX;
    }
}
