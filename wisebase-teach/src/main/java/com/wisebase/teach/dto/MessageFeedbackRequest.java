package com.wisebase.teach.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 课中问答反馈请求 */
@Data
public class MessageFeedbackRequest {

    @NotNull(message = "feedback 不能为空")
    private Integer feedback;
}
