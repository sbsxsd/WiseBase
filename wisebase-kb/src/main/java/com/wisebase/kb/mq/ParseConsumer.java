package com.wisebase.kb.mq;

import com.rabbitmq.client.Channel;
import com.wisebase.kb.service.DocumentProcessService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * 阶段一消费者：解析（Tika 抽取纯文本 → MinIO 派生对象）
 */
@Component
public class ParseConsumer extends AbstractStageConsumer {

    private final DocumentProcessService processService;

    public ParseConsumer(DocumentProcessService processService, DocMessageSender sender,
                         MeterRegistry meterRegistry) {
        super(sender, meterRegistry);
        this.processService = processService;
    }

    @Override
    @RabbitListener(queues = RabbitConfig.QUEUE_PARSE, containerFactory = "docListenerFactory")
    public void handleMessage(DocMessage msg, Message raw, Channel channel) throws Exception {
        super.handleMessage(msg, raw, channel);
    }

    @Override
    protected boolean process(Long docId) throws Exception {
        return processService.parseStage(docId);
    }

    @Override
    protected void forward(Long docId) {
        sender.sendSlice(docId);
    }

    @Override
    protected String stage() {
        return "解析";
    }

    @Override
    protected String routingKey() {
        return RabbitConfig.RK_PARSE;
    }
}
