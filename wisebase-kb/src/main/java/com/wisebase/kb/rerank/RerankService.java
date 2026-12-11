package com.wisebase.kb.rerank;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.common.modelconfig.ModelConfigProvider;
import com.wisebase.common.modelconfig.ModelConfigSnapshot;
import com.wisebase.kb.config.RerankProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Rerank 精排服务：调用 SiliconFlow 的 BGE-Reranker-v2-M3 对「query-候选切片」做交叉编码打分。
 *
 * <p>Rerank 与双路召回的本质区别：向量/BM25 是「各自独立打分再拼名次」，精排模型把 query 与
 * 文档拼在一起做交叉注意力，语义相关性判断显著更准，因此用于召回后的最终排序。
 * 返回的 relevance_score 是 0~1 的语义相关度（sigmoid 后），具备绝对含义，
 * 下游（W6 阈值兜底）可以直接用它判断「库里到底有没有相关内容」。
 *
 * <p>失败策略：超时/限流/任何异常都向上抛出，由调用方捕获后降级为 RRF 顺序——
 * 精排是增强项而非必需项，绝不因它拖垮检索主链路。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RerankService {

    private final RerankProperties properties;
    private final ObjectMapper objectMapper;
    private final ModelConfigProvider modelConfigProvider;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /** 单条精排结果：index 为入参 documents 的下标，score 为语义相关度（0~1） */
    public record RerankHit(int index, double score) {
    }

    /**
     * 对候选文档精排，返回按相关度降序的 (index, score) 列表。
     *
     * @param query     用户问题
     * @param documents 候选切片内容（顺序与召回侧一致）
     * @throws Exception 网络/协议/业务错误，调用方负责降级
     */
    public List<RerankHit> rerank(String query, List<String> documents) throws Exception {
        Map<String, Object> body = Map.of(
                "model", properties.getModel(),
                "query", query,
                "documents", documents,
                "top_n", documents.size(),
                "return_documents", false);

        // 凭据优先取管理后台 model_config 中与 rerank 服务同主机的启用配置（后台改 Key 即时生效）
        ModelConfigSnapshot runtimeConfig = modelConfigProvider.matchingHost(properties.getBaseUrl()).orElse(null);
        String baseUrl = runtimeConfig != null && StringUtils.hasText(runtimeConfig.normalizedBaseUrl())
                ? runtimeConfig.normalizedBaseUrl() : properties.getBaseUrl();
        String apiKey = runtimeConfig != null && runtimeConfig.hasApiKey()
                ? runtimeConfig.apiKey() : properties.getApiKey();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/v1/rerank"))
                .timeout(Duration.ofMillis(properties.getTimeoutMs()))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();

        long startAt = System.currentTimeMillis();
        HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString());
        long costMs = System.currentTimeMillis() - startAt;
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("rerank HTTP " + resp.statusCode() + ": " + abbreviate(resp.body()));
        }

        JsonNode results = objectMapper.readTree(resp.body()).path("results");
        List<RerankHit> hits = new ArrayList<>(results.size());
        for (JsonNode node : results) {
            hits.add(new RerankHit(node.path("index").asInt(), node.path("relevance_score").asDouble()));
        }
        // 不依赖服务端排序约定，本地按分数降序
        hits.sort(Comparator.comparingDouble(RerankHit::score).reversed());
        log.info("[Rerank] model={}, 候选 {} 条, 耗时 {}ms, top1 分数 {}",
                properties.getModel(), documents.size(), costMs,
                hits.isEmpty() ? "-" : String.format("%.4f", hits.get(0).score()));
        return hits;
    }

    private String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 200 ? text : text.substring(0, 200) + "...";
    }
}
