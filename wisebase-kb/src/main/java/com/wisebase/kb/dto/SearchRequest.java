package com.wisebase.kb.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 混合检索请求
 */
@Data
public class SearchRequest {

    @NotNull(message = "kbId 不能为空")
    private Long kbId;

    @NotBlank(message = "检索内容不能为空")
    @Size(max = 512, message = "检索内容最长 512 字")
    private String query;

    /** 返回条数，缺省 5，范围 1~20 */
    private Integer topK;

    public int topK() {
        if (topK == null) {
            return 5;
        }
        return Math.max(1, Math.min(topK, 20));
    }
}
