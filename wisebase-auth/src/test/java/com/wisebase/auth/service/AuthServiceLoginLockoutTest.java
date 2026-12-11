package com.wisebase.auth.service;

import com.wisebase.auth.dto.LoginRequest;
import com.wisebase.auth.entity.Tenant;
import com.wisebase.auth.entity.User;
import com.wisebase.auth.mapper.TenantMapper;
import com.wisebase.auth.mapper.UserMapper;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.util.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SEC-11 登录失败锁定回归：5 次失败锁 15 分钟（账号+IP 维度）、
 * 成功清零、Redis 故障放行（可用性优先）。
 */
class AuthServiceLoginLockoutTest {

    private static final String FAIL_KEY = "wisebase:auth:lf:1:alice:127.0.0.1";

    private UserMapper userMapper;
    private TenantMapper tenantMapper;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private AuthService authService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        userMapper = Mockito.mock(UserMapper.class);
        tenantMapper = Mockito.mock(TenantMapper.class);
        JwtUtil jwtUtil = Mockito.mock(JwtUtil.class);
        redisTemplate = Mockito.mock(StringRedisTemplate.class);
        valueOps = Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        Tenant tenant = new Tenant();
        tenant.setId(1L);
        tenant.setStatus(1);
        when(tenantMapper.selectById(1L)).thenReturn(tenant);

        authService = new AuthService(userMapper, tenantMapper, jwtUtil, redisTemplate);
    }

    private LoginRequest loginRequest() {
        LoginRequest request = new LoginRequest();
        request.setUsername("alice");
        request.setPassword("whatever");
        return request;
    }

    @Test
    void lockedAccountRejectedBeforeUserLookup() {
        // 已达 5 次失败：直接锁定，且不再查询用户（不给探测信号）
        when(valueOps.get(FAIL_KEY)).thenReturn("5");

        BusinessException e = assertThrows(BusinessException.class,
                () -> authService.login(loginRequest(), "127.0.0.1"));

        assertEquals(ErrorCode.RATE_LIMIT_EXCEEDED.getCode(), e.getCode());
        verify(userMapper, never()).selectByTenantAndUsername(any(), any());
    }

    @Test
    void failureUnderLimitRecordsCountAndRejects() {
        // 未达阈值 + 密码错误：计一次失败并返回统一文案
        when(valueOps.get(FAIL_KEY)).thenReturn("3");
        when(userMapper.selectByTenantAndUsername(1L, "alice")).thenReturn(null);

        BusinessException e = assertThrows(BusinessException.class,
                () -> authService.login(loginRequest(), "127.0.0.1"));

        assertEquals(ErrorCode.USERNAME_OR_PASSWORD_ERROR.getCode(), e.getCode());
        verify(valueOps).increment(FAIL_KEY);
    }

    @Test
    void successfulLoginClearsFailureCount() {
        // 登录成功：失败计数被清除
        when(valueOps.get(FAIL_KEY)).thenReturn("2");
        User user = new User();
        user.setId(9L);
        user.setTenantId(1L);
        user.setUsername("alice");
        user.setPassword(new BCryptPasswordEncoder().encode("right-pass"));
        user.setRole("USER");
        user.setStatus(1);
        when(userMapper.selectByTenantAndUsername(1L, "alice")).thenReturn(user);

        authService.login(loginRequest("right-pass"), "127.0.0.1");

        verify(redisTemplate).delete(FAIL_KEY);
    }

    @Test
    void redisFailureFallsBackToOpenMode() {
        // Redis 故障：锁定检查放行，继续走密码校验（可用性优先）
        when(valueOps.get(FAIL_KEY)).thenThrow(new IllegalStateException("redis down"));
        when(userMapper.selectByTenantAndUsername(1L, "alice")).thenReturn(null);

        BusinessException e = assertThrows(BusinessException.class,
                () -> authService.login(loginRequest(), "127.0.0.1"));

        // 放行后的结果是正常的密码错误，而非限流错误——证明锁定器降级未阻断主链路
        assertEquals(ErrorCode.USERNAME_OR_PASSWORD_ERROR.getCode(), e.getCode());
    }

    private LoginRequest loginRequest(String password) {
        LoginRequest request = new LoginRequest();
        request.setUsername("alice");
        request.setPassword(password);
        return request;
    }
}
