package com.wisebase.kb.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Rerank 配置注册（与 embedding/milvus/es/minio 同一约定）
 */
@Configuration
@EnableConfigurationProperties(RerankProperties.class)
public class RerankConfig {
}
