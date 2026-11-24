package com.wisebase.teach.dto;

import lombok.Data;

/** 启动全文生成 */
@Data
public class GenerateLessonRequest {

    /** 服务端会按配置上限截断 */
    private Long tokenBudget;
    private String idempotencyKey;
}
