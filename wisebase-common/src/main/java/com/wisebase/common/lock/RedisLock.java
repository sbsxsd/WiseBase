package com.wisebase.common.lock;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 轻量分布式锁（Redis 实现）：用于多副本部署下定时任务互斥。
 *
 * <p>不引入 Redisson：本项目只需「抢锁 + 到期自动释放」，用 Redis 原语即可，
 * 避免为一个场景引入整套锁框架与额外的连接/线程开销。
 *
 * <p>加锁：{@code SET key token NX EX ttl}，token 随机 UUID 标识持有者；
 * 释放：Lua 脚本「GET 比对 token 相同才 DEL」——防止任务执行超过 TTL 后锁被他人持有，
 * 原持有者醒来误删别人的锁。
 *
 * <p>可用性优先（与 JWT 黑名单/登录锁定器同一策略）：Redis 故障时返回
 * {@link #DEGRADED} <b>放行</b>并告警，避免中间件故障导致后台巡检全面停摆；
 * 代价是故障窗口内多副本可能重复执行一轮，两个任务本身都是幂等的（CAS/upsert）。
 */
@Slf4j
public class RedisLock {

    /**
     * 降级放行标记：Redis 不可用时 {@link #tryLock} 返回该值。
     * 调用方无需区分（非 null 即视为「可执行」），{@link #unlock} 对其执行空操作。
     */
    public static final String DEGRADED = "";

    private static final RedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisLock(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 尝试获取锁（不阻塞）。
     *
     * @param key 锁 key，建议 {@code wisebase:lock:<模块>:<任务>}
     * @param ttl 锁自动过期时间，需略大于任务最坏耗时
     * @return 持有者 token（释放时回传）；<b>null</b> 表示已被其他实例持有；
     *         {@link #DEGRADED} 表示 Redis 故障、降级为无锁执行
     */
    public String tryLock(String key, Duration ttl) {
        String token = UUID.randomUUID().toString();
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(key, token, ttl);
            return Boolean.TRUE.equals(acquired) ? token : null;
        } catch (Exception e) {
            log.warn("[分布式锁] 获取失败，降级为无锁执行 key={}: {}", key, e.getMessage());
            return DEGRADED;
        }
    }

    /**
     * 释放锁：仅当 key 上的 token 仍是自己时才删除。
     * 释放失败只告警——锁会在 TTL 到期后自动消失，不会永久驻留。
     */
    public void unlock(String key, String token) {
        if (token == null || token.isEmpty()) {
            return;
        }
        try {
            redisTemplate.execute(UNLOCK_SCRIPT, List.of(key), token);
        } catch (Exception e) {
            log.warn("[分布式锁] 释放失败，等待 TTL 自动过期 key={}: {}", key, e.getMessage());
        }
    }
}
