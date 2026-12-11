package com.wisebase.chat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 检索相关配置（kb 服务发现名 + W6 检索优化开关）
 */
@Data
@Component
@ConfigurationProperties(prefix = "wisebase.search")
public class SearchProperties {

    /** kb 服务在 Nacos 注册的服务名（lb 调用按服务名负载均衡，P1 微服务化） */
    private String serviceName = "wisebase-kb";

    /** kb 检索调用连接超时（毫秒）：kb 不可达时快速失败，避免阻塞 chat 请求线程 */
    private int connectTimeoutMs = 2000;

    /** kb 检索调用读取超时（毫秒）：覆盖向量+BM25+Rerank 三段耗时，超时按检索失败处理 */
    private int readTimeoutMs = 10000;

    /** Query 改写开关：多轮对话时结合历史消解指代，改写失败自动回退原问题 */
    private boolean rewriteEnabled = true;

    /** 阈值兜底开关：Top1 语义相关度低于阈值时直接回复「未找到相关内容」，不调 LLM */
    private boolean fallbackEnabled = true;

    /**
     * 相关度阈值（Rerank relevance_score，0~1）。
     * W6 评测数据：库内命中样本 Top1 最低 0.0224，超范围问题最高 0.0085，
     * 取分隔带中值 0.015；不同语料域需用评测集重新校准。
     */
    private double relevanceThreshold = 0.015;
}
