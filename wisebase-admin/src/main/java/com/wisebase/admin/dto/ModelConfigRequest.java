package com.wisebase.admin.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 模型配置新增/修改请求。
 *
 * <p>修改时 apiKey 留空表示「保持原值不变」；填写则覆盖（AES 加密后存储）。
 */
@Data
public class ModelConfigRequest {

    @NotBlank(message = "模型名称不能为空")
    private String modelName;

    @NotBlank(message = "供应商不能为空")
    private String provider;

    @NotNull(message = "优先级不能为空")
    @Min(value = 1, message = "优先级最小为 1")
    private Integer priority;

    @NotBlank(message = "API 地址不能为空")
    private String baseUrl;

    /** 新增必填，修改可选（留空保持原值） */
    private String apiKey;

    @Min(value = 1, message = "最大输出 Token 至少为 1")
    private Integer maxTokens = 4096;

    /** 1 启用 0 禁用，默认启用 */
    private Integer status = 1;
}
