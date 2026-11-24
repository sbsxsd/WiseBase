package com.wisebase.auth.controller;

import com.wisebase.auth.dto.LoginRequest;
import com.wisebase.auth.dto.LoginResponse;
import com.wisebase.auth.dto.RegisterRequest;
import com.wisebase.auth.entity.User;
import com.wisebase.auth.service.AuthService;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.result.Result;
import com.wisebase.common.web.AuthInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证接口
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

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
     * 退出登录：清除 HttpOnly Cookie；JWT 无状态、服务端暂不加黑名单（后续可加）。
     * Authorization 头方式调用时客户端自行丢弃 token。
     */
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletResponse response) {
        UserContext.clear();
        response.addHeader("Set-Cookie", AuthInterceptor.TOKEN_COOKIE
                + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax" + (cookieSecure ? "; Secure" : ""));
        return Result.success();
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
