package com.wisebase.teach.service;

import com.wisebase.teach.client.KbInternalClient;
import com.wisebase.teach.client.SafeWebFetcher;
import com.wisebase.teach.client.TavilySearchClient;
import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.dto.SourceRef;
import com.wisebase.teach.entity.TeachGoal;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.mapper.TeachSourceMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 权威检索打分与 URL 规范化回归（去重键与排序依据）。
 */
class ResearchServiceTest {

    @Test
    void canonicalizeDropsFragmentAndTrailingSlash() {
        assertEquals("https://docs.python.org/3/library/",
                ResearchService.canonicalize("https://docs.python.org/3/library/#section"));
        assertEquals("https://spring.io/", ResearchService.canonicalize("HTTPS://Spring.io"));
    }

    @Test
    void samePageWithDifferentFragmentDeduplicates() {
        assertEquals(ResearchService.canonicalize("https://nodejs.org/api/fs.html#a"),
                ResearchService.canonicalize("https://nodejs.org/api/fs.html#b"));
    }

    @Test
    void officialSourcesOutrankGenericPages() {
        double official = ResearchService.combinedScore(1, 0.6, LocalDate.now());
        double community = ResearchService.combinedScore(3, 0.6, LocalDate.now());
        double generic = ResearchService.combinedScore(4, 0.6, LocalDate.now());
        assertTrue(official > community && community > generic);
    }

    @Test
    void freshnessFavorsRecentPages() {
        double recent = ResearchService.combinedScore(1, 0.6, LocalDate.now().minusMonths(3));
        double old = ResearchService.combinedScore(1, 0.6, LocalDate.now().minusYears(3));
        assertTrue(recent > old);
        assertEquals(0.5, ResearchService.freshnessWeight(null), "未知发布时间取中性权重");
    }

    @Test
    void parsesIsoDateWithTimeSuffix() {
        assertEquals(LocalDate.of(2024, 5, 1), ResearchService.parseDate("2024-05-01T10:00:00"));
        assertEquals(null, ResearchService.parseDate("昨天"));
    }

    @Test
    void sourceKeyMatchesCitationRule() {
        String key = ResearchService.sourceKeyOf("https://example.com/a");
        assertTrue(key.startsWith("web-"), "与 CitationService.ensureSource 的键规则一致");
        assertEquals(4 + 64, key.length());
        assertEquals(key, ResearchService.sourceKeyOf("https://example.com/a"));
    }

    @Test
    void recentlyFetchedPageSkipsRefetchAndIngest() {
        TeachSourceMapper sourceMapper = mock(TeachSourceMapper.class);
        when(sourceMapper.selectCount(any())).thenReturn(1L);
        SafeWebFetcher fetcher = mock(SafeWebFetcher.class);
        WebSnapshotService snapshot = mock(WebSnapshotService.class);
        KbInternalClient kbClient = mock(KbInternalClient.class);
        ResearchService service = service(sourceMapper, fetcher, snapshot, kbClient);

        List<SourceRef> refs = service.research(goal(), section(), 9L, 8L, 1, 3);

        assertEquals(1, refs.size(), "7 天内抓取过的页面仍作为来源，但不再重新抓取");
        assertNull(refs.get(0).snapshotKey(), "复用来源不产生新快照");
        assertEquals("正文内容", refs.get(0).content(), "复用来源直接使用检索摘要");
        verify(fetcher, never()).fetch(any());
        verify(kbClient, never()).ensureResearchKb(any(), any());
        verify(kbClient, never()).ingestResearchDoc(any(), any(), any(), any(), any(), any());
    }

    @Test
    void fetchFailureDegradesToSnippetWithoutIngest() {
        TeachSourceMapper sourceMapper = mock(TeachSourceMapper.class);
        when(sourceMapper.selectCount(any())).thenReturn(0L);
        SafeWebFetcher fetcher = mock(SafeWebFetcher.class);
        when(fetcher.fetch(any())).thenThrow(new IllegalStateException("boom"));
        WebSnapshotService snapshot = mock(WebSnapshotService.class);
        KbInternalClient kbClient = mock(KbInternalClient.class);
        ResearchService service = service(sourceMapper, fetcher, snapshot, kbClient);

        List<SourceRef> refs = service.research(goal(), section(), 9L, 8L, 1, 3);

        assertEquals(1, refs.size());
        assertNull(refs.get(0).snapshotKey());
        assertEquals("正文内容", refs.get(0).content(), "抓取失败降级为检索摘要");
        verify(snapshot, never()).capture(any(), any(), any());
        verify(kbClient, never()).ensureResearchKb(any(), any());
        verify(kbClient, never()).ingestResearchDoc(any(), any(), any(), any(), any(), any());
    }

    @Test
    void fetchedPageIsIngestedIntoResearchKb() {
        TeachSourceMapper sourceMapper = mock(TeachSourceMapper.class);
        when(sourceMapper.selectCount(any())).thenReturn(0L);
        SafeWebFetcher fetcher = mock(SafeWebFetcher.class);
        when(fetcher.fetch(any())).thenReturn(new SafeWebFetcher.FetchedPage(
                java.net.URI.create("https://example.com/a"), 200, "text/html",
                "<html><body><article>" + "长".repeat(300) + "</article></body></html>"));
        WebSnapshotService snapshot = mock(WebSnapshotService.class);
        when(snapshot.capture(any(), any(), any())).thenReturn("teach/snapshot/2/abc.html");
        KbInternalClient kbClient = mock(KbInternalClient.class);
        when(kbClient.ensureResearchKb(any(), any())).thenReturn(66L);
        ResearchService service = service(sourceMapper, fetcher, snapshot, kbClient);

        List<SourceRef> refs = service.research(goal(), section(), 9L, 8L, 1, 3);

        assertEquals(1, refs.size());
        assertEquals("teach/snapshot/2/abc.html", refs.get(0).snapshotKey());
        verify(kbClient).ensureResearchKb(2L, 3L);
        verify(kbClient).ingestResearchDoc(Mockito.eq(2L), Mockito.eq(3L), Mockito.eq(66L),
                any(), any(), any());
    }

    /** 组装被测服务：Tavily 返回单条候选，LLM 不可用时检索式退化为标题拼接 */
    private ResearchService service(TeachSourceMapper sourceMapper, SafeWebFetcher fetcher,
                                    WebSnapshotService snapshot, KbInternalClient kbClient) {
        TeachProperties props = new TeachProperties();
        props.getResearch().setApiKey("test-key");
        props.getResearch().setMaxFetchPerSection(2);
        TavilySearchClient tavily = mock(TavilySearchClient.class);
        when(tavily.available()).thenReturn(true);
        when(tavily.search(any(), anyInt(), any())).thenReturn(List.of(new TavilySearchClient.SearchResult(
                "示例页面", "https://example.com/a", "正文内容", 0.9, "2024-05-01")));
        AuthorityService authority = mock(AuthorityService.class);
        when(authority.levelOfHost(any())).thenReturn(1);
        when(authority.domains()).thenReturn(List.of());
        LlmService llm = mock(LlmService.class);
        when(llm.complete(any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("llm 不可用"));
        return new ResearchService(props, tavily, authority, llm, fetcher, snapshot, sourceMapper, kbClient);
    }

    private TeachGoal goal() {
        TeachGoal goal = new TeachGoal();
        goal.setTenantId(2L);
        goal.setUserId(3L);
        return goal;
    }

    private TeachLessonSection section() {
        TeachLessonSection section = new TeachLessonSection();
        section.setTitle("Spring Boot 入门");
        section.setObjective("理解自动配置");
        return section;
    }
}
