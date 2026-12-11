package com.wisebase.admin.dto;

import lombok.Data;

import java.time.LocalDateTime;

/** 租户配额视图 */
@Data
public class TenantQuotaVO {
    private Long id;
    private String name;
    /** 月度 Token 配额 */
    private Long quotaToken;
    /** 已用 Token */
    private Long usedToken;
    /** 已用比例（0~100，保留两位） */
    private Double usagePercent;
    /** 存储配额（字节） */
    private Long quotaStorage;
    /** 1 启用 0 禁用 */
    private Integer status;
    private LocalDateTime createTime;
}
