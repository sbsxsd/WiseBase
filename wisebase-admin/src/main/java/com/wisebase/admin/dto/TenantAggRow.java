package com.wisebase.admin.dto;

import lombok.Data;

/** 按租户聚合行 */
@Data
public class TenantAggRow {
    private Long tenantId;
    private String tenantName;
    private Long quotaToken;
    private Long usedToken;
    private Long teachPromptTokens;
    private Long teachCompletionTokens;
    private Long teachCalls;
}
