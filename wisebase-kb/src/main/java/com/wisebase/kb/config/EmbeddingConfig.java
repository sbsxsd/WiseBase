package com.wisebase.kb.config;

import com.wisebase.common.modelconfig.ModelConfigProvider;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 向量化相关配置装配。
 *
 * <p>EmbeddingModel 由 {@link DynamicEmbeddingModel} 构建：base-url / api-key 优先取
 * 管理后台 model_config（同主机的启用配置），未配置时回退 yml / 环境变量。
 * 因此 kb 启动类排除了 Spring AI 基于 yml 的 Embedding 自动装配。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EmbeddingProperties.class)
public class EmbeddingConfig {

    @Bean
    public EmbeddingModel embeddingModel(ModelConfigProvider modelConfigProvider,
                                         @Value("${spring.ai.openai.base-url:https://api.siliconflow.cn}") String baseUrl,
                                         @Value("${spring.ai.openai.api-key:}") String apiKey,
                                         @Value("${spring.ai.openai.embedding.options.model:BAAI/bge-m3}") String model) {
        return new DynamicEmbeddingModel(modelConfigProvider, baseUrl, apiKey, model);
    }
}
