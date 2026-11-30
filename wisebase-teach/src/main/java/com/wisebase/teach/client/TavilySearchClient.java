package com.wisebase.teach.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.wisebase.teach.config.TeachProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tavily 权威检索客户端（P1 外部来源）。
 *
 * <p>仅作为「检索候选」使用：结果正文由 Tavily 抽取，不再自行抓取网页（抓取与快照在 P1-B）。
 * 未配置 Key 时 {@link #available()} 为 false，上层自动降级为仅用用户知识库。
 */
@Slf4j
@Component
public class TavilySearchClient {

    private static final String BASE_URL = "https://api.tavily.com";

    private final RestClient restClient;
    private final TeachProperties.Research config;

    public TavilySearchClient(TeachProperties properties) {
        this.config = properties.getResearch();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(config.getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(config.getReadTimeoutMs()));
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(BASE_URL)
                .build();
    }

    /** 单条搜索结果 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SearchResult(String title, String url, String content, Double score, String publishedDate) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchResp(List<SearchResult> results) {
    }

    public boolean available() {
        return config.usable();
    }

    /**
     * 按检索式搜索，失败抛 IllegalStateException 由上层降级为空结果。
     *
     * @param includeDomains 学科权威域名白名单，为空表示不限
     */
    public List<SearchResult> search(String query, int maxResults, List<String> includeDomains) {
        Map<String, Object> body = new HashMap<>();
        body.put("query", query);
        body.put("max_results", maxResults);
        // advanced 才返回 score 与 published_date，用于权威度排序
        body.put("search_depth", "advanced");
        body.put("include_answer", false);
        if (includeDomains != null && !includeDomains.isEmpty()) {
            body.put("include_domains", includeDomains);
        }
        try {
            SearchResp resp = restClient.post()
                    .uri("/search")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(SearchResp.class);
            if (resp == null || resp.results() == null) {
                return List.of();
            }
            return resp.results();
        } catch (RestClientResponseException e) {
            log.warn("[teach-research] Tavily 调用失败 HTTP {}: {}", e.getStatusCode().value(),
                    e.getResponseBodyAsString());
            throw new IllegalStateException("联网检索失败：HTTP " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            log.warn("[teach-research] Tavily 不可达: {}", e.getMessage());
            throw new IllegalStateException("联网检索服务暂不可用");
        }
    }
}
