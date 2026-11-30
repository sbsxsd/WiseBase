package com.wisebase.teach.config;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 教学服务 MinIO 客户端配置。
 *
 * <p>桶初始化失败只告警不阻断启动：本地开发时 MinIO 可能晚于应用启动，
 * 此时首次快照写入会记录告警并降级（引用仍保留原始 URL）。
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(TeachMinioProperties.class)
public class TeachMinioConfig {

    @Bean
    public MinioClient teachMinioClient(TeachMinioProperties properties) {
        return MinioClient.builder()
                .endpoint(properties.getEndpoint())
                .credentials(properties.getAccessKey(), properties.getSecretKey())
                .build();
    }

    @Bean
    public ApplicationRunner teachMinioBucketInitializer(MinioClient teachMinioClient,
                                                         TeachMinioProperties properties) {
        return args -> {
            if (!properties.isCheckOnStartup()) {
                return;
            }
            String bucket = properties.getBucket();
            try {
                boolean exists = teachMinioClient.bucketExists(
                        BucketExistsArgs.builder().bucket(bucket).build());
                if (exists) {
                    log.info("[teach-snapshot] MinIO 桶已就绪: {}", bucket);
                    return;
                }
                if (properties.isAutoCreateBucket()) {
                    teachMinioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                    log.info("[teach-snapshot] MinIO 桶创建成功: {}", bucket);
                } else {
                    log.warn("[teach-snapshot] MinIO 桶不存在且未开启自动创建: {}", bucket);
                }
            } catch (Exception e) {
                log.warn("[teach-snapshot] MinIO 桶检查失败（不影响启动，首次写入会重试）: {}", e.getMessage());
            }
        };
    }
}
