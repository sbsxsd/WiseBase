package com.wisebase.admin.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 配额调整请求 */
@Data
public class QuotaUpdateRequest {

    @NotNull(message = "Token 配额不能为空")
    @Min(value = 0, message = "Token 配额不能为负数")
    private Long quotaToken;

    @NotNull(message = "存储配额不能为空")
    @Min(value = 0, message = "存储配额不能为负数")
    private Long quotaStorage;
}
