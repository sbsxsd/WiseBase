package com.wisebase.agent.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * MCP 安全装配：为 /sse、/mcp/message 两个免 JWT 端点注册静态令牌入站鉴权过滤器。
 *
 * <p>注册为最高优先级 Filter（早于业务链），路径与 yml exclude-paths 中的 MCP 放行项一一对应。
 */
@Configuration
public class McpSecurityConfig {

    @Bean
    public FilterRegistrationBean<McpAuthFilter> mcpAuthFilter(AgentProperties agentProperties) {
        FilterRegistrationBean<McpAuthFilter> registration =
                new FilterRegistrationBean<>(new McpAuthFilter(agentProperties.getMcp().getToken()));
        registration.addUrlPatterns("/sse", "/mcp/message");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setName("mcpAuthFilter");
        return registration;
    }
}
