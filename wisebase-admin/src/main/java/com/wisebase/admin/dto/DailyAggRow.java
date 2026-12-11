package com.wisebase.admin.dto;

import lombok.Data;

/** 按日聚合行 */
@Data
public class DailyAggRow {
    private String day;
    private Long calls;
    private Long tokens;
}
