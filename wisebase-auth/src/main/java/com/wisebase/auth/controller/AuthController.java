package com.wisebase.auth.controller;

import com.wisebase.auth.dto.LoginRequest;
import com.wisebase.auth.dto.LoginResponse;
import com.wisebase.auth.dto.RegisterRequest;
import com.wisebase.auth.entity.User;
import com.wisebase.auth.service.AuthService;
import com.wisebase.common.auth.TokenBlacklistService;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.result.Result;
import com.wisebase.common.util.JwtUtil;
import com.wisebase.common.web.AuthInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * 认证接口
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    /** JWT 登出黑名单（W8 收尾）：未引入 Redis 的部署下该 Bean 不存在，注入 null 降级 */
    private final ObjectProvider<TokenBlacklistService> tokenBlacklistProvider;
    private final ObjectProvider<JwtUtil> jwtUtilProvider;

    /** Q-01：HttpOnly Cookie 的 Secure 属性（生产 https 环境置 true；本地 http 开发默认关闭） */
    @Value("${wisebase.auth.cookie-secure:false}")
    private boolean cookieSecure;

    /** 注册（免登录） */
    @PostMapping("/register")
    public Result<LoginResponse> register(@Valid @RequestBody RegisterRequest request,
                                          HttpServletRequest httpRequest, HttpServletResponse response) {
        LoginResponse resp = authService.register(request, clientIp(httpRequest));
        setAuthCookie(response, resp.getToken(), resp.getExpiresIn());
        return Result.success("注册成功", resp);
    }

    /** 登录（免登录） */
    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest request,
                                       HttpServletRequest httpRequest, HttpServletResponse response) {
        LoginResponse resp = authService.login(request, clientIp(httpRequest));
        setAuthCookie(response, resp.getToken(), resp.getExpiresIn());
        return Result.success("登录成功", resp);
    }

    /** 当前登录用户信息（需登录） */
    @GetMapping("/me")
    public Result<User> me() {
        return Result.success(authService.getCurrentUser(UserContext.getUserId()));
    }

    /**
     * 退出登录：清除 HttpOnly Cookie，并将当前 token 加入黑名单（W8 收尾）。
     *
     * <p>黑名单按 token SHA-256 摘要写入 Redis，TTL 与 token 剩余有效期对齐——
     * 签名合法但已登出的 token 在所有服务共用的 {@link AuthInterceptor} 处被拒绝，
     * 解决「JWT 无状态、登出后 token 仍有效至自然过期」的问题。
     * Authorization 头方式调用时同样生效（客户端丢弃 token + 服务端拉黑双保险）。
     *
     * <p>未启用黑名单（无 Redis）的部署下仅清 Cookie，行为与升级前一致。
     */
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        revokeToken(request);
        UserContext.clear();
        response.addHeader("Set-Cookie", AuthInterceptor.TOKEN_COOKIE
                + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax" + (cookieSecure ? "; Secure" : ""));
        return Result.success();
    }

    /** 登出主链路：把当前请求携带的 token 拉黑；Redis 故障已在 service 层降级，不阻断登出 */
    private void revokeToken(HttpServletRequest request) {
        TokenBlacklistService blacklist = tokenBlacklistProvider.getIfAvailable();
        JwtUtil jwtUtil = jwtUtilProvider.getIfAvailable();
        if (blacklist == null || jwtUtil == null) {
            return;
        }
        String token = resolveToken(request);
        if (token == null || token.isBlank()) {
            return;
        }
        try {
            long remainingMillis = jwtUtil.getExpirationMillis(token) - System.currentTimeMillis();
            blacklist.revoke(token, Duration.ofMillis(Math.max(1, remainingMillis)));
        } catch (Exception e) {
            // token 解析失败（含已过期）无法定 TTL：登出接口本来就不改写鉴权结果，静默放行
            log.debug("[登出] token 未纳入黑名单: {}", e.getMessage());
        }
    }

    /** 与 {@link AuthInterceptor#resolveToken} 同序：Authorization 头优先，回退 HttpOnly Cookie */
    private String resolveToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7).trim();
        }
        jakarta.servlet.http.Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (jakarta.servlet.http.Cookie cookie : cookies) {
                if (AuthInterceptor.TOKEN_COOKIE.equals(cookie.getName())
                        && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    /**
     * Q-01：签发 HttpOnly Cookie——XSS 即便执行也无法读取凭据外带；
     * SameSite=Lax 抑制跨站携带（JSON POST 无表单跨站风险，配合 Lax 已够）。
     * Max-Age 与 JWT 剩余有效期一致，前端不再持久化 token。
     */
    private void setAuthCookie(HttpServletResponse response, String token, Long expiresIn) {
        response.addHeader("Set-Cookie", AuthInterceptor.TOKEN_COOKIE + "=" + token
                + "; Path=/; Max-Age=" + (expiresIn == null ? 0 : Math.max(0, expiresIn))
                + "; HttpOnly; SameSite=Lax" + (cookieSecure ? "; Secure" : ""));
    }

    /** 客户端 IP：优先 X-Forwarded-For 首段（反代场景），否则取直连地址（SEC-10/11 限流维度） */
    private String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(xff)) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
