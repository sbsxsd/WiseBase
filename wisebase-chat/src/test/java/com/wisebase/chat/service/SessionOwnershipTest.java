package com.wisebase.chat.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.chat.client.KbSearchClient;
import com.wisebase.chat.entity.ChatMessage;
import com.wisebase.chat.entity.ChatSession;
import com.wisebase.chat.mapper.ChatMessageMapper;
import com.wisebase.chat.mapper.ChatSessionMapper;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * W8 收尾 P0-3：会话越权回归（双账号视角）。
 *
 * <p>会话按 user_id 隔离：alice 的会话对 bob 一律按"会话不存在"返回（1301），
 * 消息历史、删除、反馈三条链路都要拦；反馈还要求消息必须属于本人会话且为 ASSISTANT 角色。
 */
class SessionOwnershipTest {

    private static final Long ALICE = 100L;
    private static final Long BOB = 200L;
    private static final Long SESSION_ID = 30L;
    private static final Long MESSAGE_ID = 70L;

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private KbSearchClient kbSearchClient;
    private SessionService sessionService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // 纯单测无 MP 运行时：feedback 成功路径的 LambdaUpdateWrapper 需要实体列缓存
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), ChatMessage.class);
    }

    @BeforeEach
    void setUp() {
        sessionMapper = Mockito.mock(ChatSessionMapper.class);        messageMapper = Mockito.mock(ChatMessageMapper.class);
        kbSearchClient = Mockito.mock(KbSearchClient.class);
        sessionService = new SessionService(sessionMapper, messageMapper, kbSearchClient, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private void login(Long userId) {
        UserContext.set(new UserContext.LoginUser(userId, 1L, "u" + userId, "USER"));
    }

    private ChatSession aliceSession() {
        ChatSession session = new ChatSession();
        session.setId(SESSION_ID);
        session.setUserId(ALICE);
        session.setKbId(5L);
        session.setMessageCount(2);
        return session;
    }

    @Test
    void othersSessionMessagesRejected() {
        // bob 读 alice 的会话消息历史：按会话不存在返回
        when(sessionMapper.selectById(SESSION_ID)).thenReturn(aliceSession());
        login(BOB);

        BusinessException e = assertThrows(BusinessException.class,
                () -> sessionService.messages(SESSION_ID));
        assertEquals(ErrorCode.SESSION_NOT_FOUND.getCode(), e.getCode());
    }

    @Test
    void othersSessionDeleteRejectedWithoutTouchingDb() {
        // bob 删 alice 的会话：拒绝且不触达删除语句
        when(sessionMapper.selectById(SESSION_ID)).thenReturn(aliceSession());
        login(BOB);

        BusinessException e = assertThrows(BusinessException.class,
                () -> sessionService.delete(SESSION_ID));
        assertEquals(ErrorCode.SESSION_NOT_FOUND.getCode(), e.getCode());
        verify(sessionMapper, never()).deleteById(SESSION_ID);
    }

    @Test
    void ownSessionAccessible() {
        // alice 本人读写自己的会话正常
        when(sessionMapper.selectById(SESSION_ID)).thenReturn(aliceSession());
        when(messageMapper.selectList(any())).thenReturn(List.of());
        login(ALICE);

        assertDoesNotThrow(() -> sessionService.messages(SESSION_ID));
        assertDoesNotThrow(() -> sessionService.delete(SESSION_ID));
        verify(sessionMapper).deleteById(SESSION_ID);
    }

    @Test
    void feedbackOnOthersSessionRejected() {
        // bob 给 alice 会话里的 ASSISTANT 消息点赞：拒绝，且不写反馈
        ChatMessage message = new ChatMessage();
        message.setId(MESSAGE_ID);
        message.setSessionId(SESSION_ID);
        message.setRole(ChatMessage.ROLE_ASSISTANT);
        when(messageMapper.selectById(MESSAGE_ID)).thenReturn(message);
        when(sessionMapper.selectById(SESSION_ID)).thenReturn(aliceSession());
        login(BOB);

        BusinessException e = assertThrows(BusinessException.class,
                () -> sessionService.feedback(MESSAGE_ID, 1));
        assertEquals(ErrorCode.SESSION_NOT_FOUND.getCode(), e.getCode());
        verify(messageMapper, never()).update(any(), any());
    }

    @Test
    void feedbackOnlyForAssistantMessages() {
        // 本人会话里的 USER 消息不可评价
        ChatMessage message = new ChatMessage();
        message.setId(MESSAGE_ID);
        message.setSessionId(SESSION_ID);
        message.setRole(ChatMessage.ROLE_USER);
        when(messageMapper.selectById(MESSAGE_ID)).thenReturn(message);
        when(sessionMapper.selectById(SESSION_ID)).thenReturn(aliceSession());
        login(ALICE);

        assertEquals(ErrorCode.SESSION_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class,
                        () -> sessionService.feedback(MESSAGE_ID, 1)).getCode());
    }

    @Test
    void ownAssistantFeedbackAccepted() {
        // alice 评价自己会话的 ASSISTANT 消息：放行并落库
        ChatMessage message = new ChatMessage();
        message.setId(MESSAGE_ID);
        message.setSessionId(SESSION_ID);
        message.setRole(ChatMessage.ROLE_ASSISTANT);
        when(messageMapper.selectById(MESSAGE_ID)).thenReturn(message);
        when(sessionMapper.selectById(SESSION_ID)).thenReturn(aliceSession());
        login(ALICE);

        assertDoesNotThrow(() -> sessionService.feedback(MESSAGE_ID, -1));
        verify(messageMapper).update(any(), any());
    }

    @Test
    void createPropagatesKbAuthorizationFailure() {
        // 绑定他人 PRIVATE 知识库创建会话：KbSearchClient 的校验异常必须传播，会话不落库
        Mockito.doThrow(new BusinessException(ErrorCode.KB_NOT_FOUND)).when(kbSearchClient).requireKb(5L);
        login(BOB);

        assertEquals(ErrorCode.KB_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> sessionService.create(5L)).getCode());
        verify(sessionMapper, never()).insert(any(ChatSession.class));
    }
}
