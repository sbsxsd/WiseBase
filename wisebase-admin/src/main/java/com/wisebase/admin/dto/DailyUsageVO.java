package com.wisebase.admin.dto;

import lombok.Data;

/** 按日用量 */
@Data
public class DailyUsageVO {
    private String date;
    private long chatTokens;
    private long teachTokens;
    private long totalTokens;
    private long calls;
}
