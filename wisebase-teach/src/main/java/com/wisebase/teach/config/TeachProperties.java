package com.wisebase.teach.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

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

    @Data
    public static class Kb {
        /** kb 服务基础地址 */
        private String baseUrl = "http://localhost:8082";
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
    }

    @Data
    public static class Research {
        /** P0 默认关闭外部权威检索 */
        private boolean enabled = false;
        private int maxPagesPerSection = 4;
        private int reuseDays = 7;
    }

    @Data
    public static class Authority {
        private String configPath = "classpath:authority-domains.yml";
        private int defaultLevel = 4;
        private int minOfficialSources = 2;
    }
}
