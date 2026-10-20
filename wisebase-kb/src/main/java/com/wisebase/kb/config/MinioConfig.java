package com.wisebase.kb.config;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MinIO 客户端配置。
 *
 * <p>桶初始化失败只告警不阻断启动：本地开发时 MinIO 可能晚于应用启动，
 * 此时首次上传会给出明确的 FILE_STORAGE_ERROR，便于定位。
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(MinioProperties.class)
public class MinioConfig {

    @Bean
    public MinioClient minioClient(MinioProperties properties) {
        return MinioClient.builder()
                .endpoint(properties.getEndpoint())
                .credentials(properties.getAccessKey(), properties.getSecretKey())
                .build();
    }

    @Bean
    public ApplicationRunner minioBucketInitializer(MinioClient minioClient, MinioProperties properties) {
        return args -> {
            if (!properties.isCheckOnStartup()) {
                return;
            }
            String bucket = properties.getBucket();
            try {
                boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
                if (exists) {
                    log.info("[WiseBase] MinIO 桶已就绪: {}", bucket);
                    return;
                }
                if (properties.isAutoCreateBucket()) {
                    minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                    log.info("[WiseBase] MinIO 桶创建成功: {}", bucket);
                } else {
                    log.warn("[WiseBase] MinIO 桶不存在且未开启自动创建: {}", bucket);
                }
            } catch (Exception e) {
                log.warn("[WiseBase] MinIO 桶检查失败（不影响启动，首次上传时会重试）: {}", e.getMessage());
            }
        };
    }
}
