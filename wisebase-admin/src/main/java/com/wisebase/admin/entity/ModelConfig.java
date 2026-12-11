package com.wisebase.admin.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 模型配置表实体（主备降级顺序）。
 *
 * <p>表无逻辑删除列：配置项通过 status 启停管理，删除为物理删除。
 */
@Data
@TableName("model_config")
public class ModelConfig {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 模型名称 */
    private String modelName;

    /** 供应商：DEEPSEEK/GLM/QWEN */
    private String provider;

    /** 降级顺序，越小越优先 */
    private Integer priority;

    /** API 地址 */
    private String baseUrl;

    /** API Key（AES 加密存储，永不回显明文） */
    private String apiKey;

    /** 最大输出 Token */
    private Integer maxTokens;

    /** 1 启用 0 禁用 */
    private Integer status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
