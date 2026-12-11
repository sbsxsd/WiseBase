package com.wisebase.admin.dto;

import lombok.Data;

/** 按模型聚合行 */
@Data
public class ModelAggRow {
    private String model;
    private Long calls;
    private Long tokens;
}
