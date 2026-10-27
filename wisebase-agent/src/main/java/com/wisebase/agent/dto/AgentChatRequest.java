package com.wisebase.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Agent 问答请求（无状态：不落库，无会话概念）
 */
@Data
public class AgentChatRequest {

    @NotBlank(message = "问题不能为空")
    @Size(max = 2000, message = "问题长度不能超过 2000 字符")
    private String question;

    /**
     * 可选：当前选中的知识库 ID。提供后注入系统提示，模型可直接 kb_search
     * 省去 kb_stats 一步；不提供则由模型自主决策（典型路径 kb_stats → kb_search）。
     */
    private Long kbId;
}
