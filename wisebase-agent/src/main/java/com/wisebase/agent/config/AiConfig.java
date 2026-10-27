package com.wisebase.agent.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring AI ChatClient 装配。
 *
 * <p>与 chat 服务一致走 OpenAI 兼容协议（SiliconFlow + DeepSeek-V3）。
 * 区别在于 agent 每次请求通过 {@code .tools(...)} 注册工具对象，
 * 由 Spring AI 内置的 tool-calling 循环完成 ReAct 式编排：
 * 模型输出 tool_calls → 框架执行对应 @Tool 方法 → 结果回填 → 模型继续生成，直至产出最终回答。
 */
@Configuration
public class AiConfig {

    @Bean
    public ChatClient chatClient(ChatModel chatModel) {
        return ChatClient.builder(chatModel).build();
    }
}
