package com.wisebase.chat.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.chat.entity.ChatMessage;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 消息条目（历史与问答返回统一结构）
 */
@Data
public class MessageVO {

    private Long id;

    private Long sessionId;

    /** 角色：USER / ASSISTANT */
    private String role;

    private String content;

    /** 引用溯源（仅 ASSISTANT 消息有） */
    private List<RefVO> refs;

    private String model;

    private Integer inputTokens;

    private Integer outputTokens;

    private Integer latencyMs;

    private Integer firstTokenMs;

    /** 反馈：1 赞 / -1 踩 / null 未评价 */
    private Integer feedback;

    private LocalDateTime createTime;

    public static MessageVO from(ChatMessage message, ObjectMapper objectMapper) {
        MessageVO vo = new MessageVO();
        vo.setId(message.getId());
        vo.setSessionId(message.getSessionId());
        vo.setRole(message.getRole());
        vo.setContent(message.getContent());
        vo.setModel(message.getModel());
        vo.setInputTokens(message.getInputTokens());
        vo.setOutputTokens(message.getOutputTokens());
        vo.setLatencyMs(message.getLatencyMs());
        vo.setFirstTokenMs(message.getFirstTokenMs());
        vo.setFeedback(message.getFeedback());
        vo.setCreateTime(message.getCreateTime());
        if (message.getRefs() != null && !message.getRefs().isBlank()) {
            try {
                vo.setRefs(objectMapper.readValue(message.getRefs(), new TypeReference<List<RefVO>>() {
                }));
            } catch (Exception ignored) {
                // refs 解析失败不影响消息展示
            }
        }
        return vo;
    }
}
