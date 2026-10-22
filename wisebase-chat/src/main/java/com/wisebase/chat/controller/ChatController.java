package com.wisebase.chat.controller;

import com.wisebase.chat.dto.ChatRequest;
import com.wisebase.chat.service.RagChatService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 问答接口（SSE 流式）
 *
 * <p>事件流：start → refs → delta* → done / error（协议见 RagChatService 类注释）。
 */
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final RagChatService ragChatService;

    /** 在会话中提问：检索 → Prompt → LLM 流式生成 → 事件流推送 + 引用溯源 */
    @PostMapping(value = "/sessions/{sessionId}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter ask(@PathVariable Long sessionId, @Valid @RequestBody ChatRequest request) {
        return ragChatService.streamAsk(sessionId, request);
    }
}
