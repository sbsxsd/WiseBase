package com.wisebase.teach.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 沉淀补充章节请求：把一条课中问答沉淀为文档末尾的补充章节 */
@Data
public class SupplementRequest {

    /** 要沉淀的 ASSISTANT 消息 ID */
    @NotNull(message = "messageId 不能为空")
    private Long messageId;
}
