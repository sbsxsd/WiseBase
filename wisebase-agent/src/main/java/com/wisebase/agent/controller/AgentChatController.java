package com.wisebase.agent.controller;

import com.wisebase.agent.dto.AgentChatRequest;
import com.wisebase.agent.service.AgentChatService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Agent 问答接口：Function Calling 四工具 + SSE 流式
 */
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentChatController {

    private final AgentChatService agentChatService;

    /**
     * 流式问答（SSE）。事件协议见 AgentChatService 类注释：
     * start → tool* → delta* → done / error。
     */
    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@Valid @RequestBody AgentChatRequest request) {
        return agentChatService.chat(request);
    }
}
