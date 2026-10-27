package com.wisebase.agent.tool;

import com.wisebase.agent.client.TavilyClient;
import com.wisebase.agent.config.AgentProperties;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.List;

/**
 * web_search 工具：Tavily 联网搜索。
 *
 * <p>降级策略：未配置 TAVILY_API_KEY 时工具仍注册给模型（保持 tool schema 稳定），
 * 调用时返回说明文本，由模型向用户解释联网能力不可用；执行失败同样返回错误文本
 * 而非抛异常——抛出会中断整条生成流，返回文本则让模型自行决定如何向用户交代。
 */
public class WebSearchTool {

    /** 单条结果注入 Prompt 的摘要最大字符数 */
    private static final int SNIPPET_MAX_CHARS = 300;

    private final TavilyClient tavilyClient;
    private final AgentProperties.WebSearch config;
    private final ToolNotifier notifier;

    public WebSearchTool(TavilyClient tavilyClient, AgentProperties.WebSearch config,
                         ToolNotifier notifier) {
        this.tavilyClient = tavilyClient;
        this.config = config;
        this.notifier = notifier;
    }

    @Tool(description = "联网搜索互联网公开信息。当问题涉及时效性内容（新闻、价格、版本动态、"
            + "近期事件）或知识库无法覆盖的公开资料时调用")
    public String webSearch(@ToolParam(description = "搜索关键词，尽量精炼并包含关键实体") String query) {
        notifier.onEvent(true, "web_search", query);
        if (!config.enabled()) {
            String msg = "web_search 能力未启用（未配置 TAVILY_API_KEY）。"
                    + "请告知用户：联网搜索功能暂未开通，可以先上传相关文档到知识库后基于文档提问。";
            notifier.onEvent(false, "web_search", "未启用（缺少 API Key）");
            return msg;
        }
        try {
            List<TavilyClient.SearchResult> results = tavilyClient.search(query, config.getMaxResults());
            if (results.isEmpty()) {
                notifier.onEvent(false, "web_search", "0 条结果");
                return "联网搜索没有找到与该关键词相关的内容。请如实告知用户。";
            }
            StringBuilder sb = new StringBuilder("联网搜索到 ").append(results.size()).append(" 条结果：\n");
            for (int i = 0; i < results.size(); i++) {
                TavilyClient.SearchResult r = results.get(i);
                sb.append('[').append(i + 1).append("] ").append(r.title()).append('\n')
                        .append("来源: ").append(r.url()).append('\n')
                        .append(abbreviate(r.content())).append("\n\n");
            }
            notifier.onEvent(false, "web_search", results.size() + " 条结果");
            return sb.toString();
        } catch (Exception e) {
            notifier.onEvent(false, "web_search", "失败: " + e.getMessage());
            return "联网搜索执行失败: " + e.getMessage() + "。请如实告知用户搜索暂时不可用。";
        }
    }

    private String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= SNIPPET_MAX_CHARS ? text : text.substring(0, SNIPPET_MAX_CHARS) + "…（已截断）";
    }
}
