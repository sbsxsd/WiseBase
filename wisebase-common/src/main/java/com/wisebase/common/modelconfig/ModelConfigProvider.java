package com.wisebase.common.modelconfig;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * model_config 运行时读取：让管理后台的模型配置在 chat/agent/teach/kb 中生效。
 *
 * <p>读取规则：status=1 的记录中按 priority 升序取第一条（后台约定的主模型）。
 * 结果按 {@code wisebase.model-config.cache-seconds} 缓存，后台修改后最多延迟该秒数生效。
 *
 * <p>容错：表不存在/数据库异常/Key 解密失败时返回空，调用方回退到 yml/env 配置，
 * 保证模型配置故障不会阻断问答主链路。
 */
@Slf4j
public class ModelConfigProvider {

    private static final String QUERY_PRIMARY = """
            SELECT id, model_name, provider, base_url, api_key, max_tokens
            FROM model_config
            WHERE status = 1
            ORDER BY priority ASC, id ASC
            LIMIT 1
            """;

    /** JdbcTemplate 可能不存在（未配置数据源的模块），此时始终回退 yml */
    private final JdbcTemplate jdbcTemplate;
    private final ApiKeyCipher cipher;
    private final long cacheMillis;

    private volatile Optional<ModelConfigSnapshot> cached = Optional.empty();
    private volatile long expireAt;
    private volatile boolean failureLogged;

    public ModelConfigProvider(JdbcTemplate jdbcTemplate, ApiKeyCipher cipher, ModelConfigProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.cipher = cipher;
        this.cacheMillis = Math.max(1, properties.getCacheSeconds()) * 1000L;
    }

    /** 当前启用的主模型配置（priority 最小） */
    public Optional<ModelConfigSnapshot> primary() {
        long now = System.currentTimeMillis();
        if (now < expireAt) {
            return cached;
        }
        synchronized (this) {
            if (System.currentTimeMillis() < expireAt) {
                return cached;
            }
            Optional<ModelConfigSnapshot> loaded = load();
            cached = loaded;
            expireAt = System.currentTimeMillis() + cacheMillis;
            return loaded;
        }
    }

    /**
     * 与给定服务地址同一网关的主模型配置。
     *
     * <p>用于 kb 的 embedding/rerank：这两类模型（BGE-M3 / BGE-Reranker）只存在于特定供应商，
     * 后台把主模型切到其它供应商时，不应把不兼容的 base-url 套用到向量化/精排上。
     */
    public Optional<ModelConfigSnapshot> matchingHost(String serviceBaseUrl) {
        String host = ModelConfigSnapshot.hostOf(serviceBaseUrl);
        if (host == null) {
            return Optional.empty();
        }
        return primary().filter(snapshot -> host.equals(snapshot.host()));
    }

    private Optional<ModelConfigSnapshot> load() {
        if (jdbcTemplate == null) {
            return Optional.empty();
        }
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(QUERY_PRIMARY);
            if (rows.isEmpty()) {
                failureLogged = false;
                return Optional.empty();
            }
            ModelConfigSnapshot snapshot = toSnapshot(rows.get(0));
            failureLogged = false;
            log.debug("[模型配置] 已加载主模型 id={}, provider={}, model={}, baseUrl={}",
                    snapshot.id(), snapshot.provider(), snapshot.modelName(), snapshot.normalizedBaseUrl());
            return Optional.of(snapshot);
        } catch (DataAccessException e) {
            // 表缺失/数据库抖动：仅首次告警，恢复后重置，避免每个缓存周期刷屏
            if (!failureLogged) {
                log.warn("[模型配置] 读取 model_config 失败，回退 yml 配置: {}", e.getMessage());
                failureLogged = true;
            }
            return Optional.empty();
        }
    }

    private ModelConfigSnapshot toSnapshot(Map<String, Object> row) {
        String encryptedKey = asString(row.get("api_key"));
        String apiKey = null;
        if (StringUtils.hasText(encryptedKey)) {
            try {
                apiKey = cipher.decrypt(encryptedKey);
            } catch (RuntimeException e) {
                log.warn("[模型配置] API Key 解密失败（检查各服务 api-key-secret 是否一致），回退 yml: {}",
                        e.getMessage());
            }
        }
        Object maxTokens = row.get("max_tokens");
        return new ModelConfigSnapshot(
                asLong(row.get("id")),
                asString(row.get("model_name")),
                asString(row.get("provider")),
                asString(row.get("base_url")),
                apiKey,
                maxTokens instanceof Number number ? number.intValue() : null);
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private Long asLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }
}
