package com.wisebase.admin.dto;

import lombok.Data;

import java.util.List;

/** 用量报表汇总 */
@Data
public class UsageSummaryVO {

    /** 区间起止（yyyy-MM-dd，null = 不限） */
    private String startDate;
    private String endDate;

    /* ===== 总量 ===== */
    private long chatPromptTokens;
    private long chatCompletionTokens;
    private long chatCalls;
    private long teachPromptTokens;
    private long teachCompletionTokens;
    private long teachCalls;
    /** 全量 token 合计 */
    private long totalTokens;

    /* ===== 明细 ===== */
    private List<ModelUsageVO> byModel;
    private List<TenantUsageVO> byTenant;
    private List<DailyUsageVO> byDay;
}
