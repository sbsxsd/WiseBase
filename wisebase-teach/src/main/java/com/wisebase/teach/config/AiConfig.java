package com.wisebase.teach.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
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
 * ConditionalOnMissingBean，会被本定义替换，Spring AI OpenAI 装配同取此 Builder），
 * 显式设置连接/读超时；仅设置 requestFactory，baseUrl 与鉴权头仍由 Spring AI 追加。
 */
@Configuration
public class AiConfig {

    @Bean
    public ChatClient chatClient(ChatModel chatModel) {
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
