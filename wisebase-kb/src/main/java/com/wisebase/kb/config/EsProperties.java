package com.wisebase.kb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Elasticsearch 配置（连接复用 Boot 自动装配的 spring.elasticsearch.*，本类只管索引命名）
 *
 * <pre>
 * wisebase:
 *   es:
 *     index-name: kb_chunk_bm25
 * </pre>
 */
@Data
@ConfigurationProperties(prefix = "wisebase.es")
public class EsProperties {

    /** BM25 全文检索索引名 */
    private String indexName = "kb_chunk_bm25";
}
