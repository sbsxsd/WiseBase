package com.wisebase.kb.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.Result;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 内部接口鉴权：只拦截 /api/internal/**，校验固定 Token。
 *
 * <p>这些接口不经过 JWT 拦截器，调用方是内部服务（wisebase-teach），
 * 必须通过 X-Internal-Token 证明身份；Token 为空时直接拒绝，避免内部接口裸奔。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class InternalAuthFilter extends OncePerRequestFilter {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();
    private static final String INTERNAL_PATTERN = "/api/internal/**";
    private static final String HEADER_TOKEN = "X-Internal-Token";
    /** 仓库内公开的默认值，严格模式下等同于未配置 */
    private static final String WEAK_DEFAULT_TOKEN = "wisebase-dev-internal-token";

    private final byte[] expectedToken;

    public InternalAuthFilter(@Value("${wisebase.internal.token:}") String token,
                              @Value("${wisebase.internal.strict:false}") boolean strict) {
        if (token == null || token.isBlank()) {
            throw new IllegalStateException(
                    "[WiseBase] 内部接口令牌未配置：请设置 WISEBASE_INTERNAL_TOKEN（kb 的 /api/internal/** 依赖它鉴权）");
        }
        if (strict && WEAK_DEFAULT_TOKEN.equals(token)) {
            throw new IllegalStateException(
                    "[WiseBase] 内部接口令牌使用已知默认值，存在跨租户检索风险。"
                            + "请通过 WISEBASE_INTERNAL_TOKEN 配置随机令牌，或关闭 wisebase.internal.strict");
        }
        this.expectedToken = token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 用 servletPath 而非 requestURI：配置 context-path 后 requestURI 会带前缀，
        // 导致过滤器与 JWT 排除规则同时失效
        return !PATH_MATCHER.match(INTERNAL_PATTERN, request.getServletPath());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (expectedToken.length == 0) {
            writeForbidden(response, "内部接口令牌未配置");
            return;
        }
        String actual = request.getHeader(HEADER_TOKEN);
        byte[] actualBytes = actual == null ? new byte[0] : actual.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedToken, actualBytes)) {
            writeForbidden(response, "内部接口鉴权失败");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private void writeForbidden(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(OBJECT_MAPPER.writeValueAsString(
                Result.fail(ErrorCode.FORBIDDEN, message)));
    }
}
