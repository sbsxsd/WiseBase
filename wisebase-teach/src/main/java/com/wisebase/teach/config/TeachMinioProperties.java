package com.wisebase.teach.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 教学服务对象存储配置（原文快照）。
 *
 * <pre>
 * wisebase:
 *   minio:
 *     endpoint: http://localhost:9000
 *     access-key: minioadmin
 *     secret-key: minioadmin
 *     bucket: wisebase-teach
 * </pre>
 *
 * <p>教学快照使用独立桶，避免与 kb 文档桶对账巡检互相影响。
 */
@Data
@ConfigurationProperties(prefix = "wisebase.minio")
public class TeachMinioProperties {

    private String endpoint = "http://localhost:9000";

    private String accessKey = "minioadmin";

    private String secretKey = "minioadmin";

    /** 网页原文快照桶（与 kb 文档桶隔离） */
    private String bucket = "wisebase-teach";

    /** 启动时自动创建桶；关闭后需人工预建，否则首次写入会失败 */
    private boolean autoCreateBucket = true;

    /** 服务启动时是否校验桶可访问（MinIO 未就绪时仅告警，不阻断启动） */
    private boolean checkOnStartup = true;

    /** 快照预签名链接有效期（秒），前端「查看原文快照」用 */
    private int presignExpirySeconds = 3600;
}
