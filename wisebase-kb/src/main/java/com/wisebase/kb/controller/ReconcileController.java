package com.wisebase.kb.controller;

import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.Result;
import com.wisebase.common.web.RequireRole;
import com.wisebase.kb.reconcile.ReconcileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 三端一致性对账接口（W8）：巡检 Milvus/ES/MinIO 与 MySQL 的数据一致性并自动修复。
 *
 * <p>定时巡检凌晨 3 点自动执行（wisebase.reconcile.cron 可调）；
 * 此接口供运维手动触发（ADMIN），演示时可立即验证对账效果。
 */
@Slf4j
@RestController
@RequestMapping("/api/kb/reconcile")
@RequiredArgsConstructor
public class ReconcileController {

    private final ReconcileService reconcileService;

    /**
     * 手动触发一轮对账，返回修复摘要。
     *
     * <p>只对当前登录用户所属租户执行；跨租户全量对账仅由系统定时任务触发，
     * 避免租户 ADMIN 通过该接口影响其他租户的向量/索引/对象存储。
     */
    @PostMapping("/run")
    @RequireRole("ADMIN")
    public Result<ReconcileService.ReconcileReport> run() {
        Long tenantId = UserContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        ReconcileService.ReconcileReport report = reconcileService.reconcileTenantWithLock(tenantId);
        return Result.success(report);
    }
}
