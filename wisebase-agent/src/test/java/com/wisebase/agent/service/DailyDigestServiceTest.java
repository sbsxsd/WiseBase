package com.wisebase.agent.service;

import com.wisebase.agent.client.DigestFeedClient;
import com.wisebase.agent.client.DigestFeedClient.FeedItem;
import com.wisebase.agent.client.KbInternalDigestClient;
import com.wisebase.agent.config.DigestProperties;
import com.wisebase.agent.mapper.DailyDigestMapper;
import com.wisebase.agent.mapper.TenantQuotaMapper;
import com.wisebase.common.lock.RedisLock;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 简报 Prompt 组装单测：不触网、不调模型。
 */
class DailyDigestServiceTest {

    private DailyDigestService service() {
        return new DailyDigestService(
                new DigestProperties(),
                mock(DigestFeedClient.class),
                mock(KbInternalDigestClient.class),
                mock(DailyDigestMapper.class),
                mock(ChatClient.class),
                mock(RedisLock.class),
                mock(TenantQuotaMapper.class));
    }

    @Test
    void promptContainsDateCountAndItemDetails() {
        List<FeedItem> items = List.of(
                new FeedItem("标题一", "https://example.com/a", "摘要一", Instant.parse("2026-12-09T08:00:00Z")),
                new FeedItem("标题二", "https://example.com/b", "", null));

        String prompt = service().buildUserPrompt(LocalDate.of(2026, 12, 10), items);

        assertTrue(prompt.contains("日期：2026-12-10"));
        assertTrue(prompt.contains("素材（共 2 条）"));
        assertTrue(prompt.contains("[1] 标题一"));
        assertTrue(prompt.contains("来源：https://example.com/a"));
        assertTrue(prompt.contains("摘要：摘要一"));
        // 空摘要不输出摘要行
        assertFalse(prompt.contains("摘要：\n"));
    }
}
