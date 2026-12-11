package com.wisebase.common.lock;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分布式锁集成测试：验证 Redis 原语语义，而不是 mock 行为。
 *
 * <p>覆盖：互斥（同一时刻只有一个持有者）、Lua 释放校验（不误删他人锁）、
 * TTL 到期自动释放、Redis 不可用时降级放行。
 */
@Testcontainers(disabledWithoutDocker = true)
class RedisLockIT {

    @Container
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private static LettuceConnectionFactory factory;
    private static RedisLock redisLock;

    @BeforeAll
    static void setUp() {
        factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        StringRedisTemplate template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        redisLock = new RedisLock(template);
    }

    @AfterAll
    static void tearDown() {
        if (factory != null) {
            factory.destroy();
        }
    }

    @Test
    void sameKeyCanOnlyBeHeldOnce() {
        String key = "wisebase:it:lock:exclusive";
        String first = redisLock.tryLock(key, Duration.ofSeconds(30));
        String second = redisLock.tryLock(key, Duration.ofSeconds(30));

        assertNotNull(first, "首次应抢锁成功");
        assertNull(second, "同一把锁不应被第二个实例抢到");

        redisLock.unlock(key, first);
    }

    @Test
    void unlockByNonOwnerKeepsLock() {
        String key = "wisebase:it:lock:ownership";
        String owner = redisLock.tryLock(key, Duration.ofSeconds(30));
        assertNotNull(owner);

        // 模拟「任务超时后锁已易主，原持有者醒来释放」：非持有者 token 不得删除锁
        redisLock.unlock(key, "another-owner-token");
        assertNull(redisLock.tryLock(key, Duration.ofSeconds(30)), "锁仍应被原持有者占用");

        redisLock.unlock(key, owner);
        assertNotNull(redisLock.tryLock(key, Duration.ofSeconds(30)), "原持有者释放后可重新获取");
    }

    @Test
    void lockExpiresAfterTtl() throws InterruptedException {
        String key = "wisebase:it:lock:ttl";
        String first = redisLock.tryLock(key, Duration.ofMillis(300));
        assertNotNull(first);

        Thread.sleep(900);

        assertNotNull(redisLock.tryLock(key, Duration.ofSeconds(30)), "TTL 到期后锁应自动释放");
    }

    @Test
    void degradesToUnlockedWhenRedisUnavailable() {
        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofMillis(300))
                .clientOptions(ClientOptions.builder()
                        .socketOptions(SocketOptions.builder()
                                .connectTimeout(Duration.ofMillis(300)).build())
                        .build())
                .build();
        // 指向本机未监听端口，模拟 Redis 故障
        LettuceConnectionFactory broken = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", 1), clientConfig);
        broken.afterPropertiesSet();
        try {
            StringRedisTemplate template = new StringRedisTemplate(broken);
            template.afterPropertiesSet();
            RedisLock degraded = new RedisLock(template);

            String token = degraded.tryLock("wisebase:it:lock:degraded", Duration.ofSeconds(30));

            assertEquals(RedisLock.DEGRADED, token, "Redis 故障时应降级为无锁执行");
            // 降级令牌释放应为空操作，不抛异常
            degraded.unlock("wisebase:it:lock:degraded", token);
        } finally {
            broken.destroy();
        }
    }

    @Test
    void unlockAfterExpiryDoesNotDeleteNewOwnerLock() throws InterruptedException {
        String key = "wisebase:it:lock:stale-owner";
        String staleOwner = redisLock.tryLock(key, Duration.ofMillis(200));
        assertNotNull(staleOwner);

        Thread.sleep(600);
        String newOwner = redisLock.tryLock(key, Duration.ofSeconds(30));
        assertNotNull(newOwner, "锁过期后新实例应能获取");

        // 原持有者此时才释放：Lua 比对不通过，不能删掉新持有者的锁
        redisLock.unlock(key, staleOwner);
        assertNull(redisLock.tryLock(key, Duration.ofSeconds(30)), "新持有者的锁不应被误删");

        redisLock.unlock(key, newOwner);
        assertTrue(Boolean.TRUE, "清理完成");
    }
}
