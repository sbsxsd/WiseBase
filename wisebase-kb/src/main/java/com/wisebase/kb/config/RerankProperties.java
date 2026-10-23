package com.wisebase.kb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Rerank 精排配置
 *
 * <pre>
 * wisebase:
 *   rerank:
 *     enabled: true
 *     model: BAAI/bge-reranker-v2-m3
 *     recall-size: 20
 *     timeout-ms: 1500
 * </pre>
 */
@Data
@ConfigurationProperties(prefix = "wisebase.rerank")
public class RerankProperties {

    /** 精排总开关；关闭或调用失败时回退为 RRF 融合顺序（降级路径） */
    private boolean enabled = true;

    /** SiliconFlow OpenAI 兼容网关地址，与 embedding 复用同一环境变量 */
    private String baseUrl = "https://api.siliconflow.cn";

    private String apiKey = "";

    private String model = "BAAI/bge-reranker-v2-m3";

    /** 送入精排的候选条数：RRF 双路各取该值融合后整体送排，再截取 topK */
    private int recallSize = 20;

    /**
     * 精排接口超时（毫秒）。设计文档定为 800ms，实测本地到 SiliconFlow 的高峰延迟偏高，
     * 默认放宽到 1500ms；仍超时则降级 RRF 顺序，保证检索链路不被外部模型拖垮。
     */
    private long timeoutMs = 1500;
}
