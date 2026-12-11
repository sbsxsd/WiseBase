package com.wisebase.common.modelconfig;

import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.retry.RetryUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import reactor.core.publisher.Flux;

/**
 * 运行时可切换的 ChatModel：优先使用管理后台 model_config 中启用的主模型，
 * 未配置时回退 yml / 环境变量。
 *
 * <p>每次调用读取 {@link ModelConfigProvider}（内部有 TTL 缓存），配置变化后重建
 * {@link OpenAiChatModel}，因此管理后台调整模型/Key/baseURL 无需重启 chat/agent/teach。
 *
 * <p>不使用 Spring AI 自动装配的 ChatModel：其 api-key 只在启动时读取 yml，
 * 无法响应后台变更，且 yml 未填 Key 时会直接启动失败。
 */
@Slf4j
public class DynamicChatModel implements ChatModel, ModelNameSupplier {

    /** 构建委托模型所需的配置快照（apiKey 参与比较，不参与日志输出） */
    private record ConfigKey(Long id, String baseUrl, String apiKey, String modelName, Integer maxTokens) {
    }

    private record Delegate(ConfigKey key, OpenAiChatModel model) {
    }

    private final ModelConfigProvider configProvider;
    private final String defaultBaseUrl;
    private final String defaultApiKey;
    private final String defaultModel;
    private final Integer defaultMaxTokens;

    /**
     * 可选的 RestClient.Builder：teach 用它注入 LLM 读超时（TEACH-12），
     * chat/agent 传 null 使用 Spring AI 默认构建方式。
     */
    private final RestClient.Builder restClientBuilder;

    private volatile Delegate delegate;

    public DynamicChatModel(ModelConfigProvider configProvider, String defaultBaseUrl,
                            String defaultApiKey, String defaultModel, Integer defaultMaxTokens) {
        this(configProvider, defaultBaseUrl, defaultApiKey, defaultModel, defaultMaxTokens, null);
    }

    public DynamicChatModel(ModelConfigProvider configProvider, String defaultBaseUrl,
                            String defaultApiKey, String defaultModel, Integer defaultMaxTokens,
                            RestClient.Builder restClientBuilder) {
        this.configProvider = configProvider;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultApiKey = defaultApiKey;
        this.defaultModel = defaultModel;
        this.defaultMaxTokens = defaultMaxTokens;
        this.restClientBuilder = restClientBuilder;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        return delegate().call(prompt);
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return delegate().stream(prompt);
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return delegate().getDefaultOptions();
    }

    /** 当前实际使用的模型名（用于消息落库与 done 事件展示） */
    @Override
    public String currentModelName() {
        ModelConfigSnapshot snapshot = configProvider.primary().orElse(null);
        return snapshot != null && StringUtils.hasText(snapshot.modelName())
                ? snapshot.modelName() : defaultModel;
    }

    private OpenAiChatModel delegate() {
        ModelConfigSnapshot snapshot = configProvider.primary().orElse(null);
        String baseUrl = StringUtils.hasText(snapshot != null ? snapshot.normalizedBaseUrl() : null)
                ? snapshot.normalizedBaseUrl() : normalizeBaseUrl(defaultBaseUrl);
        String apiKey = snapshot != null && snapshot.hasApiKey() ? snapshot.apiKey() : defaultApiKey;
        String modelName = snapshot != null && StringUtils.hasText(snapshot.modelName())
                ? snapshot.modelName() : defaultModel;
        Integer maxTokens = snapshot != null && snapshot.maxTokens() != null
                ? snapshot.maxTokens() : defaultMaxTokens;

        ConfigKey key = new ConfigKey(snapshot != null ? snapshot.id() : null,
                baseUrl, apiKey, modelName, maxTokens);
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
                throw new IllegalStateException("未配置模型 API Key：请在管理后台维护 model_config 或设置 SILICONFLOW_API_KEY");
            }
            OpenAiChatModel model = build(baseUrl, apiKey, modelName, maxTokens);
            delegate = new Delegate(key, model);
            log.info("[模型配置] 使用模型 provider={}, model={}, baseUrl={}, maxTokens={}",
                    snapshot != null ? snapshot.provider() : "yml", modelName, baseUrl, maxTokens);
            return model;
        }
    }

    private OpenAiChatModel build(String baseUrl, String apiKey, String modelName, Integer maxTokens) {
        OpenAiApi.Builder apiBuilder = OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey);
        if (restClientBuilder != null) {
            // 复用业务侧配置好的连接/读超时；build() 每次生成独立客户端，不与其它的调用共享可变状态
            apiBuilder.restClientBuilder(restClientBuilder.clone());
        }
        OpenAiChatOptions.Builder options = OpenAiChatOptions.builder().model(modelName);
        if (maxTokens != null) {
            options.maxTokens(maxTokens);
        }
        return OpenAiChatModel.builder()
                .openAiApi(apiBuilder.build())
                .defaultOptions(options.build())
                .retryTemplate(RetryUtils.DEFAULT_RETRY_TEMPLATE)
                .observationRegistry(ObservationRegistry.NOOP)
                .build();
    }

    /** Spring AI 会自行拼接 /v1/xxx，去掉末尾 /v1 避免路径重复 */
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
