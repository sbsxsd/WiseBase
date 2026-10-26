package com.wisebase.kb.dto;

import com.wisebase.kb.enums.SliceStrategyType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 更新知识库请求。
 *
 * <p>说明：切片参数变更只影响后续上传的文档（历史文档需触发重建索引才会生效，
 * 见项目设计文档 M2 的"重建索引"能力）。
 */
@Data
public class KnowledgeBaseUpdateRequest {

    @NotBlank(message = "知识库名称不能为空")
    @Size(max = 64, message = "知识库名称不能超过 64 个字符")
    private String name;

    @Size(max = 512, message = "描述不能超过 512 个字符")
    private String description;

    private SliceStrategyType sliceStrategy;

    @Min(value = 100, message = "切片长度不能小于 100")
    @Max(value = 2000, message = "切片长度不能超过 2000")
    private Integer sliceSize;

    @Min(value = 0, message = "重叠长度不能为负数")
    @Max(value = 500, message = "重叠长度不能超过 500")
    private Integer sliceOverlap;

    /** 可见性：PRIVATE（仅创建者）/ TENANT（租户内可读） */
    @Pattern(regexp = "PRIVATE|TENANT", message = "可见性只能是 PRIVATE 或 TENANT")
    private String visibility;
}
