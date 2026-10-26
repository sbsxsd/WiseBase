package com.wisebase.kb.dto;

import com.wisebase.kb.enums.SliceStrategyType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建知识库请求
 */
@Data
public class KnowledgeBaseCreateRequest {

    @NotBlank(message = "知识库名称不能为空")
    @Size(max = 64, message = "知识库名称不能超过 64 个字符")
    private String name;

    @Size(max = 512, message = "描述不能超过 512 个字符")
    private String description;

    /** 切片策略，默认 RECURSIVE */
    private SliceStrategyType sliceStrategy = SliceStrategyType.RECURSIVE;

    /** 切片长度（字符） */
    @Min(value = 100, message = "切片长度不能小于 100")
    @Max(value = 2000, message = "切片长度不能超过 2000")
    private Integer sliceSize = 512;

    /** 重叠长度（字符），需小于切片长度 */
    @Min(value = 0, message = "重叠长度不能为负数")
    @Max(value = 500, message = "重叠长度不能超过 500")
    private Integer sliceOverlap = 64;

    /**
     * 可见性：PRIVATE（仅创建者）/ TENANT（租户内可读，仅创建者或 ADMIN 可改删）。
     * PUBLIC（跨租户公开）当前版本不支持——检索链路按 tenant_id 硬隔离，
     * 放开会破坏多租户三层隔离，见设计文档技术债清单。
     */
    @Pattern(regexp = "PRIVATE|TENANT", message = "可见性只能是 PRIVATE 或 TENANT")
    private String visibility = "PRIVATE";
}
