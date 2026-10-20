package com.wisebase.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录响应
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoginResponse {

    private String token;

    /** 有效期（秒） */
    private long expiresIn;

    private Long userId;

    private Long tenantId;

    private String username;

    private String nickname;

    private String role;
}
