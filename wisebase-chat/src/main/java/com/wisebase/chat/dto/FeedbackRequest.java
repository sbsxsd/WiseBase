package com.wisebase.chat.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 消息反馈请求：1 赞 / -1 踩（检索调优 badcase 数据源）
 */
@Data
public class FeedbackRequest {

    @NotNull(message = "feedback 不能为空")
    private Integer feedback;
}
