package com.wisebase.chat.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.chat.client.KbSearchClient;
import com.wisebase.chat.dto.ChatRequest;
import com.wisebase.chat.dto.RefVO;
import com.wisebase.chat.entity.ChatMessage;
import com.wisebase.chat.entity.ChatSession;
import com.wisebase.chat.mapper.ChatMessageMapper;
import com.wisebase.common.util.TokenEstimator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * RAG 问答核心（SSE 流式）：检索 Top5 → 组装 Prompt（引用标号 + 防幻觉）→ LLM 流式生成
 * → SSE 逐 Token 推送 → 流结束异步落库（含引用溯源 JSON + 延迟指标）。
 *
 * <p>SSE 事件协议：
 * <pre>
 * start {userMessageId}                                开始（检索已完成）
 * refs  [ {chunkId,docName,seq,score}... ]             引用列表（LLM 生成前推，前端可先渲染）
 * delta {text}                                         逐 Token 增量
 * done  {messageId,model,inputTokens,outputTokens,latencyMs,firstTokenMs}
 * error {message}                                      任何阶段失败
 * </pre>
 *
 * <p>多轮记忆：取最近 6 条（3 轮）消息直接拼入 Prompt，W6 做 Query 改写/指代消解。
 * 流式拿不到 usage，Token 数用 TokenEstimator 估算（W7 接真实计量）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagChatService {

    /** 拼入 Prompt 的历史消息条数（3 轮对话） */
    private static final int HISTORY_LIMIT = 6;

    /** 检索条数：RRF 融合后 Top5 */
    private static final int SEARCH_TOP_K = 5;

    private static final String FALLBACK_MODEL = "deepseek-ai/DeepSeek-V3";

    /** SSE 连接超时：长回答 + 网络抖动预留 */
    private static final long SSE_TIMEOUT_MS = 120_000L;

    private final SessionService sessionService;
    private final ChatMessageMapper messageMapper;
    private final KbSearchClient kbSearchClient;
    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;

    /**
     * 流式问答。同步段（校验/落库/检索）在请求线程完成，失败直接抛给全局异常处理；
     * 流式段在 Reactor 线程回调，事件推送给客户端，结束/异常时异步落库。
     */
    public SseEmitter streamAsk(Long sessionId, ChatRequest request) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        ChatMessage userMsg;
        List<RefVO> refs;
        String prompt;
        ChatSession session;
        try {
            session = sessionService.requireOwned(sessionId);
            String question = request.getQuestion().trim();
            List<ChatMessage> history = recentHistory(sessionId);
            userMsg = saveMessage(sessionId, ChatMessage.ROLE_USER, question,
                    null, null, null, null, null, null);
            refs = kbSearchClient.search(session.getKbId(), question, SEARCH_TOP_K);
            prompt = buildPrompt(refs, history, question);
        } catch (Exception e) {
            // 同步段失败：发 error 事件（若连接尚可用），并结束
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            sendEvent(emitter, "error", Map.of("message", msg));
            emitter.complete();
            log.warn("[流式问答] 前置阶段失败 sessionId={}, 原因={}", sessionId, msg);
            return emitter;
        }

        sendEvent(emitter, "start", Map.of("userMessageId", userMsg.getId()));
        sendEvent(emitter, "refs", refs);

        long startAt = System.currentTimeMillis();
        StringBuilder full = new StringBuilder();
        AtomicLong firstTokenAt = new AtomicLong(0);
        AtomicBoolean persisted = new AtomicBoolean(false);

        Disposable disposable = chatClient.prompt().user(prompt).stream().content()
                .subscribe(
                        delta -> {
                            firstTokenAt.compareAndSet(0, System.currentTimeMillis());
                            full.append(delta);
                            sendEvent(emitter, "delta", Map.of("text", delta));
                        },
                        err -> {
                            // 流式段异常：不落 ASSISTANT 消息（用户消息保留，可重新提问），计数不计
                            String msg = err.getMessage() == null
                                    ? err.getClass().getSimpleName() : err.getMessage();
                            sendEvent(emitter, "error", Map.of("message", msg));
                            emitter.complete();
                            log.error("[流式问答] 生成失败 sessionId={}", sessionId, err);
                        },
                        () -> {
                            // 流正常结束：异步落库 + done 事件
                            if (persisted.compareAndSet(false, true)) {
                                ChatMessage aiMsg = persistAssistant(session, sessionId, userMsg,
                                        refs, full.toString(), startAt, firstTokenAt.get());
                                if (aiMsg != null) {
                                    sendEvent(emitter, "done", doneData(aiMsg));
                                }
                            }
                            emitter.complete();
                        });

        // 客户端断开/超时：取消上游订阅，已生成内容照常落库
        emitter.onCompletion(() -> disposable.dispose());
        emitter.onTimeout(() -> {
            if (persisted.compareAndSet(false, true)) {
                ChatMessage aiMsg = persistAssistant(session, sessionId, userMsg,
                        refs, full.toString(), startAt, firstTokenAt.get());
                if (aiMsg != null) {
                    sendEvent(emitter, "done", doneData(aiMsg));
                }
            }
            emitter.complete();
        });
        return emitter;
    }

    /** done 事件数据（HashMap 允许 firstTokenMs 为 null——流未产出任何 Token 时） */
    private Map<String, Object> doneData(ChatMessage aiMsg) {
        Map<String, Object> done = new HashMap<>();
        done.put("messageId", aiMsg.getId());
        done.put("model", aiMsg.getModel());
        done.put("inputTokens", aiMsg.getInputTokens());
        done.put("outputTokens", aiMsg.getOutputTokens());
        done.put("latencyMs", aiMsg.getLatencyMs());
        done.put("firstTokenMs", aiMsg.getFirstTokenMs());
        return done;
    }

    /** 流结束/连接中断后落库 ASSISTANT 消息并更新会话，返回落库后的消息 */
    private ChatMessage persistAssistant(ChatSession session, Long sessionId, ChatMessage userMsg,
                                         List<RefVO> refs, String answer, long startAt, long firstTokenAt) {
        try {
            long latency = System.currentTimeMillis() - startAt;
            Integer firstToken = firstTokenAt > 0 ? (int) (firstTokenAt - startAt) : null;
            String answerText = answer.isBlank() ? "（生成中断，无内容返回）" : answer;
            ChatMessage aiMsg = saveMessage(sessionId, ChatMessage.ROLE_ASSISTANT, answerText,
                    toJson(refs), FALLBACK_MODEL,
                    TokenEstimator.estimate(buildPrompt(refs, recentHistory(sessionId), "")),
                    TokenEstimator.estimate(answerText), (int) latency, firstToken);
            session.setMessageCount(session.getMessageCount() + 2);
            if (session.getTitle() == null || session.getTitle().isBlank()) {
                String q = userMsg.getContent();
                session.setTitle(q.length() <= 20 ? q : q.substring(0, 20));
            }
            sessionService.updateSession(session);
            log.info("[流式问答] 完成 sessionId={}, 输出{}字, 首token={}ms, 总耗时={}ms",
                    sessionId, answerText.length(), firstToken, latency);
            return aiMsg;
        } catch (Exception e) {
            log.error("[流式问答] 落库失败 sessionId={}", sessionId, e);
            return null;
        }
    }

    /** 最近 HISTORY_LIMIT 条历史（升序返回） */
    private List<ChatMessage> recentHistory(Long sessionId) {
        List<ChatMessage> history = new ArrayList<>(messageMapper.selectList(
                Wrappers.<ChatMessage>lambdaQuery()
                        .eq(ChatMessage::getSessionId, sessionId)
                        .orderByDesc(ChatMessage::getId)
                        .last("LIMIT " + HISTORY_LIMIT)));
        Collections.reverse(history);
        return history;
    }

    /**
     * Prompt 模板：防幻觉指令 + 编号资料 + 对话历史 + 问题。
     * 引用标号 [1][2] 与 refs 下标一一对应，前端点击可回溯切片原文。
     */
    private String buildPrompt(List<RefVO> refs, List<ChatMessage> history, String question) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是企业知识库助手。请仅根据下方【资料】回答用户问题；资料不足以回答时，")
                .append("明确回答\"知识库中暂无相关内容\"，禁止编造。")
                .append("回答中用 [1][2] 这样的标号注明引用了哪条资料。\n\n【资料】\n");
        for (int i = 0; i < refs.size(); i++) {
            RefVO ref = refs.get(i);
            sb.append('[').append(i + 1).append("] (来源: ")
                    .append(ref.getDocName() == null ? "未知文档" : ref.getDocName())
                    .append(" 第").append(ref.getSeq() == null ? 0 : ref.getSeq()).append("段)\n")
                    .append(ref.getContent()).append("\n\n");
        }
        if (!history.isEmpty()) {
            sb.append("【对话历史】\n");
            for (ChatMessage m : history) {
                sb.append(ChatMessage.ROLE_USER.equals(m.getRole()) ? "用户: " : "助手: ")
                        .append(m.getContent()).append('\n');
            }
        }
        sb.append("\n【问题】").append(question);
        return sb.toString();
    }

    private ChatMessage saveMessage(Long sessionId, String role, String content, String refs,
                                    String model, Integer inputTokens, Integer outputTokens,
                                    Integer latencyMs, Integer firstTokenMs) {
        ChatMessage msg = new ChatMessage();
        msg.setSessionId(sessionId);
        msg.setRole(role);
        msg.setContent(content);
        msg.setRefs(refs);
        msg.setModel(model);
        msg.setInputTokens(inputTokens);
        msg.setOutputTokens(outputTokens);
        msg.setLatencyMs(latencyMs);
        msg.setFirstTokenMs(firstTokenMs);
        messageMapper.insert(msg);
        return msg;
    }

    private String toJson(List<RefVO> refs) {
        try {
            return objectMapper.writeValueAsString(refs);
        } catch (Exception e) {
            log.warn("[问答] refs 序列化失败，溯源将缺失: {}", e.getMessage());
            return null;
        }
    }

    /** SSE 事件发送：失败仅告警（客户端已断开的常见场景），不打断生成与落库 */
    private void sendEvent(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (Exception e) {
            log.warn("[SSE] 事件 {} 发送失败（客户端可能已断开）: {}", event, e.getMessage());
        }
    }
}
