package com.wisebase.agent.tool;

import com.wisebase.agent.client.KbClient;
import com.wisebase.agent.config.AgentProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * MCP 工具集：将知识库能力以 MCP Tool 暴露给 Claude 桌面端等外部 Agent 客户端。
 *
 * <p>与 {@link KbTools}（Function Calling，per-request 实例 + 用户 JWT 透传）的差异：
 * MCP 会话由外部客户端经 mcp-remote 桥接发起，没有用户请求线程可捕获 authHeader，
 * 故使用配置侧静态 token（{@code WISEBASE_MCP_TOKEN}）——与 MCP 生态惯例一致
 * （如 filesystem server 通过环境变量注入 PAT），同样满足用户隔离硬约束。
 *
 * <p>本类为 Spring 单例，经 {@code MethodToolCallbackProvider} 注册后由
 * spring-ai-starter-mcp-server-webmvc 自动同步为 MCP tools（SSE 端点 /sse）。
 */
@Slf4j
@Component
public class McpKbTools {

    private static final int SNIPPET_MAX_CHARS = 500;

    private final KbClient kbClient;
    private final String token;
    private final int searchTopK;

    public McpKbTools(KbClient kbClient, AgentProperties properties) {
        this.kbClient = kbClient;
        this.token = properties.getMcp().getToken();
        this.searchTopK = properties.getMcp().getSearchTopK();
    }

    @Tool(name = "kb_list",
            description = "列出 WiseBase 平台 token 所属用户可访问的知识库（含 ID、名称、描述、文档数量）。"
                    + "在 kb_search 之前先调用本工具确定知识库 ID")
    public String kbList() {
        if (!configured()) {
            return CONFIG_HINT;
        }
        try {
            List<KbClient.KbSummary> kbs = kbClient.listMyKb(authHeader());
            if (kbs.isEmpty()) {
                return "该用户还没有任何知识库。请先在 WiseBase 平台创建知识库并上传文档。";
            }
            StringBuilder sb = new StringBuilder("共有 ").append(kbs.size()).append(" 个知识库：\n");
            for (KbClient.KbSummary kb : kbs) {
                sb.append("- ID=").append(kb.id())
                        .append("，名称=").append(kb.name() == null ? "未命名" : kb.name())
                        .append("，文档数=").append(kb.docCount() == null ? 0 : kb.docCount());
                if (kb.description() != null && !kb.description().isBlank()) {
                    sb.append("，描述=").append(kb.description());
                }
                sb.append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            return "查询知识库列表失败: " + e.getMessage();
        }
    }

    @Tool(name = "kb_search",
            description = "在指定知识库中检索文档内容（混合检索 + 重排序，返回最相关的切片原文与来源）。"
                    + "不确定 kbId 时先调用 kb_list 查询")
    public String kbSearch(
            @ToolParam(description = "知识库 ID，可通过 kb_list 获取") Long kbId,
            @ToolParam(description = "检索查询词，用与目标内容语义匹配的完整表述") String query) {
        if (!configured()) {
            return CONFIG_HINT;
        }
        try {
            List<KbClient.KbRef> refs = kbClient.search(authHeader(), kbId, query, searchTopK);
            if (refs.isEmpty()) {
                return "知识库中没有检索到与「" + query + "」相关的内容。可换个表述再检索一次。";
            }
            StringBuilder sb = new StringBuilder("检索到 ").append(refs.size())
                    .append(" 条相关切片（按相关度排序）：\n");
            for (int i = 0; i < refs.size(); i++) {
                KbClient.KbRef ref = refs.get(i);
                sb.append('[').append(i + 1).append("] 来源: ")
                        .append(ref.docName() == null ? "未知文档" : ref.docName())
                        .append(" 第").append(ref.seq() == null ? 0 : ref.seq()).append("段");
                if (ref.rerankScore() != null) {
                    sb.append("（相关度 ").append(String.format("%.4f", ref.rerankScore())).append("）");
                }
                sb.append('\n').append(abbreviate(ref.content())).append("\n\n");
            }
            return sb.toString();
        } catch (Exception e) {
            // 打印异常类名：MCP 工具无统一错误处理器，类名是定位问题的关键线索
            log.error("[mcp][kb_search] kbId={} query={} 执行失败", kbId, query, e);
            return "知识库检索执行失败: " + e;
        }
    }

    private boolean configured() {
        return StringUtils.hasText(token);
    }

    private String authHeader() {
        return "Bearer " + token;
    }

    private String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= SNIPPET_MAX_CHARS ? text : text.substring(0, SNIPPET_MAX_CHARS) + "…（已截断）";
    }

    private static final String CONFIG_HINT =
            "WiseBase MCP 服务未配置访问令牌（环境变量 WISEBASE_MCP_TOKEN）。"
                    + "请在 Claude 桌面端 mcp-remote 配置的 --header 中填入有效的 Bearer token 后重试。";
}
