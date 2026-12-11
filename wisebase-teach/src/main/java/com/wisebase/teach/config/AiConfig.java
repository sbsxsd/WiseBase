package com.wisebase.teach.config;

import com.wisebase.common.modelconfig.DynamicChatModel;
import com.wisebase.common.modelconfig.ModelConfigProvider;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * ChatClient 装配：教学大纲 / 章节生成 / 质检共用。
 *
 * <p>TEACH-12：Spring Boot 自动装配的 RestClient.Builder 默认无读超时——LLM 网关挂起时
 * MQ 消费线程会被无限期占用并堆满线程池。这里覆盖该 Bean（Boot 原定义为
 * ConditionalOnMissingBean，会被本定义替换），显式设置连接/读超时，
 * 并注入到 {@link DynamicChatModel}，保证后台切换模型后仍沿用同一超时策略。
 *
 * <p>W9：ChatModel 改为 {@link DynamicChatModel}，管理后台 model_config 调整模型/Key/baseURL
 * 对教研生成与课中问答立即生效，无需重启。
 */
@Configuration
public class AiConfig {

    @Bean
    public DynamicChatModel chatModel(ModelConfigProvider modelConfigProvider,
                                      RestClient.Builder restClientBuilder,
                                      @Value("${spring.ai.openai.base-url:https://api.siliconflow.cn}") String baseUrl,
                                      @Value("${spring.ai.openai.api-key:}") String apiKey,
                                      @Value("${spring.ai.openai.chat.options.model:deepseek-ai/DeepSeek-V3}") String model,
                                      @Value("${spring.ai.openai.chat.options.max-tokens:}") String maxTokens) {
        Integer parsedMaxTokens = maxTokens == null || maxTokens.isBlank() ? null : Integer.valueOf(maxTokens.trim());
        return new DynamicChatModel(modelConfigProvider, baseUrl, apiKey, model, parsedMaxTokens, restClientBuilder);
    }

    @Bean
    public ChatClient chatClient(DynamicChatModel chatModel) {
        return ChatClient.builder(chatModel).build();
    }

    @Bean
    public RestClient.Builder restClientBuilder(TeachProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getGeneration().getLlmConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(properties.getGeneration().getLlmReadTimeoutMs()));
        return RestClient.builder().requestFactory(factory);
    }
}
