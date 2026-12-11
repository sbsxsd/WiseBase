package com.wisebase.teach.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 教学服务配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "wisebase.teach")
public class TeachProperties {

    private final Kb kb = new Kb();
    private final Generation generation = new Generation();
    private final Research research = new Research();
    private final Authority authority = new Authority();
    private final Refresh refresh = new Refresh();

    @Data
    public static class Kb {
        /** kb 服务在 Nacos 注册的服务名（lb 调用按服务名负载均衡，P1 微服务化） */
        private String serviceName = "wisebase-kb";
        /** 内部接口令牌（kb 需同步实现 /api/internal/**，生产用环境变量覆盖） */
        private String internalToken = "wisebase-dev-internal-token";
        private int connectTimeoutMs = 2000;
        private int readTimeoutMs = 10000;
    }

    @Data
    public static class Generation {
        private int maxSections = 12;
        private long defaultTokenBudget = 200_000L;
        private long maxTokenBudget = 400_000L;
        private int sectionConcurrency = 2;
        private int maxActiveJobsPerUser = 1;
        private int maxActiveJobsPerTenant = 3;
        private int reviewThreshold = 70;
        /** P0/P1 固定中文 */
        private String outputLanguage = "zh-CN";
        /** LLM 连接超时（毫秒）：下游不可达时快速失败，避免 MQ 消费线程无限期挂起 */
        private int llmConnectTimeoutMs = 5000;
        /** LLM 读超时（毫秒）：阻塞式整段生成需要放宽（首次 token + 完整输出） */
        private int llmReadTimeoutMs = 120_000;
        /** 学习路线最多阶段数（P2 验收 3~5 阶段） */
        private int maxPlanStages = 5;
        /** 学习路线总课时上限（每课时独立生成一篇讲解文档） */
        private int maxPlanItems = 12;
    }

    @Data
    public static class Research {
        /** 外部权威检索总开关（P1 默认开启，但未配置 apiKey 时自动降级为仅用用户资料） */
        private boolean enabled = true;
        /** Tavily API Key（环境变量 TAVILY_API_KEY 注入，禁止硬编码入库） */
        private String apiKey = "";
        private int maxPagesPerSection = 4;
        private int reuseDays = 7;
        /** 每章最多生成几条检索式 */
        private int maxQueriesPerSection = 3;
        /** 每章最多注入几条网页来源 */
        private int maxWebRefsPerSection = 3;
        /** 单条检索式取回的结果条数 */
        private int maxResultsPerQuery = 5;
        private int connectTimeoutMs = 3000;
        private int readTimeoutMs = 8000;

        /** P1-B 网页抓取开关：关闭后只使用检索摘要，不主动抓取原页 */
        private boolean fetchEnabled = true;
        /** 单页最大字节数，超出即中断，避免大文件占满内存 */
        private int fetchMaxBytes = 2_000_000;
        /** 允许的最大重定向跳数，每一跳都会重新做 SSRF 校验 */
        private int fetchMaxRedirects = 5;
        /** 允许抓取的端口，默认仅 80/443，避免借抓取探测内网服务 */
        private Set<Integer> fetchAllowedPorts = new LinkedHashSet<>(Set.of(80, 443));
        /** 正文进入 Prompt 的最大字符数，超出截断（清洗后的 HTML 快照不截断） */
        private int extractMaxChars = 8000;
        /** 每章最多抓取并生成快照的网页数，其余来源只使用检索摘要 */
        private int maxFetchPerSection = 2;

        /** 开关打开且已配置 Key 时才真正走外部检索 */
        public boolean usable() {
            return enabled && apiKey != null && !apiKey.isBlank();
        }
    }

    @Data
    public static class Authority {
        private String configPath = "classpath:authority-domains.yml";
        private int defaultLevel = 4;
        private int minOfficialSources = 2;
    }

    @Data
    public static class Refresh {
        /** 增量更新提醒开关（P3） */
        private boolean enabled = true;
        /** 网页来源抓取时间超过该天数视为可能过期，阅读页提醒 */
        private int staleDays = 30;
    }
}
