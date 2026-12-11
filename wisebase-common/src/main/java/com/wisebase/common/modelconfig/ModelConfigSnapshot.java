package com.wisebase.common.modelconfig;

import org.springframework.util.StringUtils;

import java.net.URI;

/**
 * model_config 中一条启用配置的运行时快照（api_key 已解密）。
 *
 * @param id        配置主键
 * @param modelName 模型名称，如 deepseek-ai/DeepSeek-V3
 * @param provider  供应商，如 DEEPSEEK/GLM
 * @param baseUrl   API 地址（后台录入通常带 /v1）
 * @param apiKey    已解密的 API Key；未配置时为 null
 * @param maxTokens 最大输出 Token
 */
public record ModelConfigSnapshot(Long id, String modelName, String provider,
                                  String baseUrl, String apiKey, Integer maxTokens) {

    /** 是否配置了可用的 API Key */
    public boolean hasApiKey() {
        return StringUtils.hasText(apiKey);
    }

    /**
     * Spring AI 的 OpenAI 客户端会自行拼接 {@code /v1/chat/completions}、{@code /v1/embeddings}，
     * 因此 base-url 需去掉末尾的 /v1，否则会请求成 /v1/v1/xxx。
     */
    public String normalizedBaseUrl() {
        if (!StringUtils.hasText(baseUrl)) {
            return null;
        }
        String url = baseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (url.endsWith("/v1")) {
            url = url.substring(0, url.length() - 3);
        }
        return url;
    }

    /** base-url 主机名（用于判断某配置是否与给定服务地址属于同一供应商网关） */
    public String host() {
        return hostOf(baseUrl);
    }

    /** 提取 URL 主机名；解析失败返回 null */
    public static String hostOf(String url) {
        if (!StringUtils.hasText(url)) {
            return null;
        }
        try {
            String host = URI.create(url.trim()).getHost();
            return host == null ? null : host.toLowerCase();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
