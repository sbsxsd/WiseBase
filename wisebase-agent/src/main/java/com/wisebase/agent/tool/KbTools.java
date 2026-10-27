package com.wisebase.agent.tool;

import com.wisebase.agent.client.KbClient;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.List;

/**
 * 知识库工具对：kb_stats（列我的知识库）+ kb_search（检索指定知识库）。
 *
 * <p>两者构成 ReAct 链式演示的典型路径：用户不指明知识库时，模型先调 kb_stats
 * 拿到列表（含 kbId 与文档数），再挑相关库调 kb_search 检索。
 *
 * <p>每请求实例：构造时注入请求线程捕获的 authHeader——工具执行在 Reactor 线程，
 * 届时 RequestContextHolder 已失效（详见 KbClient 类注释）。
 */
public class KbTools {

    /** 检索条数：与 chat 服务的 RAG 链路一致取 Top5 */
    private static final int SEARCH_TOP_K = 5;

    /** 单条切片注入 Prompt 的最大字符数 */
    private static final int SNIPPET_MAX_CHARS = 500;

    private final KbClient kbClient;
    private final String authHeader;
    private final ToolNotifier notifier;

    public KbTools(KbClient kbClient, String authHeader, ToolNotifier notifier) {
        this.kbClient = kbClient;
        this.authHeader = authHeader;
        this.notifier = notifier;
    }

    @Tool(description = "获取当前用户可访问的知识库列表（含 ID、名称、描述、文档数量）。"
            + "当用户询问自己有哪些知识库，或需要在 kb_search 前确定知识库 ID 时调用")
    public String kbStats() {
        notifier.onEvent(true, "kb_stats", "查询知识库列表");
        try {
            List<KbClient.KbSummary> kbs = kbClient.listMyKb(authHeader);
            if (kbs.isEmpty()) {
                notifier.onEvent(false, "kb_stats", "0 个知识库");
                return "当前用户还没有任何知识库。请告知用户可以先在知识库页面创建并上传文档。";
            }
            StringBuilder sb = new StringBuilder("当前用户共有 ").append(kbs.size()).append(" 个知识库：\n");
            for (KbClient.KbSummary kb : kbs) {
                sb.append("- ID=").append(kb.id())
                        .append("，名称=").append(kb.name() == null ? "未命名" : kb.name())
                        .append("，文档数=").append(kb.docCount() == null ? 0 : kb.docCount());
                if (kb.description() != null && !kb.description().isBlank()) {
                    sb.append("，描述=").append(kb.description());
                }
                sb.append('\n');
            }
            notifier.onEvent(false, "kb_stats", kbs.size() + " 个知识库");
            return sb.toString();
        } catch (Exception e) {
            notifier.onEvent(false, "kb_stats", "失败: " + e.getMessage());
            return "查询知识库列表失败: " + e.getMessage() + "。请如实告知用户该功能暂时不可用。";
        }
    }

    @Tool(description = "检索指定知识库中的文档内容（混合检索 + 精排，返回最相关的切片原文）。"
            + "回答用户私有知识相关问题前必须调用。不确定知识库 ID 时先调用 kb_stats 查询列表")
    public String kbSearch(
            @ToolParam(description = "知识库 ID，可通过 kb_stats 获取") Long kbId,
            @ToolParam(description = "检索查询词，用与目标内容语义匹配的完整表述") String query) {
        notifier.onEvent(true, "kb_search", "kbId=" + kbId + "，query=" + query);
        try {
            List<KbClient.KbRef> refs = kbClient.search(authHeader, kbId, query, SEARCH_TOP_K);
            if (refs.isEmpty()) {
                notifier.onEvent(false, "kb_search", "0 条结果");
                return "知识库中没有检索到与「" + query + "」相关的内容。"
                        + "可尝试换个问法再检索一次；若仍无结果，请如实告知用户该知识库暂无相关文档。";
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
            notifier.onEvent(false, "kb_search", refs.size() + " 条结果");
            return sb.toString();
        } catch (Exception e) {
            notifier.onEvent(false, "kb_search", "失败: " + e.getMessage());
            return "知识库检索执行失败: " + e.getMessage() + "。请如实告知用户检索暂时不可用。";
        }
    }

    private String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= SNIPPET_MAX_CHARS ? text : text.substring(0, SNIPPET_MAX_CHARS) + "…（已截断）";
    }
}
