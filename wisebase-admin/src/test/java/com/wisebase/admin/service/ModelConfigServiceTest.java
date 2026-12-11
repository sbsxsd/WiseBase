package com.wisebase.admin.service;

import com.wisebase.admin.dto.ModelConfigRequest;
import com.wisebase.admin.dto.ModelConfigVO;
import com.wisebase.admin.entity.ModelConfig;
import com.wisebase.admin.mapper.ModelConfigMapper;
import com.wisebase.common.modelconfig.ApiKeyCipher;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模型配置管理：新增必填 Key、Key 加密存储且不回显、供应商优先级唯一、修改留空保持原 Key。
 */
@ExtendWith(MockitoExtension.class)
class ModelConfigServiceTest {

    @Mock
    private ModelConfigMapper mapper;

    private ModelConfigService service;

    @BeforeEach
    void setUp() {
        service = new ModelConfigService(mapper, new ApiKeyCipher("wisebase-admin-api-key-secret-32b"));
    }

    private ModelConfigRequest request(String apiKey) {
        ModelConfigRequest req = new ModelConfigRequest();
        req.setModelName("deepseek-ai/DeepSeek-V3");
        req.setProvider("DEEPSEEK");
        req.setPriority(1);
        req.setBaseUrl("https://api.siliconflow.cn/v1");
        req.setApiKey(apiKey);
        req.setMaxTokens(4096);
        req.setStatus(1);
        return req;
    }

    @Test
    void createRequiresApiKey() {
        BusinessException e = assertThrows(BusinessException.class, () -> service.create(request("  ")));
        assertEquals(ErrorCode.PARAM_ERROR.getCode(), e.getCode());
    }

    @Test
    void createEncryptsKeyAndNeverEchoesIt() {
        when(mapper.selectCount(any())).thenReturn(0L);
        ArgumentCaptor<ModelConfig> captor = ArgumentCaptor.forClass(ModelConfig.class);

        ModelConfigVO vo = service.create(request("sk-plain-key"));
        verify(mapper).insert(captor.capture());

        // 落库为密文（非明文）
        assertNotEquals("sk-plain-key", captor.getValue().getApiKey());
        // VO 不含 key 字段，仅标记已配置
        assertTrue(vo.getApiKeyConfigured());
        assertEquals("DEEPSEEK", vo.getProvider());
    }

    @Test
    void duplicatePriorityRejected() {
        when(mapper.selectCount(any())).thenReturn(1L);
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.create(request("sk-x")));
        assertEquals(ErrorCode.PARAM_ERROR.getCode(), e.getCode());
    }

    @Test
    void updateWithBlankKeyKeepsExisting() {
        ModelConfig existing = new ModelConfig();
        existing.setId(7L);
        existing.setApiKey("old-cipher");
        when(mapper.selectById(7L)).thenReturn(existing);
        when(mapper.selectCount(any())).thenReturn(0L);
        ArgumentCaptor<ModelConfig> captor = ArgumentCaptor.forClass(ModelConfig.class);

        service.update(7L, request(""));
        verify(mapper).updateById(captor.capture());

        assertEquals("old-cipher", captor.getValue().getApiKey());
    }

    @Test
    void updateWithNewKeyReplacesCipher() {
        ModelConfig existing = new ModelConfig();
        existing.setId(7L);
        existing.setApiKey("old-cipher");
        when(mapper.selectById(7L)).thenReturn(existing);
        when(mapper.selectCount(any())).thenReturn(0L);
        ArgumentCaptor<ModelConfig> captor = ArgumentCaptor.forClass(ModelConfig.class);

        service.update(7L, request("sk-new"));
        verify(mapper).updateById(captor.capture());

        assertNotEquals("old-cipher", captor.getValue().getApiKey());
        assertNotEquals("sk-new", captor.getValue().getApiKey());
    }
}
