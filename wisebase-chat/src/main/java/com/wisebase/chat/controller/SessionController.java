package com.wisebase.chat.controller;

import com.wisebase.chat.dto.FeedbackRequest;
import com.wisebase.chat.dto.MessageVO;
import com.wisebase.chat.dto.SessionCreateRequest;
import com.wisebase.chat.dto.SessionVO;
import com.wisebase.chat.service.SessionService;
import com.wisebase.common.result.PageQuery;
import com.wisebase.common.result.PageResult;
import com.wisebase.common.result.Result;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 会话管理接口
 */
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class SessionController {

    private final SessionService sessionService;

    /** 创建会话（绑定知识库） */
    @PostMapping("/sessions")
    public Result<SessionVO> create(@Valid @RequestBody SessionCreateRequest request) {
        return Result.success("创建成功", sessionService.create(request.getKbId()));
    }

    /** 我的会话列表（分页）；PageResult 已继承 Result，直接返回 */
    @GetMapping("/sessions")
    public PageResult<SessionVO> list(@Valid PageQuery query) {
        return sessionService.list(query);
    }

    /** 会话消息历史（含引用溯源） */
    @GetMapping("/sessions/{id}/messages")
    public Result<List<MessageVO>> messages(@PathVariable Long id) {
        return Result.success(sessionService.messages(id));
    }

    /** 删除会话（软删） */
    @DeleteMapping("/sessions/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        sessionService.delete(id);
        return Result.success();
    }

    /** 消息反馈：1 赞 / -1 踩（仅 ASSISTANT 消息） */
    @PostMapping("/messages/{id}/feedback")
    public Result<Void> feedback(@PathVariable Long id, @Valid @RequestBody FeedbackRequest request) {
        sessionService.feedback(id, request.getFeedback());
        return Result.success();
    }
}
