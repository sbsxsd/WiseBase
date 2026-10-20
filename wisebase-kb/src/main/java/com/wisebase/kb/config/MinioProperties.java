package com.wisebase.kb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * MinIO 对象存储配置
 *
 * <pre>
 * wisebase:
 *   minio:
 *     endpoint: http://localhost:9000
 *     access-key: minioadmin
 *     secret-key: minioadmin
 *     bucket: wisebase
 *     presign-expiry-seconds: 3600
 * </pre>
 */
@Data
@ConfigurationProperties(prefix = "wisebase.minio")
public class MinioProperties {

    private String endpoint = "http://localhost:9000";

    private String accessKey = "minioadmin";

    private String secretKey = "minioadmin";

    /** 存放原始文档的桶名 */
    private String bucket = "wisebase";

    /** 预签名下载链接有效期（秒） */
    private int presignExpirySeconds = 3600;

    /** 启动时自动创建桶；关闭后需人工预建，否则首次上传会失败 */
    private boolean autoCreateBucket = true;

    /** 服务启动时是否校验桶可访问（MinIO 未就绪时仅告警，不阻断启动） */
    private boolean checkOnStartup = true;
}
