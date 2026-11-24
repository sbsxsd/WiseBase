package com.wisebase.agent.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.Result;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * MCP 端点入站鉴权过滤器（S4 安全加固）。
 *
 * <p>背景：/sse 与 /mcp/message 在 yml exclude-paths 中免 JWT 拦截（MCP 客户端非平台登录态），
 * 此前这两个端点完全裸奔——任何能到达 8084 的调用方都可经 MCP 工具读取
 * WISEBASE_MCP_TOKEN 所属用户的全部知识库。
 *
 * <p>方案：入站校验静态令牌 client-token（与出站调 kb 的 kb-token 凭据分离，SEC-06）：
 * <ul>
 *   <li>客户端须携带 {@code Authorization: Bearer <client-token>} 头（MCP Inspector --header、
 *       mcp-remote --header 均支持自定义头，Claude 桌面端配置见 docs/claude-mcp-setup.md）</li>
 *   <li>令牌未配置（空值）时<strong>拒绝所有入站请求</strong>——安全默认，fail closed，
 *       与出站侧"未配置返回提示文本"的宽松语义不同：出站只影响功能，入站是安全边界</li>
 *   <li>比对使用常量时间比较，防时序侧信道</li>
 * </ul>
 */
public class McpAuthFilter implements Filter {

    private static final String HEADER_AUTHORIZATION = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final byte[] expectedToken;

    public McpAuthFilter(String token) {
        this.expectedToken = token == null ? new byte[0] : token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;

        String provided = extractToken(req);
        if (expectedToken.length == 0) {
            reject(resp, "MCP 服务未配置入站访问令牌（WISEBASE_MCP_CLIENT_TOKEN），已拒绝访问");
            return;
        }
        if (provided == null || !constantTimeEquals(provided)) {
            reject(resp, "MCP 访问令牌缺失或错误：请携带 Authorization: Bearer <WISEBASE_MCP_CLIENT_TOKEN> 头");
            return;
        }
        chain.doFilter(request, response);
    }

    /** 仅接受 Authorization 头（Bearer 前缀可选），不接受 ?token= URL 参数（S4#39 同源原则） */
    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader(HEADER_AUTHORIZATION);
        if (!StringUtils.hasText(header)) {
            return null;
        }
        return header.startsWith(BEARER_PREFIX) ? header.substring(BEARER_PREFIX.length()).trim() : header.trim();
    }

    /** 常量时间比较，防时序侧信道逐字节猜解令牌 */
    private boolean constantTimeEquals(String provided) {
        byte[] a = provided.getBytes(StandardCharsets.UTF_8);
        return a.length == expectedToken.length
                && MessageDigest.isEqual(a, expectedToken);
    }

    private void reject(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(OBJECT_MAPPER.writeValueAsString(
                Result.fail(ErrorCode.UNAUTHORIZED, message)));
    }
}
