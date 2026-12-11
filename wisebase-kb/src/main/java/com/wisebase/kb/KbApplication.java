package com.wisebase.kb;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiEmbeddingAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 知识库服务启动类：文档 / 切片 / 向量化 / 混合检索 / 三端一致性对账
 *
 * <p>排除 Spring AI 基于 yml 的 Chat/Embedding 自动装配：
 * kb 的向量化模型由 {@link com.wisebase.kb.config.DynamicEmbeddingModel} 按管理后台
 * model_config 动态构建，且 kb 不使用对话模型；若不排除，yml 未填 Key 时自动装配会导致启动失败。
 */
@SpringBootApplication(exclude = {OpenAiChatAutoConfiguration.class, OpenAiEmbeddingAutoConfiguration.class})
@EnableScheduling
@MapperScan("com.wisebase.kb.mapper")
public class KbApplication {

    public static void main(String[] args) {
        SpringApplication.run(KbApplication.class, args);
    }
}
