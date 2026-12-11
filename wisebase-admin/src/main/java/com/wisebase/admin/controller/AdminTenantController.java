package com.wisebase.admin.controller;

import com.wisebase.admin.dto.QuotaUpdateRequest;
import com.wisebase.admin.dto.TenantQuotaVO;
import com.wisebase.admin.service.TenantAdminService;
import com.wisebase.common.result.PageQuery;
import com.wisebase.common.result.PageResult;
import com.wisebase.common.result.Result;
import com.wisebase.common.web.RequireRole;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理后台 - 租户配额（仅 ADMIN）
 */
@RestController
@RequestMapping("/api/admin/tenants")
@RequiredArgsConstructor
@RequireRole("ADMIN")
public class AdminTenantController {

    private final TenantAdminService tenantAdminService;

    /** 租户分页（含配额与已用比例） */
    @GetMapping
    public PageResult<TenantQuotaVO> page(@Valid PageQuery query,
                                          @RequestParam(required = false) String keyword) {
        return tenantAdminService.page(query, keyword);
    }

    /** 调整 Token / 存储配额 */
    @PutMapping("/{id}/quota")
    public Result<TenantQuotaVO> updateQuota(@PathVariable Long id,
                                             @Valid @RequestBody QuotaUpdateRequest request) {
        return Result.success("配额已更新", tenantAdminService.updateQuota(id, request));
    }

    /** 重置本月已用 Token（计费周期切换 / 手工纠偏） */
    @PostMapping("/{id}/reset-usage")
    public Result<TenantQuotaVO> resetUsage(@PathVariable Long id) {
        return Result.success("已重置用量", tenantAdminService.resetUsedToken(id));
    }
}
