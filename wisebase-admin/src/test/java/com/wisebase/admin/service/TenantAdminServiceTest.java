package com.wisebase.admin.service;

import com.wisebase.admin.dto.QuotaUpdateRequest;
import com.wisebase.admin.dto.TenantQuotaVO;
import com.wisebase.admin.entity.Tenant;
import com.wisebase.admin.mapper.TenantAdminMapper;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 租户配额管理：用量百分比计算、目标不存在报错、重置用量。
 */
@ExtendWith(MockitoExtension.class)
class TenantAdminServiceTest {

    @Mock
    private TenantAdminMapper tenantMapper;

    private TenantAdminService service;

    @BeforeEach
    void setUp() {
        service = new TenantAdminService(tenantMapper);
    }

    private Tenant tenant(long quota, long used) {
        Tenant t = new Tenant();
        t.setId(1L);
        t.setName("默认租户");
        t.setQuotaToken(quota);
        t.setUsedToken(used);
        t.setQuotaStorage(1024L);
        t.setStatus(1);
        return t;
    }

    @Test
    void updateQuotaRecomputesUsagePercent() {
        when(tenantMapper.updateQuota(1L, 200L, 4096L)).thenReturn(1);
        when(tenantMapper.selectById(1L)).thenReturn(tenant(200, 50));

        QuotaUpdateRequest req = new QuotaUpdateRequest();
        req.setQuotaToken(200L);
        req.setQuotaStorage(4096L);
        TenantQuotaVO vo = service.updateQuota(1L, req);

        // 50 / 200 = 25%
        assertEquals(25.0, vo.getUsagePercent());
        assertEquals(200L, vo.getQuotaToken());
    }

    @Test
    void updateQuotaOfMissingTenantRejected() {
        when(tenantMapper.updateQuota(9L, 100L, 100L)).thenReturn(0);
        QuotaUpdateRequest req = new QuotaUpdateRequest();
        req.setQuotaToken(100L);
        req.setQuotaStorage(100L);

        BusinessException e = assertThrows(BusinessException.class, () -> service.updateQuota(9L, req));
        assertEquals(ErrorCode.TENANT_NOT_FOUND.getCode(), e.getCode());
    }

    @Test
    void resetUsageClearsCounter() {
        when(tenantMapper.resetUsedToken(1L)).thenReturn(1);
        when(tenantMapper.selectById(1L)).thenReturn(tenant(1_000_000L, 0));

        TenantQuotaVO vo = service.resetUsedToken(1L);

        verify(tenantMapper).resetUsedToken(1L);
        assertEquals(0L, vo.getUsedToken());
        assertEquals(0.0, vo.getUsagePercent());
    }

    @Test
    void zeroQuotaAvoidsDivisionByZero() {
        when(tenantMapper.resetUsedToken(1L)).thenReturn(1);
        when(tenantMapper.selectById(1L)).thenReturn(tenant(0, 10));

        assertEquals(0.0, service.resetUsedToken(1L).getUsagePercent());
    }
}
