package com.wisebase.agent.client;

import com.wisebase.agent.config.AgentProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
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
import java.util.List;
import java.util.Map;

/**
 * Tavily 联网搜索客户端（web_search 工具后端）。
 *
 * <p>选型理由：免费额度（1000 次/月）+ 纯 REST 无 SDK + 返回带摘要的干净结果，
 * 适合个人项目演示。API Key 走环境变量 TAVILY_API_KEY，禁止硬编码入库。
 */
@Slf4j
@Component
public class TavilyClient {

    private static final String BASE_URL = "https://api.tavily.com";

    private final RestClient restClient;
    private final AgentProperties.WebSearch config;

    public TavilyClient(AgentProperties properties) {
        this.config = properties.getWebSearch();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(3000))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(config.getReadTimeoutMs()));
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .baseUrl(BASE_URL)
                .build();
    }

    /** 单条搜索结果 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SearchResult(String title, String url, String content) {
    }

    /** Tavily /search 响应（仅取 results） */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchResp(List<SearchResult> results) {
    }

    /** 联网搜索，失败抛 RuntimeException 由工具层转为给模型的说明文本 */
    public List<SearchResult> search(String query, int maxResults) {
        try {
            SearchResp resp = restClient.post()
                    .uri("/search")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "query", query,
                            "max_results", maxResults,
                            "search_depth", "basic"))
                    .retrieve()
                    .body(SearchResp.class);
            if (resp == null || resp.results() == null) {
                throw new IllegalStateException("搜索服务返回空结果");
            }
            return resp.results();
        } catch (RestClientResponseException e) {
            log.warn("[web_search] Tavily 调用失败 HTTP {}: {}", e.getStatusCode().value(),
                    e.getResponseBodyAsString());
            throw new IllegalStateException("联网搜索调用失败：HTTP " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            log.error("[web_search] Tavily 不可达（连接失败或超时）", e);
            throw new IllegalStateException("联网搜索服务暂时不可用");
        }
    }
}
