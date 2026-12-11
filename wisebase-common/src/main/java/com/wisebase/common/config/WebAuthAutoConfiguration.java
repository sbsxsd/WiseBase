package com.wisebase.common.config;

import com.wisebase.common.auth.TokenBlacklistService;
import com.wisebase.common.util.JwtUtil;
import com.wisebase.common.web.AuthInterceptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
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
    private final Environment environment;
    /**
     * 用 ObjectProvider 延迟取 Bean：proxyBeanMethods=false 时直调 authInterceptor() 会新建实例，
     * 导致业务侧自定义的 JwtUtil/AuthInterceptor 被绕过。
     */
    private final ObjectProvider<AuthInterceptor> authInterceptorProvider;

    public WebAuthAutoConfiguration(AuthProperties authProperties,
                                    Environment environment,
                                    ObjectProvider<AuthInterceptor> authInterceptorProvider) {
        this.authProperties = authProperties;
        this.environment = environment;
        this.authInterceptorProvider = authInterceptorProvider;
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtUtil jwtUtil() {
        // P1-13/#23 启动校验：默认密钥必须被环境变量覆盖，否则存在伪造 Token（含 ADMIN）风险。
        // 严格模式：wisebase.auth.strict-secret=true 或激活 prod profile 时直接拒绝启动；
        // 开发/测试环境仅告警放行，避免影响本地调试。
        if (authProperties.isDefaultSecret()) {
            String msg = "JWT secret 使用了已知默认值，存在伪造 Token 风险。"
                    + "请通过环境变量 WISEBASE_AUTH_SECRET 配置 32 字节以上的随机密钥";
            boolean prodProfile = environment.matchesProfiles("prod");
            if (authProperties.isStrictSecret() || prodProfile) {
                String trigger = authProperties.isStrictSecret()
                        ? "wisebase.auth.strict-secret=true" : "prod profile";
                throw new IllegalStateException("[WiseBase] " + msg + "（" + trigger + "）");
            }
            log.warn("[WiseBase] {}", msg);
        }
        long expireMillis = TimeUnit.MINUTES.toMillis(authProperties.getExpireMinutes());
        return new JwtUtil(authProperties.getSecret(), expireMillis);
    }

    @Bean
    public AuthInterceptor authInterceptor(JwtUtil jwtUtil,
                                          ObjectProvider<TokenBlacklistService> blacklistProvider) {
        // 未引入 Redis 的模块没有 TokenBlacklistService Bean， getObject() 返回 null，
        // AuthInterceptor 以 null 降级为无黑名单模式（登出仅清 Cookie）
        return new AuthInterceptor(jwtUtil, blacklistProvider.getIfAvailable());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptorProvider.getObject())
                .addPathPatterns("/**")
                .excludePathPatterns(authProperties.getExcludePaths());
        log.info("[WiseBase] 鉴权拦截器已注册，放行路径 {} 条", authProperties.getExcludePaths().length);
    }
}
