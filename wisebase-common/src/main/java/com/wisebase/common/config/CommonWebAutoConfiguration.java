package com.wisebase.common.config;

import com.wisebase.common.exception.GlobalExceptionHandler;
import com.wisebase.common.web.ResponseResultAdvice;
import com.wisebase.common.web.TraceIdFilter;
import com.wisebase.common.web.TraceIdPropagationInterceptor;
import com.wisebase.common.web.UserContextCleanupFilter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 公共 Web 基建自动装配：链路追踪过滤器、全局异常处理器、统一响应增强。
 *
 * <p>集中在此注册而非依赖 @Component 扫描，保证各服务只依赖 wisebase-common 即可生效，
 * 且不受各服务扫描包路径差异影响。
 */
@AutoConfiguration
public class CommonWebAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public UserContextCleanupFilter userContextCleanupFilter() {
        return new UserContextCleanupFilter();
    }

    @Bean
    @ConditionalOnMissingBean
    public TraceIdFilter traceIdFilter() {
        return new TraceIdFilter();
    }

    /** 出站透传 traceId：服务间 RestClient 显式引用该 Bean 加入拦截器链 */
    @Bean
    @ConditionalOnMissingBean
    public TraceIdPropagationInterceptor traceIdPropagationInterceptor() {
        return new TraceIdPropagationInterceptor();
    }

    @Bean
    @ConditionalOnMissingBean
    public GlobalExceptionHandler globalExceptionHandler() {
        return new GlobalExceptionHandler();
    }

    @Bean
    @ConditionalOnMissingBean
    public ResponseResultAdvice responseResultAdvice() {
        return new ResponseResultAdvice();
    }
}
