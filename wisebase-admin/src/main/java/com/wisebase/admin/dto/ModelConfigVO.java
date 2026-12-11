package com.wisebase.admin.dto;

import lombok.Data;

import java.time.LocalDateTime;

/** 模型配置视图：API Key 永不回显，仅返回是否已配置 */
@Data
public class ModelConfigVO {
    private Long id;
    private String modelName;
    private String provider;
    private Integer priority;
    private String baseUrl;
    private Integer maxTokens;
    private Integer status;
    /** api_key 是否已配置（不回显明文/密文） */
    private Boolean apiKeyConfigured;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
