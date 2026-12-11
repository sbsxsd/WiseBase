package com.wisebase.admin.dto;

import lombok.Data;

/** 按租户用量 */
@Data
public class TenantUsageVO {
    private Long tenantId;
    private String tenantName;
    /** 配额（Token） */
    private Long quotaToken;
    /** 已用（chat/agent 配额计数，累计口径，不受日期过滤） */
    private Long usedToken;
    /** 报表区间内 teach 调用 token */
    private long teachTokens;
    /** 报表区间内 teach 调用次数 */
    private long teachCalls;
}
