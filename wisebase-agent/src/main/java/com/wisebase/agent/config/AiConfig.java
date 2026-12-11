package com.wisebase.agent.config;

import com.wisebase.common.modelconfig.DynamicChatModel;
import com.wisebase.common.modelconfig.ModelConfigProvider;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring AI ChatClient 装配。
 *
 * <p>与 chat 服务一致走 OpenAI 兼容协议（SiliconFlow + DeepSeek-V3）。
 * 区别在于 agent 每次请求通过 {@code .tools(...)} 注册工具对象，
 * 由 Spring AI 内置的 tool-calling 循环完成 ReAct 式编排：
 * 模型输出 tool_calls → 框架执行对应 @Tool 方法 → 结果回填 → 模型继续生成，直至产出最终回答。
 *
 * <p>W9：ChatModel 改为 {@link DynamicChatModel}，管理后台 model_config 调整模型/Key/baseURL
 * 对 agent 立即生效，无需重启；定义本 Bean 后 Spring AI 的自动装配会自动退让。
 */
@Configuration
public class AiConfig {

    @Bean
    public DynamicChatModel chatModel(ModelConfigProvider modelConfigProvider,
                                      @Value("${spring.ai.openai.base-url:https://api.siliconflow.cn}") String baseUrl,
                                      @Value("${spring.ai.openai.api-key:}") String apiKey,
                                      @Value("${spring.ai.openai.chat.options.model:deepseek-ai/DeepSeek-V3}") String model,
                                      @Value("${spring.ai.openai.chat.options.max-tokens:}") String maxTokens) {
        Integer parsedMaxTokens = maxTokens == null || maxTokens.isBlank() ? null : Integer.valueOf(maxTokens.trim());
        return new DynamicChatModel(modelConfigProvider, baseUrl, apiKey, model, parsedMaxTokens);
    }

    @Bean
    public ChatClient chatClient(DynamicChatModel chatModel) {
        return ChatClient.builder(chatModel).build();
    }
}
