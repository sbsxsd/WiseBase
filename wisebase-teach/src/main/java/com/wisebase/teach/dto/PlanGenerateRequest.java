package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/**
 * 批量生成路线课时请求（P2）。
 */
@Data
public class PlanGenerateRequest {

    /** 指定生成的课时 ID；为空表示全部未生成课时 */
    private List<Long> itemIds;
}
