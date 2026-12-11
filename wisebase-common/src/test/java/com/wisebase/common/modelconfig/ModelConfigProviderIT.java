package com.wisebase.common.modelconfig;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * model_config 读取集成测试：在真实 MySQL 上验证 SQL 语义。
 *
 * <p>单测里 JdbcTemplate 是 mock 的，只能验证解密与缓存逻辑；
 * 这里补上「status 过滤 + priority 排序 + LIMIT 1」这段手写 SQL 的真实行为，
 * 避免 SQL 写错（如忘记 status 条件、排序方向反了）在单测中漏过。
 */
@Testcontainers(disabledWithoutDocker = true)
class ModelConfigProviderIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withDatabaseName("wisebase")
            .withInitScript("schema-model-config.sql");

    private JdbcTemplate jdbcTemplate;
    private final ApiKeyCipher cipher = new ApiKeyCipher("wisebase-admin-api-key-secret-32b");

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.update("DELETE FROM model_config");
    }

    private ModelConfigProvider newProvider() {
        ModelConfigProperties properties = new ModelConfigProperties();
        properties.setCacheSeconds(1);
        return new ModelConfigProvider(jdbcTemplate, cipher, properties);
    }

    private void insert(String model, String provider, int priority, int status) {
        jdbcTemplate.update("INSERT INTO model_config "
                        + "(model_name, provider, priority, base_url, api_key, max_tokens, status) "
                        + "VALUES (?, ?, ?, ?, ?, 4096, ?)",
                model, provider, priority, "https://api.siliconflow.cn/v1", cipher.encrypt("sk-" + model), status);
    }

    @Test
    void picksLowestPriorityEnabledConfigAndDecryptsKey() {
        insert("glm-4-flash", "GLM", 2, 1);
        insert("deepseek-ai/DeepSeek-V3", "DEEPSEEK", 1, 1);

        Optional<ModelConfigSnapshot> snapshot = newProvider().primary();

        assertTrue(snapshot.isPresent());
        assertEquals("deepseek-ai/DeepSeek-V3", snapshot.get().modelName());
        assertEquals("DEEPSEEK", snapshot.get().provider());
        assertEquals("sk-deepseek-ai/DeepSeek-V3", snapshot.get().apiKey(), "api_key 应解密后返回");
        assertEquals("https://api.siliconflow.cn", snapshot.get().normalizedBaseUrl(), "/v1 应被去掉");
    }

    @Test
    void ignoresDisabledConfig() {
        insert("glm-4-flash", "GLM", 1, 0);
        insert("deepseek-ai/DeepSeek-V3", "DEEPSEEK", 2, 1);

        Optional<ModelConfigSnapshot> snapshot = newProvider().primary();

        assertTrue(snapshot.isPresent());
        assertEquals("deepseek-ai/DeepSeek-V3", snapshot.get().modelName(), "status=0 的配置必须被跳过");
    }

    @Test
    void returnsEmptyWhenNoEnabledConfig() {
        insert("glm-4-flash", "GLM", 1, 0);

        assertFalse(newProvider().primary().isPresent());
    }
}
