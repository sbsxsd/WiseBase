package com.wisebase.chat.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.wisebase.chat.client.KbSearchClient;
import com.wisebase.chat.dto.MessageVO;
import com.wisebase.chat.dto.SessionVO;
import com.wisebase.chat.entity.ChatMessage;
import com.wisebase.chat.entity.ChatSession;
import com.wisebase.chat.mapper.ChatMessageMapper;
import com.wisebase.chat.mapper.ChatSessionMapper;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.PageQuery;
import com.wisebase.common.result.PageResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 会话管理：创建（校验 kb 归属）/ 列表 / 消息历史 / 软删。
 * 所有查询按 user_id 隔离，越权一律按"会话不存在"返回。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionService {

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final KbSearchClient kbSearchClient;
    private final ObjectMapper objectMapper;

    /** 创建会话（绑定知识库，跨服务校验其存在与可见性） */
    public SessionVO create(Long kbId) {
        kbSearchClient.requireKb(kbId);
        ChatSession session = new ChatSession();
        session.setUserId(UserContext.getUserId());
        session.setKbId(kbId);
        session.setMessageCount(0);
        sessionMapper.insert(session);
        log.info("[会话] 创建成功 id={}, userId={}, kbId={}", session.getId(), session.getUserId(), kbId);
        return SessionVO.from(session);
    }

    /** 我的会话列表（按更新时间倒序分页；S4#44 防止会话多时一次全量返回） */
    public PageResult<SessionVO> list(PageQuery query) {
        Page<ChatSession> page = Page.of(query.getPageNum(), query.getPageSize());
        IPage<ChatSession> result = sessionMapper.selectPage(page,
                Wrappers.<ChatSession>lambdaQuery()
                        .eq(ChatSession::getUserId, UserContext.getUserId())
                        .orderByDesc(ChatSession::getUpdateTime));
        return PageResult.of(result.getRecords().stream().map(SessionVO::from).toList(),
                result.getTotal(), result.getCurrent(), result.getSize());
    }

    /** 会话消息历史（升序，ASSISTANT 消息的 refs 已解析） */
    public List<MessageVO> messages(Long sessionId) {
        requireOwned(sessionId);
        return messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                        .eq(ChatMessage::getSessionId, sessionId)
                        .orderByAsc(ChatMessage::getId))
                .stream().map(m -> MessageVO.from(m, objectMapper)).toList();
    }

    /** 删除会话（软删；消息物理保留，随会话隐藏） */
    public void delete(Long sessionId) {
        requireOwned(sessionId);
        sessionMapper.deleteById(sessionId);
        log.info("[会话] 删除成功 id={}", sessionId);
    }

    /** 归属校验：不存在或非当前用户的一律按 1301 返回，避免泄露存在性 */
    public ChatSession requireOwned(Long sessionId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || !session.getUserId().equals(UserContext.getUserId())) {
            throw new BusinessException(ErrorCode.SESSION_NOT_FOUND);
        }
        return session;
    }

    /** 会话轮次计数 +2（USER + ASSISTANT），原子累加，并发安全 */
    public void increaseMessageCount(Long sessionId, int delta) {
        sessionMapper.increaseMessageCount(sessionId, delta);
    }

    /** 首条消息摘要作为标题：仅当标题为空时写入，并发下先写入者生效 */
    public void updateTitleIfBlank(Long sessionId, String title) {
        sessionMapper.updateTitleIfBlank(sessionId, title);
    }

    /**
     * 消息反馈（赞/踩）：仅 ASSISTANT 消息可评，且必须属于当前用户的会话。
     * 落库结果后续作为检索调优的 badcase 数据源（W6 评测）。
     */
    public void feedback(Long messageId, Integer feedback) {
        if (feedback != 1 && feedback != -1) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "feedback 仅支持 1(赞) 或 -1(踩)");
        }
        ChatMessage message = messageMapper.selectById(messageId);
        if (message == null || !ChatMessage.ROLE_ASSISTANT.equals(message.getRole())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "消息不存在或不可评价");
        }
        sessionServiceOwn(message.getSessionId());
        message.setFeedback(feedback);
        messageMapper.updateById(message);
        log.info("[反馈] messageId={}, feedback={}", messageId, feedback);
    }

    private void sessionServiceOwn(Long sessionId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || !session.getUserId().equals(UserContext.getUserId())) {
            throw new BusinessException(ErrorCode.SESSION_NOT_FOUND);
        }
    }
}
