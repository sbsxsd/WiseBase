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

    /** gRPC 连接超时（毫秒）：Milvus 冷启动或 Docker 端口代理较慢时默认 0.8s 容易超时 */
    private long connectTimeoutMs = 10000;

    /** 切片向量集合名 */
    private String collection = "kb_chunk_vector";
}
