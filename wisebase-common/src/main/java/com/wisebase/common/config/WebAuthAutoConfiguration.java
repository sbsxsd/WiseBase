package com.wisebase.common.config;

import com.wisebase.common.util.JwtUtil;
import com.wisebase.common.web.AuthInterceptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.concurrent.TimeUnit;

/**
 * Web 自动装配：注册 JWT 与鉴权拦截器。
 *
 * <p>各业务服务只要依赖 wisebase-common 即可自动获得鉴权能力，
 * 通过 wisebase.auth.enabled=false 可关闭（如纯内部服务）。
 */
@Slf4j
@AutoConfiguration
@EnableConfigurationProperties(AuthProperties.class)
@ConditionalOnProperty(prefix = "wisebase.auth", name = "enabled", havingValue = "true", matchIfMissing = true)
public class WebAuthAutoConfiguration implements WebMvcConfigurer {

    private final AuthProperties authProperties;

    public WebAuthAutoConfiguration(AuthProperties authProperties) {
        this.authProperties = authProperties;
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtUtil jwtUtil() {
        long expireMillis = TimeUnit.MINUTES.toMillis(authProperties.getExpireMinutes());
        return new JwtUtil(authProperties.getSecret(), expireMillis);
    }

    @Bean
    public AuthInterceptor authInterceptor(JwtUtil jwtUtil) {
        return new AuthInterceptor(jwtUtil);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor(jwtUtil()))
                .addPathPatterns("/**")
                .excludePathPatterns(authProperties.getExcludePaths());
        log.info("[WiseBase] 鉴权拦截器已注册，放行路径 {} 条", authProperties.getExcludePaths().length);
    }
}
