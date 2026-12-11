package com.wisebase.common.modelconfig;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * model_config 运行时读取：主配置选取、Key 解密、TTL 缓存、异常降级、同主机匹配。
 */
@ExtendWith(MockitoExtension.class)
class ModelConfigProviderTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private final ApiKeyCipher cipher = new ApiKeyCipher("wisebase-admin-api-key-secret-32b");
    private ModelConfigProperties properties;
    private ModelConfigProvider provider;

    @BeforeEach
    void setUp() {
        properties = new ModelConfigProperties();
        properties.setCacheSeconds(30);
        provider = new ModelConfigProvider(jdbcTemplate, cipher, properties);
    }

    private Map<String, Object> row(String encryptedKey) {
        return Map.of(
                "id", 1L,
                "model_name", "deepseek-ai/DeepSeek-V3",
                "provider", "DEEPSEEK",
                "base_url", "https://api.siliconflow.cn/v1",
                "api_key", encryptedKey,
                "max_tokens", 4096);
    }

    @Test
    void primaryLoadsConfigAndDecryptsKey() {
        when(jdbcTemplate.queryForList(anyString())).thenReturn(List.of(row(cipher.encrypt("sk-runtime"))));

        Optional<ModelConfigSnapshot> snapshot = provider.primary();

        assertTrue(snapshot.isPresent());
        assertEquals("deepseek-ai/DeepSeek-V3", snapshot.get().modelName());
        assertEquals("sk-runtime", snapshot.get().apiKey());
        assertEquals(4096, snapshot.get().maxTokens());
        // Spring AI 自行拼接 /v1，快照需去掉末尾 /v1
        assertEquals("https://api.siliconflow.cn", snapshot.get().normalizedBaseUrl());
    }

    @Test
    void primaryIsCachedWithinTtl() {
        when(jdbcTemplate.queryForList(anyString())).thenReturn(List.of(row(cipher.encrypt("sk-1"))));

        provider.primary();
        provider.primary();

        verify(jdbcTemplate, times(1)).queryForList(anyString());
    }

    @Test
    void emptyTableFallsBackToEmpty() {
        when(jdbcTemplate.queryForList(anyString())).thenReturn(List.of());

        assertTrue(provider.primary().isEmpty());
    }

    @Test
    void databaseErrorDegradesToEmpty() {
        when(jdbcTemplate.queryForList(anyString()))
                .thenThrow(new DataAccessResourceFailureException("model_config 不存在"));

        assertTrue(provider.primary().isEmpty());
    }

    @Test
    void undecryptableKeyTreatedAsNotConfigured() {
        when(jdbcTemplate.queryForList(anyString())).thenReturn(List.of(row("not-a-valid-ciphertext")));

        Optional<ModelConfigSnapshot> snapshot = provider.primary();

        assertTrue(snapshot.isPresent());
        assertNull(snapshot.get().apiKey());
        assertFalse(snapshot.get().hasApiKey());
    }

    @Test
    void matchingHostOnlyReturnsSameGatewayConfig() {
        when(jdbcTemplate.queryForList(anyString())).thenReturn(List.of(row(cipher.encrypt("sk-1"))));

        assertTrue(provider.matchingHost("https://api.siliconflow.cn").isPresent());
        assertTrue(provider.matchingHost("https://api.siliconflow.cn/v1").isPresent());
        assertTrue(provider.matchingHost("https://open.bigmodel.cn/api/paas/v4").isEmpty());
    }

    @Test
    void missingJdbcTemplateAlwaysEmpty() {
        ModelConfigProvider noDb = new ModelConfigProvider(null, cipher, properties);
        assertTrue(noDb.primary().isEmpty());
    }
}
