package com.wisebase.common.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.common.auth.TokenBlacklistService;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.Result;
import com.wisebase.common.util.JwtUtil;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.Arrays;

/**
 * 登录鉴权拦截器：校验 JWT 并写入 {@link UserContext}。
 *
 * <p>由各服务的 WebMvcConfig 按需注册，并配置放行路径（登录、注册、健康检查等）。
 * 这里不依赖 Spring Security，保持轻量，便于单体阶段快速跑通。
 */
@Slf4j
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private static final String HEADER_AUTHORIZATION = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /**
     * JWT Cookie 名（Q-01）：登录/注册时由 auth 服务以 HttpOnly + SameSite=Lax 签发，
     * 浏览器主链路凭据存 Cookie 不落 localStorage，XSS 无法窃取外带。
     * Authorization 头仍然优先（MCP 工具、E2E 脚本等非浏览器调用方继续可用）。
     */
    public static final String TOKEN_COOKIE = "wisebase_token";

    private final JwtUtil jwtUtil;

    /**
     * JWT 登出黑名单（W8 收尾），可为 null——未引入 Redis 的模块降级为无黑名单模式，
     * 行为与升级前一致（登出仅清 Cookie，token 到自然过期为止）。
     */
    private final TokenBlacklistService tokenBlacklist;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        // 预检请求直接放行
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }

        String token = resolveToken(request);
        if (token == null || token.isBlank()) {
            writeUnauthorized(response, ErrorCode.UNAUTHORIZED);
            return false;
        }

        try {
            UserContext.LoginUser loginUser = jwtUtil.parseToken(token);
            // W8 收尾：登出黑名单校验——签名合法但已登出的 token 在此拒绝
            if (tokenBlacklist != null && tokenBlacklist.isRevoked(token)) {
                writeUnauthorized(response, ErrorCode.TOKEN_INVALID);
                return false;
            }
            UserContext.set(loginUser);
        } catch (BusinessException e) {
            writeUnauthorized(response, ErrorCode.TOKEN_INVALID);
            return false;
        }

        // W8 RBAC：接口级角色校验（方法上的注解优先于类上的）
        if (handler instanceof HandlerMethod handlerMethod) {
            RequireRole requireRole = handlerMethod.getMethodAnnotation(RequireRole.class);
            if (requireRole == null) {
                requireRole = handlerMethod.getBeanType().getAnnotation(RequireRole.class);
            }
            if (requireRole != null && !roleMatches(requireRole.value())) {
                log.warn("[鉴权] 角色不足 user={}, role={}, 需要={}",
                        UserContext.getUsername(), UserContext.get() == null ? null : UserContext.get().role(),
                        Arrays.toString(requireRole.value()));
                writeUnauthorized(response, ErrorCode.FORBIDDEN);
                return false;
            }
        }
        return true;
    }

    /** 当前登录角色是否命中允许列表（不区分大小写） */
    private boolean roleMatches(String[] allowed) {
        UserContext.LoginUser user = UserContext.get();
        if (user == null || user.role() == null) {
            return false;
        }
        return Arrays.stream(allowed)
                .anyMatch(r -> r.equalsIgnoreCase(user.role()));
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        // 线程复用前必须清理，否则会造成用户信息串号
        UserContext.clear();
    }

    private String resolveToken(HttpServletRequest request) {
        String header = request.getHeader(HEADER_AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            return header.substring(BEARER_PREFIX.length()).trim();
        }
        // S4#39：不再回退 ?token= URL 参数——JWT 进入访问日志/Referer/代理日志属于信息泄露
        // Q-01：浏览器链路回退 HttpOnly Cookie（fetch 同源请求自动携带）
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (TOKEN_COOKIE.equals(cookie.getName())
                        && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    private void writeUnauthorized(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        // FORBIDDEN 是“已登录但角色不足”，HTTP 状态应为 403；否则前端会把权限问题误判成登录过期而跳登录页
        response.setStatus(errorCode == ErrorCode.FORBIDDEN
                ? HttpServletResponse.SC_FORBIDDEN : HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(OBJECT_MAPPER.writeValueAsString(Result.fail(errorCode)));
    }
}
