package com.wisebase.common.modelconfig;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 模型配置运行时参数。
 *
 * <p>管理后台修改 model_config 后，各服务通过缓存 + TTL 感知变更：
 * 生效延迟上限为 {@link #cacheSeconds} 秒。
 */
@ConfigurationProperties(prefix = "wisebase.model-config")
public class ModelConfigProperties {

    /**
     * 管理后台 model_config.api_key 的 AES 加密密钥。
     * 管理后台加密、chat/kb 解密必须使用同一密钥，生产用环境变量注入。
     */
    private String apiKeySecret = "wisebase-admin-api-key-secret-32b";

    /** 配置缓存秒数（后台修改后的最大生效延迟） */
    private int cacheSeconds = 30;

    public String getApiKeySecret() {
        return apiKeySecret;
    }

    public void setApiKeySecret(String apiKeySecret) {
        this.apiKeySecret = apiKeySecret;
    }

    public int getCacheSeconds() {
        return cacheSeconds;
    }

    public void setCacheSeconds(int cacheSeconds) {
        this.cacheSeconds = cacheSeconds;
    }
}
