package com.wisebase.admin.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.wisebase.admin.dto.QuotaUpdateRequest;
import com.wisebase.admin.dto.TenantQuotaVO;
import com.wisebase.admin.entity.Tenant;
import com.wisebase.admin.mapper.TenantAdminMapper;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.PageQuery;
import com.wisebase.common.result.PageResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 租户配额管理：分页查看、调整配额、重置已用量。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TenantAdminService {

    private final TenantAdminMapper tenantMapper;

    /** 租户分页（支持按名称模糊搜索） */
    public PageResult<TenantQuotaVO> page(PageQuery query, String keyword) {
        Page<Tenant> page = new Page<>(query.getPageNum(), query.getPageSize());
        var wrapper = Wrappers.<Tenant>lambdaQuery()
                .like(StringUtils.hasText(keyword), Tenant::getName, keyword)
                .orderByAsc(Tenant::getId);
        Page<Tenant> result = tenantMapper.selectPage(page, wrapper);
        List<TenantQuotaVO> records = result.getRecords().stream().map(this::toVO).toList();
        return PageResult.of(records, result.getTotal(), query.getPageNum(), query.getPageSize());
    }

    /** 调整租户配额（不改变已用量） */
    public TenantQuotaVO updateQuota(Long tenantId, QuotaUpdateRequest request) {
        int updated = tenantMapper.updateQuota(tenantId, request.getQuotaToken(), request.getQuotaStorage());
        if (updated == 0) {
            throw new BusinessException(ErrorCode.TENANT_NOT_FOUND);
        }
        log.info("[管理后台] 配额已调整 tenantId={}, quotaToken={}, quotaStorage={}",
                tenantId, request.getQuotaToken(), request.getQuotaStorage());
        return toVO(requireTenant(tenantId));
    }

    /** 重置本月已用量（计费周期切换 / 手工纠偏） */
    public TenantQuotaVO resetUsedToken(Long tenantId) {
        int updated = tenantMapper.resetUsedToken(tenantId);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.TENANT_NOT_FOUND);
        }
        log.info("[管理后台] 已重置租户用量 tenantId={}", tenantId);
        return toVO(requireTenant(tenantId));
    }

    private Tenant requireTenant(Long tenantId) {
        Tenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null) {
            throw new BusinessException(ErrorCode.TENANT_NOT_FOUND);
        }
        return tenant;
    }

    private TenantQuotaVO toVO(Tenant tenant) {
        TenantQuotaVO vo = new TenantQuotaVO();
        vo.setId(tenant.getId());
        vo.setName(tenant.getName());
        vo.setQuotaToken(tenant.getQuotaToken());
        vo.setUsedToken(tenant.getUsedToken());
        vo.setQuotaStorage(tenant.getQuotaStorage());
        vo.setStatus(tenant.getStatus());
        vo.setCreateTime(tenant.getCreateTime());
        long quota = tenant.getQuotaToken() == null ? 0 : tenant.getQuotaToken();
        long used = tenant.getUsedToken() == null ? 0 : tenant.getUsedToken();
        vo.setUsagePercent(quota <= 0 ? 0.0 : Math.round(used * 10000.0 / quota) / 100.0);
        return vo;
    }
}
