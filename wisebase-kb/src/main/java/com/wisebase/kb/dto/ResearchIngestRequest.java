package com.wisebase.kb.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 研究素材入库请求（内部接口，供 wisebase-teach 调用）。
 */
@Data
public class ResearchIngestRequest {

    @NotNull(message = "kbId 不能为空")
    private Long kbId;

    /** 网页标题，作为文档名展示 */
    @NotBlank(message = "标题不能为空")
    @Size(max = 300, message = "标题最长 300 字符")
    private String title;

    /** 网页规范化 URL，入库后可溯源 */
    @NotBlank(message = "url 不能为空")
    @Size(max = 1024, message = "url 最长 1024 字符")
    private String url;

    /** 清洗后的正文文本（Markdown 友好），进入切片与索引管道 */
    @NotBlank(message = "正文不能为空")
    @Size(max = 200_000, message = "正文最长 200000 字符")
    private String content;
}
