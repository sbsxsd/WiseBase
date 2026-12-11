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

        /** kb 服务在 Nacos 注册的服务名（lb 调用按服务名负载均衡，P1 微服务化） */
        private String serviceName = "wisebase-kb";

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
         * 入站访问令牌（MCP 客户端 → agent），环境变量 WISEBASE_MCP_CLIENT_TOKEN 注入。
         * 仅用于 /sse、/mcp/message 的静态令牌校验，不用于访问 kb——
         * 客户端持有它只能连上 MCP，拿不到任何 kb 数据。
         */
        private String clientToken = "";

        /**
         * 出站调用 kb 的用户 JWT（agent → kb），环境变量 WISEBASE_MCP_KB_TOKEN 注入，
         * 只保存在服务端、不下发给 MCP 客户端（SEC-06 凭据分离）。
         * 决定 MCP 工具能查询哪个用户的知识库；为空时工具仍注册，
         * 调用时返回配置提示文本，避免 tool schema 漂移。
         */
        private String kbToken = "";

        /**
         * 旧版共用令牌（环境变量 WISEBASE_MCP_TOKEN）：同时充当入站与出站凭据。
         * SEC-06 已拆分为 client-token / kb-token，本字段仅作兼容回退——
         * 对应新令牌未配置时生效，两把新令牌都配置时不再使用。
         */
        private String token = "";

        /** 入站校验实际生效的令牌：client-token 优先，未配置回退旧共用 token */
        public String effectiveClientToken() {
            return StringUtils.hasText(clientToken) ? clientToken : token;
        }

        /** 出站调 kb 实际生效的令牌：kb-token 优先，未配置回退旧共用 token */
        public String effectiveKbToken() {
            return StringUtils.hasText(kbToken) ? kbToken : token;
        }

        /** kb_search 每次返回的切片条数：与 chat 服务 RAG 链路一致取 Top5 */
        private int searchTopK = 5;
    }
}
