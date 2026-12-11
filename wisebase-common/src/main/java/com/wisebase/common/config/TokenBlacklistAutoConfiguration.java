package com.wisebase.common.config;

import com.wisebase.common.auth.TokenBlacklistService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * JWT 黑名单自动装配：有 spring-data-redis 依赖时装配 {@link TokenBlacklistService}。
 *
 * <p>未引入 Redis 的模块（@ConditionalOnClass 保证不触发类加载）不装配该 Bean，
 * {@link WebAuthAutoConfiguration} 会以 null 注入 {@code AuthInterceptor}，
 * 拦截器自动降级为无黑名单模式（登出仅清 Cookie，行为与升级前一致）。
 */
@Slf4j
@AutoConfiguration
@ConditionalOnClass(StringRedisTemplate.class)
public class TokenBlacklistAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public TokenBlacklistService tokenBlacklistService(StringRedisTemplate redisTemplate) {
        log.info("[WiseBase] JWT 登出黑名单已启用（Redis）");
        return new TokenBlacklistService(redisTemplate);
    }
}
