package com.wisebase.admin.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.admin.dto.ModelConfigRequest;
import com.wisebase.admin.dto.ModelConfigVO;
import com.wisebase.admin.entity.ModelConfig;
import com.wisebase.admin.mapper.ModelConfigMapper;
import com.wisebase.common.modelconfig.ApiKeyCipher;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 模型配置管理（主备降级顺序）：增删改查 + 启停。
 *
 * <p>安全：api_key 经 {@link ApiKeyCipher} 加密存储，任何响应都不回显。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModelConfigService {

    private final ModelConfigMapper modelConfigMapper;
    private final ApiKeyCipher apiKeyCipher;

    /** 列表（按降级顺序：priority 升序） */
    public List<ModelConfigVO> list() {
        return modelConfigMapper.selectList(Wrappers.<ModelConfig>lambdaQuery()
                        .orderByAsc(ModelConfig::getPriority)
                        .orderByAsc(ModelConfig::getId))
                .stream().map(this::toVO).toList();
    }

    /** 新增 */
    public ModelConfigVO create(ModelConfigRequest request) {
        if (!StringUtils.hasText(request.getApiKey())) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "新增模型必须填写 API Key");
        }
        ensurePriorityUnique(request.getProvider(), request.getPriority(), null);
        ModelConfig entity = new ModelConfig();
        apply(entity, request);
        entity.setApiKey(apiKeyCipher.encrypt(request.getApiKey()));
        modelConfigMapper.insert(entity);
        log.info("[管理后台] 新增模型配置 id={}, provider={}, priority={}",
                entity.getId(), entity.getProvider(), entity.getPriority());
        return toVO(entity);
    }

    /** 修改（apiKey 留空 = 保持原值） */
    public ModelConfigVO update(Long id, ModelConfigRequest request) {
        ModelConfig entity = requireModel(id);
        ensurePriorityUnique(request.getProvider(), request.getPriority(), id);
        apply(entity, request);
        if (StringUtils.hasText(request.getApiKey())) {
            entity.setApiKey(apiKeyCipher.encrypt(request.getApiKey()));
        }
        modelConfigMapper.updateById(entity);
        log.info("[管理后台] 修改模型配置 id={}, provider={}, priority={}",
                id, entity.getProvider(), entity.getPriority());
        return toVO(entity);
    }

    /** 删除（物理删除；模型配置无常驻历史语义） */
    public void delete(Long id) {
        requireModel(id);
        modelConfigMapper.deleteById(id);
        log.info("[管理后台] 删除模型配置 id={}", id);
    }

    /** 启停 */
    public ModelConfigVO toggleStatus(Long id, int status) {
        if (status != 0 && status != 1) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "status 只能为 0 或 1");
        }
        ModelConfig entity = requireModel(id);
        entity.setStatus(status);
        modelConfigMapper.updateById(entity);
        log.info("[管理后台] 模型配置 {} id={}", status == 1 ? "启用" : "停用", id);
        return toVO(entity);
    }

    private void ensurePriorityUnique(String provider, Integer priority, Long excludeId) {
        Long count = modelConfigMapper.selectCount(Wrappers.<ModelConfig>lambdaQuery()
                .eq(ModelConfig::getProvider, provider)
                .eq(ModelConfig::getPriority, priority)
                .ne(excludeId != null, ModelConfig::getId, excludeId));
        if (count != null && count > 0) {
            throw new BusinessException(ErrorCode.PARAM_ERROR,
                    "该供应商下优先级 " + priority + " 已被占用，请更换");
        }
    }

    private ModelConfig requireModel(Long id) {
        ModelConfig entity = modelConfigMapper.selectById(id);
        if (entity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "模型配置不存在");
        }
        return entity;
    }

    private void apply(ModelConfig entity, ModelConfigRequest request) {
        entity.setModelName(request.getModelName());
        entity.setProvider(request.getProvider());
        entity.setPriority(request.getPriority());
        entity.setBaseUrl(request.getBaseUrl());
        entity.setMaxTokens(request.getMaxTokens());
        entity.setStatus(request.getStatus());
    }

    private ModelConfigVO toVO(ModelConfig entity) {
        ModelConfigVO vo = new ModelConfigVO();
        vo.setId(entity.getId());
        vo.setModelName(entity.getModelName());
        vo.setProvider(entity.getProvider());
        vo.setPriority(entity.getPriority());
        vo.setBaseUrl(entity.getBaseUrl());
        vo.setMaxTokens(entity.getMaxTokens());
        vo.setStatus(entity.getStatus());
        vo.setApiKeyConfigured(StringUtils.hasText(entity.getApiKey()));
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }
}
