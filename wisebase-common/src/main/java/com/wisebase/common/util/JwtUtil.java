package com.wisebase.common.util;

import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 工具：签发与解析登录凭证。
 *
 * <p>采用 HS256 对称加密；密钥由配置文件注入（至少 32 字节）。
 */
@Slf4j
public class JwtUtil {

    private static final String CLAIM_USER_ID = "userId";
    private static final String CLAIM_TENANT_ID = "tenantId";
    private static final String CLAIM_USERNAME = "username";
    private static final String CLAIM_ROLE = "role";

    private final SecretKey secretKey;

    /** Token 有效期（毫秒） */
    private final long expireMillis;

    public JwtUtil(String secret, long expireMillis) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("JWT 密钥长度不得少于 32 字节");
        }
        this.secretKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expireMillis = expireMillis;
    }

    /**
     * 签发 Token
     */
    public String createToken(Long userId, Long tenantId, String username, String role) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + expireMillis);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim(CLAIM_USER_ID, userId)
                .claim(CLAIM_TENANT_ID, tenantId)
                .claim(CLAIM_USERNAME, username)
                .claim(CLAIM_ROLE, role)
                .issuedAt(now)
                .expiration(expiry)
                .signWith(secretKey)
                .compact();
    }

    /**
     * 解析 Token 为登录用户信息
     *
     * @throws BusinessException Token 无效或已过期
     */
    public UserContext.LoginUser parseToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            return new UserContext.LoginUser(
                    claims.get(CLAIM_USER_ID, Number.class).longValue(),
                    claims.get(CLAIM_TENANT_ID, Number.class).longValue(),
                    claims.get(CLAIM_USERNAME, String.class),
                    claims.get(CLAIM_ROLE, String.class)
            );
        } catch (ExpiredJwtException e) {
            throw new BusinessException(ErrorCode.TOKEN_EXPIRED);
        } catch (Exception e) {
            log.warn("[JWT解析失败] {}", e.getMessage());
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
    }

    /** 获取 Token 剩余有效毫秒数，用于前端续期提示与登出黑名单 TTL */
    public long getRemainingMillis(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(secretKey).build()
                    .parseSignedClaims(token).getPayload();
            return claims.getExpiration().getTime() - System.currentTimeMillis();
        } catch (Exception e) {
            return 0L;
        }
    }

    /**
     * 解析 Token 的过期时间戳（毫秒），仅用于登出黑名单按剩余有效期设置 TTL。
     * 与 {@link #getRemainingMillis(String)} 的区别：本方法可区分「签名合法」与「已过期」，
     * 由调用方保证传入的 token 已通过 parseToken 校验。
     */
    public long getExpirationMillis(String token) {
        Claims claims = Jwts.parser().verifyWith(secretKey).build()
                .parseSignedClaims(token).getPayload();
        return claims.getExpiration().getTime();
    }
}
