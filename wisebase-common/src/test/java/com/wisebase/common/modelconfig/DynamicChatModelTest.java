package com.wisebase.common.modelconfig;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 运行时模型切换的核心逻辑回归：管理后台配置优先，未配置/缺模型名时回退 yml 默认值。
 */
class DynamicChatModelTest {

    private final ModelConfigProvider provider = mock(ModelConfigProvider.class);

    private DynamicChatModel model(String defaultModel) {
        return new DynamicChatModel(provider, "https://api.siliconflow.cn",
                "sk-test", defaultModel, null);
    }

    @Test
    void usesModelConfigWhenConfigured() {
        when(provider.primary()).thenReturn(Optional.of(
                new ModelConfigSnapshot(1L, "glm-4-plus", "GLM", "https://open.bigmodel.cn/api/paas/v4",
                        "key", 4096)));
        assertEquals("glm-4-plus", model("deepseek-ai/DeepSeek-V3").currentModelName());
    }

    @Test
    void fallsBackToYmlWhenNoConfig() {
        when(provider.primary()).thenReturn(Optional.empty());
        assertEquals("deepseek-ai/DeepSeek-V3", model("deepseek-ai/DeepSeek-V3").currentModelName());
    }

    @Test
    void fallsBackToYmlWhenConfiguredModelNameBlank() {
        when(provider.primary()).thenReturn(Optional.of(
                new ModelConfigSnapshot(2L, "  ", "GLM", null, null, null)));
        assertEquals("deepseek-ai/DeepSeek-V3", model("deepseek-ai/DeepSeek-V3").currentModelName());
    }
}
