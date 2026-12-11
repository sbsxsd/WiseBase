package com.wisebase.common.config;

import com.wisebase.common.lock.RedisLock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 分布式锁自动装配：有 spring-data-redis 依赖时装配 {@link RedisLock}。
 *
 * <p>未引入 Redis 的模块（@ConditionalOnClass 保证不触发类加载）不装配该 Bean，
 * 需要加锁的定时任务由调用方自行按需处理（当前仅 wisebase-kb 使用）。
 */
@AutoConfiguration
@ConditionalOnClass(StringRedisTemplate.class)
public class RedisLockAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public RedisLock redisLock(StringRedisTemplate redisTemplate) {
        return new RedisLock(redisTemplate);
    }
}
