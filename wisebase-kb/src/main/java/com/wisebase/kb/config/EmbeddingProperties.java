package com.wisebase.kb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 向量化配置
 *
 * <pre>
 * wisebase:
 *   embedding:
 *     batch-size: 16
 *     dimensions: 1024
 * </pre>
 */
@Data
@ConfigurationProperties(prefix = "wisebase.embedding")
public class EmbeddingProperties {

    /** 单次请求批量条数上限（SiliconFlow embeddings 接口批量上限 32，留余量取 16） */
    private int batchSize = 16;

    /** 向量维度（BGE-M3 固定 1024），写 Milvus 前校验，防止集合 schema 与实际返回不符 */
    private int dimensions = 1024;
}
