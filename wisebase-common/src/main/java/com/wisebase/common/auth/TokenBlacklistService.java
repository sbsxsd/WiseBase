package com.wisebase.common.auth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * JWT 登出黑名单（W8 收尾）：登出时按 token 摘要写入 Redis，
 * 鉴权拦截器校验命中即拒绝——解决「JWT 无状态、登出后 token 仍有效直到自然过期」的问题。
 *
 * <p>key 用 token 的 SHA-256 摘要而非原文：避免超长 token 撑大 Redis key，
 * 也避免 token 明文落进 Redis 持久化/主从同步链路。
 * TTL 与 token 剩余有效期对齐，token 自然过期后黑名单 key 自动清理，不无限膨胀。
 *
 * <p>可用性优先（与 S4#39 登录锁定器同一策略）：Redis 故障时<b>放行</b>并告警，
 * 不阻断正常请求主链路——黑名单失效窗口内旧 token 可用，属于可接受的降级，
 * 不应把全部已登录用户挡在门外。
 */
@Slf4j
public class TokenBlacklistService {

    private static final String KEY_PREFIX = "wisebase:auth:bl:";

    private final StringRedisTemplate redisTemplate;

    public TokenBlacklistService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /** 登出：将 token 加入黑名单，TTL 取其剩余有效期（过期后 key 自动消失） */
    public void revoke(String token, Duration remainingTtl) {
        try {
            redisTemplate.opsForValue().set(KEY_PREFIX + sha256(token), "1", remainingTtl);
        } catch (Exception e) {
            // 与登录锁定器一致：黑名单写入失败只告警不抛出，避免 Redis 故障导致无法登出
            log.warn("[JWT黑名单] 登出写入失败（token 仍有效至自然过期）: {}", e.getMessage());
        }
    }

    /** 鉴权时校验：命中黑名单返回 true；Redis 故障返回 false（放行，可用性优先） */
    public boolean isRevoked(String token) {
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(KEY_PREFIX + sha256(token)));
        } catch (Exception e) {
            log.warn("[JWT黑名单] 校验失败（放行）: {}", e.getMessage());
            return false;
        }
    }

    private static String sha256(String token) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
