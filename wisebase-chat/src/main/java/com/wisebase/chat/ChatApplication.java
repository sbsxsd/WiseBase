package com.wisebase.chat;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiEmbeddingAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 对话服务启动类：会话 / RAG 链路 / SSE 流式 / 引用溯源
 *
 * <p>排除 Spring AI 基于 yml 的 Chat/Embedding 自动装配：
 * chat 的聊天模型由 {@code DynamicChatModel} 按管理后台 model_config 动态构建，
 * 且 chat 不使用向量化；若不排除，yml 未填 Key 时自动装配会导致启动失败。
 */
@SpringBootApplication(exclude = {OpenAiChatAutoConfiguration.class, OpenAiEmbeddingAutoConfiguration.class})
@MapperScan("com.wisebase.chat.mapper")
public class ChatApplication {

    public static void main(String[] args) {
        SpringApplication.run(ChatApplication.class, args);
    }
}
