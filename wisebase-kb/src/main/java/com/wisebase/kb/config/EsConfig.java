package com.wisebase.kb.config;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.kb.vector.EsRepository;
import lombok.extern.slf4j.Slf4j;
import org.elasticsearch.client.RestClient;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Elasticsearch 客户端配置：复用 Boot 自动装配的低级 RestClient
 * （spring.elasticsearch.*，健康检查组件已自动纳管），仅补充高层 client 与索引初始化。
 *
 * <p>索引初始化失败只告警不阻断启动，{@link EsRepository} 写入时惰性重试。
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EsProperties.class)
public class EsConfig {

    @Bean
    public ElasticsearchClient elasticsearchClient(RestClient restClient, ObjectMapper objectMapper) {
        return new ElasticsearchClient(new RestClientTransport(restClient, new JacksonJsonpMapper(objectMapper)));
    }

    @Bean
    public ApplicationRunner esIndexInitializer(EsRepository esRepository) {
        return args -> {
            try {
                esRepository.ensureIndex();
            } catch (Exception e) {
                log.warn("[WiseBase] ES 索引初始化失败（不影响启动，首次写入时重试）: {}", e.getMessage());
            }
        };
    }
}
