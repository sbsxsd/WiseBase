package com.wisebase.common.web;

import com.wisebase.common.context.UserContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 用户上下文兜底清理。
 *
 * <p>{@link AuthInterceptor} 在 preHandle 返回 false 时，Spring 不会回调 afterCompletion，
 * 导致 {@link UserContext} 残留在容器线程上，线程池复用后可能读到上一个用户身份，
 * 放行路径（登录、actuator、/error）与 SSE 异步请求尤其明显。
 *
 * <p>本过滤器包住整个分派链，在 finally 中无条件清理；拦截器的 afterCompletion 保留作为双保险。
 */
public class UserContextCleanupFilter extends OncePerRequestFilter implements Ordered {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } finally {
            UserContext.clear();
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
