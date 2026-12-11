package com.wisebase.chat.config;

import com.wisebase.common.modelconfig.DynamicChatModel;
import com.wisebase.common.modelconfig.ModelConfigProvider;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring AI 装配：ChatModel 以管理后台 model_config 为准，未配置时回退 yml/env。
 *
 * <p>系统指令（防幻觉 + 引用标号要求）在每次请求的 Prompt 中拼接而非写在默认 system 里，
 * 因为资料内容逐次变化，且便于 W6 扩展 Query 改写时灵活调整结构。
 */
@Configuration
public class AiConfig {

    @Bean
    public ChatModel chatModel(ModelConfigProvider modelConfigProvider,
                               @Value("${spring.ai.openai.base-url:https://api.siliconflow.cn}") String baseUrl,
                               @Value("${spring.ai.openai.api-key:}") String apiKey,
                               @Value("${spring.ai.openai.chat.options.model:deepseek-ai/DeepSeek-V3}") String model,
                               @Value("${spring.ai.openai.chat.options.max-tokens:}") String maxTokens) {
        Integer parsedMaxTokens = maxTokens == null || maxTokens.isBlank() ? null : Integer.valueOf(maxTokens.trim());
        return new DynamicChatModel(modelConfigProvider, baseUrl, apiKey, model, parsedMaxTokens);
    }

    @Bean
    public ChatClient chatClient(ChatModel chatModel) {
        return ChatClient.builder(chatModel).build();
    }
}
