package com.wisebase.admin.dto;

import lombok.Data;

/** 按模型用量（chat 与 teach 合并后） */
@Data
public class ModelUsageVO {
    private String model;
    /** chat 调用次数 */
    private long chatCalls;
    /** teach 调用次数 */
    private long teachCalls;
    /** 总 token 数 */
    private long tokens;
}
