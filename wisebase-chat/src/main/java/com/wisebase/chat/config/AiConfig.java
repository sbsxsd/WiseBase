package com.wisebase.chat.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring AI ChatClient 装配。
 *
 * <p>系统指令（防幻觉 + 引用标号要求）在每次请求的 Prompt 中拼接而非写在默认 system 里，
 * 因为资料内容逐次变化，且便于 W6 扩展 Query 改写时灵活调整结构。
 */
@Configuration
public class AiConfig {

    @Bean
    public ChatClient chatClient(ChatModel chatModel) {
        return ChatClient.builder(chatModel).build();
    }
}
