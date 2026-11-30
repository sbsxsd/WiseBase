package com.wisebase.teach.controller;

import com.wisebase.common.result.Result;
import com.wisebase.teach.dto.LessonMessageVO;
import com.wisebase.teach.dto.LessonQaRequest;
import com.wisebase.teach.dto.MessageFeedbackRequest;
import com.wisebase.teach.dto.SupplementRequest;
import com.wisebase.teach.service.TeachLessonQaService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

/**
 * 课中问答接口（SSE 流式）。
 *
 * <p>事件流：start → refs → delta* → done / error（协议与 chat 一致）。
 */
@RestController
@RequestMapping("/api/teach/lessons")
@RequiredArgsConstructor
public class TeachLessonQaController {

    private final TeachLessonQaService qaService;

    /** 就当前文档提问：上下文 = 当前章节正文 + 本文档已引用来源 + 最近 3 轮问答 */
    @PostMapping(value = "/{id}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter ask(@PathVariable Long id, @Valid @RequestBody LessonQaRequest request) {
        return qaService.streamAsk(id, request);
    }

    /** 问答历史（按时间正序，最多 200 条） */
    @GetMapping("/{id}/messages")
    public Result<List<LessonMessageVO>> messages(@PathVariable Long id) {
        return Result.success(qaService.history(id));
    }

    /** 对回答点赞/点踩 */
    @PostMapping("/{id}/messages/{messageId}/feedback")
    public Result<Void> feedback(@PathVariable Long id, @PathVariable Long messageId,
                                 @Valid @RequestBody MessageFeedbackRequest request) {
        qaService.feedback(id, messageId, request.getFeedback());
        return Result.success();
    }

    /** 把一条问答沉淀为文档末尾的补充章节（版本 +1 并重渲染） */
    @PostMapping("/{id}/supplements")
    public Result<Map<String, Object>> supplement(@PathVariable Long id,
                                                  @Valid @RequestBody SupplementRequest request) {
        return Result.success("已沉淀为补充章节", qaService.supplement(id, request.getMessageId()));
    }
}
