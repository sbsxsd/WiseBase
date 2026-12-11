package com.wisebase.kb.config;

import com.wisebase.kb.vector.MilvusRepository;
import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Milvus 客户端配置：连接 + 启动时集合初始化。
 *
 * <p>集合初始化失败只告警不阻断启动（本地开发时 Milvus 可能晚于应用就绪），
 * {@link MilvusRepository} 的写入/检索会惰性重试 ensureCollection。
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MilvusProperties.class)
public class MilvusConfig {

    @Bean
    public MilvusClientV2 milvusClient(MilvusProperties properties) {
        // 不能设置 rpcDeadlineMs：SDK 2.4.5 在构造时对 blockingStub 调用一次 withDeadlineAfter，
        // 得到的是“当前时间 + N ms”的绝对 deadline，客户端创建 N 秒后所有 RPC 都会以
        // DEADLINE_EXCEEDED（deadline 早已过期）失败，必须保持 0（不设置 deadline）。
        ConnectConfig config = ConnectConfig.builder()
                .uri("http://" + properties.getHost() + ":" + properties.getPort())
                .connectTimeoutMs(properties.getConnectTimeoutMs())
                .build();
        // Milvus SDK 的初始 Connect RPC 内部固定 1s deadline，冷启动时容易失败；
        // 这里做有限重试，避免 Docker 刚重启时 kb 直接启动失败。
        for (int attempt = 1; attempt <= 10; attempt++) {
            try {
                return new MilvusClientV2(config);
            } catch (Exception e) {
                if (attempt == 10) {
                    throw e;
                }
                log.warn("[WiseBase] Milvus 连接失败（第 {} 次），2s 后重试：{}", attempt, e.getMessage());
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw new IllegalStateException("Milvus 连接失败");
    }

    @Bean
    public ApplicationRunner milvusCollectionInitializer(MilvusRepository repository) {
        return args -> {
            try {
                repository.ensureCollection();
            } catch (Exception e) {
                log.warn("[WiseBase] Milvus 集合初始化失败（不影响启动，首次写入时重试）: {}", e.getMessage());
            }
        };
    }
}
