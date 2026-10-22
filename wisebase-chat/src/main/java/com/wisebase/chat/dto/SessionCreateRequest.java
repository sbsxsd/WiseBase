package com.wisebase.chat.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 创建会话请求
 */
@Data
public class SessionCreateRequest {

    @NotNull(message = "kbId 不能为空")
    private Long kbId;
}
