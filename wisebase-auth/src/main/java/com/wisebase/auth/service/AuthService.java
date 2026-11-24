package com.wisebase.auth.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.auth.dto.LoginRequest;
import com.wisebase.auth.dto.LoginResponse;
import com.wisebase.auth.dto.RegisterRequest;
import com.wisebase.auth.entity.Tenant;
import com.wisebase.auth.entity.User;
import com.wisebase.auth.mapper.TenantMapper;
import com.wisebase.auth.mapper.UserMapper;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.util.JwtUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 认证服务：注册 / 登录 / 用户信息
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    /** 默认租户 id：单租户模式下所有用户归属此租户（个人版） */
    private static final long DEFAULT_TENANT_ID = 1L;

    /** SEC-10：注册限流——免鉴权接口按 IP 限流，防止无限自建租户刷库 */
    private static final String REGISTER_LIMIT_KEY = "wisebase:auth:reg:";
    private static final int REGISTER_LIMIT_PER_HOUR = 10;

    /** SEC-11：登录失败锁定——账号+IP 维度计数，5 次失败锁 15 分钟 */
    private static final String LOGIN_FAIL_KEY = "wisebase:auth:lf:";
    private static final int LOGIN_FAIL_LIMIT = 5;
    private static final Duration LOGIN_LOCK_TTL = Duration.ofMinutes(15);

    private final UserMapper userMapper;
    private final TenantMapper tenantMapper;
    private final JwtUtil jwtUtil;
    private final StringRedisTemplate redisTemplate;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    /**
     * 注册：默认创建/加入租户，密码 BCrypt 加密存储
     */
    @Transactional(rollbackFor = Exception.class)
    public LoginResponse register(RegisterRequest request, String clientIp) {
        // SEC-10：注册限流（Redis 计数，1 小时窗口）；限流器故障时放行并告警，不阻断注册主链路
        try {
            String key = REGISTER_LIMIT_KEY + clientIp;
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redisTemplate.expire(key, Duration.ofHours(1));
            }
            if (count != null && count > REGISTER_LIMIT_PER_HOUR) {
                log.warn("[注册限流] ip={} 触发限流（第 {} 次尝试）", clientIp, count);
                throw new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED,
                        "注册过于频繁，请 1 小时后再试");
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[注册限流] 限流器不可用，本次放行 ip={}: {}", clientIp, e.getMessage());
        }
        validatePassword(request.getPassword());

        Long tenantId = resolveTenantId(request.getTenantName());

        User exist = userMapper.selectByTenantAndUsername(tenantId, request.getUsername());
        if (exist != null) {
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }

        User user = new User();
        user.setTenantId(tenantId);
        user.setUsername(request.getUsername());
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setNickname(request.getNickname() == null || request.getNickname().isBlank()
                ? request.getUsername() : request.getNickname());
        user.setRole("USER");
        user.setStatus(1);
        userMapper.insert(user);

        log.info("[注册成功] userId={}, tenantId={}, username={}", user.getId(), tenantId, user.getUsername());
        return buildLoginResponse(user);
    }

    /**
     * 登录：校验密码并签发 JWT
     */
    public LoginResponse login(LoginRequest request, String clientIp) {
        Long tenantId = request.getTenantId() == null ? DEFAULT_TENANT_ID : request.getTenantId();

        Tenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null || tenant.getStatus() == null || tenant.getStatus() != 1) {
            throw new BusinessException(ErrorCode.TENANT_NOT_FOUND);
        }

        // SEC-11：失败锁定检查（账号+IP 维度）；锁定文案不区分"账号不存在/密码错误"，
        // 不给攻击者额外探测信号；Redis 故障时放行，不影响正常登录
        String failKey = LOGIN_FAIL_KEY + tenantId + ":" + request.getUsername().trim() + ":" + clientIp;
        try {
            String fails = redisTemplate.opsForValue().get(failKey);
            if (fails != null && Integer.parseInt(fails) >= LOGIN_FAIL_LIMIT) {
                log.warn("[登录锁定] username={}, ip={} 已锁定（失败 {} 次）",
                        request.getUsername(), clientIp, fails);
                throw new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED,
                        "登录失败次数过多，请 15 分钟后再试");
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[登录锁定] 锁定器不可用，本次放行 ip={}: {}", clientIp, e.getMessage());
        }

        User user = userMapper.selectByTenantAndUsername(tenantId, request.getUsername());
        // 统一返回"用户名或密码错误"，避免暴露账号是否存在
        if (user == null || !passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            recordLoginFailure(failKey);
            throw new BusinessException(ErrorCode.USERNAME_OR_PASSWORD_ERROR);
        }
        // S4#44：密码校验通过后再判禁用，避免给攻击者提供"账号存在但被禁用"的探测信号
        if (user.getStatus() != null && user.getStatus() != 1) {
            throw new BusinessException(ErrorCode.USER_DISABLED);
        }
        try {
            redisTemplate.delete(failKey);
        } catch (Exception ignored) {
            // 登录成功后的计数清理失败无安全影响（TTL 会自动过期）
        }

        log.info("[登录成功] userId={}, tenantId={}, username={}", user.getId(), tenantId, user.getUsername());
        return buildLoginResponse(user);
    }

    /** SEC-10：密码策略——>=10 位（DTO 校验）且 UTF-8 字节 <=72（BCrypt 只取前 72 字节，超长会被静默截断）。package-private 以便单元测试 */
    void validatePassword(String password) {
        if (password != null && password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "密码长度不能超过 72 字节（中文每字占 3 字节）");
        }
    }

    /** SEC-11：记录一次登录失败（首次计数设置 TTL，锁定窗口自动解除） */
    private void recordLoginFailure(String failKey) {
        try {
            Long count = redisTemplate.opsForValue().increment(failKey);
            if (count != null && count == 1L) {
                redisTemplate.expire(failKey, LOGIN_LOCK_TTL);
            }
        } catch (Exception e) {
            log.warn("[登录锁定] 失败计数写入失败（放行）: {}", e.getMessage());
        }
    }

    /**
     * 查询当前登录用户信息
     */
    public User getCurrentUser(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // S4#44：已签发 token 的用户被禁用后，/me 立即拒绝，前端按登录失效处理
        if (user.getStatus() != null && user.getStatus() != 1) {
            throw new BusinessException(ErrorCode.USER_DISABLED);
        }
        user.setPassword(null);
        return user;
    }

    private LoginResponse buildLoginResponse(User user) {
        String token = jwtUtil.createToken(user.getId(), user.getTenantId(), user.getUsername(), user.getRole());
        LoginResponse response = new LoginResponse();
        response.setToken(token);
        response.setExpiresIn(TimeUnit.MILLISECONDS.toSeconds(jwtUtil.getRemainingMillis(token)));
        response.setUserId(user.getId());
        response.setTenantId(user.getTenantId());
        response.setUsername(user.getUsername());
        response.setNickname(user.getNickname());
        response.setRole(user.getRole());
        return response;
    }

    /**
     * 解析租户：名称为空则用默认租户；指定名称时**仅允许创建新租户**。
     *
     * <p>安全约束（W8 收尾 #22）：不允许「凭已知租户名直接注册加入已有租户」——
     * 否则任何人只要知道目标租户名即可加入，进而读取该租户全部 TENANT 可见知识库，
     * 多租户隔离被绕过。加入已有租户须走管理员邀请/审批（后续迭代），此处一律拒绝。
     */
    private Long resolveTenantId(String tenantName) {
        if (tenantName == null || tenantName.isBlank()) {
            ensureDefaultTenant();
            return DEFAULT_TENANT_ID;
        }
        Tenant existing = tenantMapper.selectOne(
                Wrappers.<Tenant>lambdaQuery().eq(Tenant::getName, tenantName).last("LIMIT 1"));
        if (existing != null) {
            // 已存在的租户拒绝直接加入，避免越权进入他人租户
            throw new BusinessException(ErrorCode.TENANT_JOIN_FORBIDDEN);
        }
        Tenant tenant = new Tenant();
        tenant.setName(tenantName);
        tenant.setQuotaStorage(1073741824L);
        tenant.setQuotaToken(1000000L);
        tenant.setUsedToken(0L);
        tenant.setStatus(1);
        tenantMapper.insert(tenant);
        return tenant.getId();
    }

    /** 保证默认租户存在（首次启动无租户时自动兜底，避免注册失败） */
    private void ensureDefaultTenant() {
        if (tenantMapper.selectById(DEFAULT_TENANT_ID) == null) {
            Tenant tenant = new Tenant();
            tenant.setId(DEFAULT_TENANT_ID);
            tenant.setName("个人版租户");
            tenant.setQuotaStorage(1073741824L);
            tenant.setQuotaToken(1000000L);
            tenant.setUsedToken(0L);
            tenant.setStatus(1);
            tenantMapper.insert(tenant);
        }
    }
}
