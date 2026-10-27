package com.wisebase.agent.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Agent 服务配置（kb 工具调用地址 + web_search 工具配置）
 */
@Data
@Component
@ConfigurationProperties(prefix = "wisebase.agent")
public class AgentProperties {

    private final Kb kb = new Kb();

    private final WebSearch webSearch = new WebSearch();

    private final Mcp mcp = new Mcp();

    @Data
    public static class Kb {

        /** kb 服务基础地址 */
        private String baseUrl = "http://localhost:8082";

        /** 连接超时（毫秒）：kb 不可达时快速失败 */
        private int connectTimeoutMs = 2000;

        /** 读取超时（毫秒）：覆盖向量 + BM25 + Rerank 三段耗时 */
        private int readTimeoutMs = 10000;
    }

    @Data
    public static class WebSearch {

        /**
         * Tavily API Key（环境变量注入，禁止硬编码入库）。
         * 为空表示 web_search 未启用：工具仍注册给模型，调用时返回降级说明文本，
         * 由模型向用户解释——避免按环境裁剪工具集导致的 tool schema 漂移。
         */
        private String apiKey = "";

        /** 返回结果条数 */
        private int maxResults = 3;

        /** 读取超时（毫秒） */
        private int readTimeoutMs = 8000;

        public boolean enabled() {
            return StringUtils.hasText(apiKey);
        }
    }

    @Data
    public static class Mcp {

        /**
         * MCP 工具（kb_list / kb_search）访问 kb 服务使用的静态用户 token，
         * 环境变量 WISEBASE_MCP_TOKEN 注入，禁止硬编码入库。
         *
         * <p>MCP 会话由 Claude 桌面端等外部客户端发起（经 mcp-remote 桥接），
         * 没有可透传的用户请求线程，故按 MCP 生态惯例（如 filesystem server 用 PAT）
         * 在客户端配置侧写入 token——天然满足用户隔离：只能查 token 主人的知识库。
         * 为空时工具仍注册，调用时返回配置提示文本，避免 tool schema 漂移。
         */
        private String token = "";

        /** kb_search 每次返回的切片条数：与 chat 服务 RAG 链路一致取 Top5 */
        private int searchTopK = 5;
    }
}
