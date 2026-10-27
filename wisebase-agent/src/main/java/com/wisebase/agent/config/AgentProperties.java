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
}
