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
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    private final UserMapper userMapper;
    private final TenantMapper tenantMapper;
    private final JwtUtil jwtUtil;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    /**
     * 注册：默认创建/加入租户，密码 BCrypt 加密存储
     */
    @Transactional(rollbackFor = Exception.class)
    public LoginResponse register(RegisterRequest request) {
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
        userMapper.insert(user);

        log.info("[注册成功] userId={}, tenantId={}, username={}", user.getId(), tenantId, user.getUsername());
        return buildLoginResponse(user);
    }

    /**
     * 登录：校验密码并签发 JWT
     */
    public LoginResponse login(LoginRequest request) {
        Long tenantId = request.getTenantId() == null ? DEFAULT_TENANT_ID : request.getTenantId();

        Tenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null || tenant.getStatus() == null || tenant.getStatus() != 1) {
            throw new BusinessException(ErrorCode.TENANT_NOT_FOUND);
        }

        User user = userMapper.selectByTenantAndUsername(tenantId, request.getUsername());
        // 统一返回"用户名或密码错误"，避免暴露账号是否存在
        if (user == null || !passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new BusinessException(ErrorCode.USERNAME_OR_PASSWORD_ERROR);
        }

        log.info("[登录成功] userId={}, tenantId={}, username={}", user.getId(), tenantId, user.getUsername());
        return buildLoginResponse(user);
    }

    /**
     * 查询当前登录用户信息
     */
    public User getCurrentUser(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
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
