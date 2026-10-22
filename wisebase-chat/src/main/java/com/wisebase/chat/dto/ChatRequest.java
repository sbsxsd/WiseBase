package com.wisebase.chat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 提问请求
 */
@Data
public class ChatRequest {

    @NotBlank(message = "问题不能为空")
    @Size(max = 1000, message = "问题最长 1000 字")
    private String question;
}
