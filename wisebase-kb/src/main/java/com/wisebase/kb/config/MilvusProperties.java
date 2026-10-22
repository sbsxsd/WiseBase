package com.wisebase.kb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Milvus 向量库配置
 *
 * <pre>
 * wisebase:
 *   milvus:
 *     host: localhost
 *     port: 19530
 *     collection: kb_chunk_vector
 * </pre>
 */
@Data
@ConfigurationProperties(prefix = "wisebase.milvus")
public class MilvusProperties {

    private String host = "localhost";

    private int port = 19530;

    /** 切片向量集合名 */
    private String collection = "kb_chunk_vector";
}
