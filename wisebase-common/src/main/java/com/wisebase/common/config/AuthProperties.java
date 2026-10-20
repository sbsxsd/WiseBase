package com.wisebase.common.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT 与鉴权相关配置
 *
 * <pre>
 * wisebase:
 *   auth:
 *     enabled: true
 *     secret: wisebase-jwt-secret-key-please-change-32bytes-min
 *     expire-minutes: 720
 *     exclude-paths:
 *       - /api/auth/login
 *       - /api/auth/register
 *       - /actuator/**
 * </pre>
 */
@Data
@ConfigurationProperties(prefix = "wisebase.auth")
public class AuthProperties {

    /** 是否启用登录鉴权拦截器 */
    private boolean enabled = true;

    /** JWT 签名密钥，长度必须 >= 32 字节 */
    private String secret = "wisebase-default-jwt-secret-key-change-me-in-prod";

    /** Token 有效期（分钟），默认 12 小时 */
    private long expireMinutes = 720;

    /** 免鉴权路径（Ant 风格） */
    private String[] excludePaths = new String[]{
            "/api/auth/login",
            "/api/auth/register",
            "/error",
            "/actuator/**",
            "/doc.html",
            "/webjars/**",
            "/v3/api-docs/**"
    };
}
