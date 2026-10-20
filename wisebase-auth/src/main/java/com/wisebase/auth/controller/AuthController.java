package com.wisebase.auth.controller;

import com.wisebase.auth.dto.LoginRequest;
import com.wisebase.auth.dto.LoginResponse;
import com.wisebase.auth.dto.RegisterRequest;
import com.wisebase.auth.entity.User;
import com.wisebase.auth.service.AuthService;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.result.Result;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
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

    /** 注册（免登录） */
    @PostMapping("/register")
    public Result<LoginResponse> register(@Valid @RequestBody RegisterRequest request) {
        return Result.success("注册成功", authService.register(request));
    }

    /** 登录（免登录） */
    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return Result.success("登录成功", authService.login(request));
    }

    /** 当前登录用户信息（需登录） */
    @GetMapping("/me")
    public Result<User> me() {
        return Result.success(authService.getCurrentUser(UserContext.getUserId()));
    }

    /** 退出登录：JWT 无状态，服务端仅清理上下文，客户端丢弃 token 即可（后续可加 Redis 黑名单） */
    @PostMapping("/logout")
    public Result<Void> logout() {
        UserContext.clear();
        return Result.success();
    }
}
