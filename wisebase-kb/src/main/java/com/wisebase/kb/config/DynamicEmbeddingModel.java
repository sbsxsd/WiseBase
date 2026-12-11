package com.wisebase.kb.config;

import com.wisebase.common.modelconfig.ModelConfigProvider;
import com.wisebase.common.modelconfig.ModelConfigSnapshot;
import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.retry.RetryUtils;
import org.springframework.util.StringUtils;

/**
 * 运行时可切换的 EmbeddingModel：base-url / api-key 取自管理后台 model_config，
 * 模型名（BGE-M3）仍由 wisebase 自身配置决定（后台当前只维护对话模型）。
 *
 * <p>只采用「与 yml 中 embedding base-url 同主机」的后台配置：
 * 若管理员把主模型切到其它供应商，向量化继续用原供应商的 yml 配置，避免模型与网关不匹配。
 *
 * <p>每次调用读取 {@link ModelConfigProvider}（内部有 TTL 缓存），配置变化后重建
 * {@link OpenAiEmbeddingModel}，后台修改 Key/baseURL 无需重启 kb。
 */
@Slf4j
public class DynamicEmbeddingModel implements EmbeddingModel {

    private record ConfigKey(Long id, String baseUrl, String apiKey) {
    }

    private record Delegate(ConfigKey key, OpenAiEmbeddingModel model) {
    }

    private final ModelConfigProvider configProvider;
    private final String defaultBaseUrl;
    private final String defaultApiKey;
    private final String embeddingModelName;

    private volatile Delegate delegate;

    public DynamicEmbeddingModel(ModelConfigProvider configProvider, String defaultBaseUrl,
                                 String defaultApiKey, String embeddingModelName) {
        this.configProvider = configProvider;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultApiKey = defaultApiKey;
        this.embeddingModelName = embeddingModelName;
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        return delegate().call(request);
    }

    @Override
    public float[] embed(Document document) {
        return delegate().embed(document);
    }

    @Override
    public int dimensions() {
        return delegate().dimensions();
    }

    private OpenAiEmbeddingModel delegate() {
        ModelConfigSnapshot snapshot = configProvider.matchingHost(defaultBaseUrl).orElse(null);
        String baseUrl = snapshot != null && StringUtils.hasText(snapshot.normalizedBaseUrl())
                ? snapshot.normalizedBaseUrl() : normalizeBaseUrl(defaultBaseUrl);
        String apiKey = snapshot != null && snapshot.hasApiKey() ? snapshot.apiKey() : defaultApiKey;

        ConfigKey key = new ConfigKey(snapshot != null ? snapshot.id() : null, baseUrl, apiKey);
        Delegate current = delegate;
        if (current != null && current.key().equals(key)) {
            return current.model();
        }
        synchronized (this) {
            current = delegate;
            if (current != null && current.key().equals(key)) {
                return current.model();
            }
            if (!StringUtils.hasText(apiKey)) {
                throw new IllegalStateException("未配置向量化 API Key：请在管理后台维护 model_config 或设置 SILICONFLOW_API_KEY");
            }
            OpenAiApi api = OpenAiApi.builder().baseUrl(baseUrl).apiKey(apiKey).build();
            OpenAiEmbeddingModel model = new OpenAiEmbeddingModel(
                    api,
                    MetadataMode.EMBED,
                    OpenAiEmbeddingOptions.builder().model(embeddingModelName).build(),
                    RetryUtils.DEFAULT_RETRY_TEMPLATE,
                    ObservationRegistry.NOOP);
            delegate = new Delegate(key, model);
            log.info("[模型配置] kb 向量化使用 baseUrl={}, model={}, 来源={}",
                    baseUrl, embeddingModelName, snapshot != null ? "model_config" : "yml");
            return model;
        }
    }

    private static String normalizeBaseUrl(String url) {
        if (!StringUtils.hasText(url)) {
            return "https://api.siliconflow.cn";
        }
        String normalized = url.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.endsWith("/v1")) {
            normalized = normalized.substring(0, normalized.length() - 3);
        }
        return normalized;
    }
}
