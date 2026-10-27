package com.wisebase.agent.config;

import com.wisebase.agent.tool.McpKbTools;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MCP Server 装配：把 {@link McpKbTools} 的 @Tool 方法注册为 ToolCallbackProvider，
 * spring-ai-starter-mcp-server-webmvc 的自动配置会将其同步为 MCP tools，
 * 经 SSE 传输（默认 /sse + /mcp/message）暴露给 Claude 桌面端等 MCP 客户端。
 *
 * <p>注意：W9① 的 Function Calling 工具（KbTools 等）是每请求 new 出来的实例、
 * 走 ChatClient .tools() 注册，不是 Spring bean，不会被此处拾取——两条链路互不干扰。
 */
@Configuration
public class McpConfig {

    @Bean
    public ToolCallbackProvider kbMcpToolProvider(McpKbTools mcpKbTools) {
        return MethodToolCallbackProvider.builder().toolObjects(mcpKbTools).build();
    }
}
