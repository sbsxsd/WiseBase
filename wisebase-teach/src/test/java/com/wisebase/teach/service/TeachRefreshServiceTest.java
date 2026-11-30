package com.wisebase.teach.service;

import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.dto.CitationVO;
import com.wisebase.teach.dto.RefreshCheckVO;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.entity.TeachSource;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.mapper.TeachSourceMapper;
import com.wisebase.teach.util.JsonUtils;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 增量更新提醒纯逻辑回归：过期判定、跨章节聚合、无抓取时间来源跳过、开关关闭。
 */
class TeachRefreshServiceTest {

    private final TeachLessonService lessonService = mock(TeachLessonService.class);
    private final TeachLessonSectionMapper sectionMapper = mock(TeachLessonSectionMapper.class);
    private final TeachSourceMapper sourceMapper = mock(TeachSourceMapper.class);
    private final TeachProperties properties = new TeachProperties();

    private final TeachRefreshService service =
            new TeachRefreshService(lessonService, sectionMapper, sourceMapper, properties);

    private final LocalDateTime now = LocalDateTime.of(2026, 11, 30, 12, 0);

    @Test
    void flagsWebSourcesOlderThanThreshold() {
        TeachLesson lesson = lesson();
        when(sectionMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
                section(1, citation(101L)))));
        when(sourceMapper.selectById(101L)).thenReturn(
                webSource(101L, 9L, now.minusDays(45)));

        List<RefreshCheckVO.StaleSource> stale = service.findStaleSources(lesson, now, 30);
        assertEquals(1, stale.size());
        assertEquals(45, stale.get(0).getDaysOld());
        assertEquals(List.of(1), stale.get(0).getSectionSeqs());
    }

    @Test
    void skipsFreshAndDatelessSources() {
        TeachLesson lesson = lesson();
        when(sectionMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
                section(1, citation(101L), citation(102L), citation(103L)))));
        when(sourceMapper.selectById(101L)).thenReturn(webSource(101L, 9L, now.minusDays(10)));
        when(sourceMapper.selectById(102L)).thenReturn(webSource(102L, 9L, null));
        when(sourceMapper.selectById(103L)).thenReturn(webSource(103L, 88L, now.minusDays(99)));

        List<RefreshCheckVO.StaleSource> stale = service.findStaleSources(lesson, now, 30);
        assertTrue(stale.isEmpty(), "新鲜来源/无抓取时间/跨租户来源都不提醒");
    }

    @Test
    void aggregatesSectionsPerSource() {
        TeachLesson lesson = lesson();
        when(sectionMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
                section(1, citation(101L)),
                section(2, citation(101L)),
                section(3, citation(101L)))));
        when(sourceMapper.selectById(101L)).thenReturn(webSource(101L, 9L, now.minusDays(60)));

        List<RefreshCheckVO.StaleSource> stale = service.findStaleSources(lesson, now, 30);
        assertEquals(1, stale.size(), "同来源跨章节聚合为一条");
        assertEquals(List.of(1, 2, 3), stale.get(0).getSectionSeqs());
    }

    @Test
    void checkDisabledReturnsEmpty() {
        properties.getRefresh().setEnabled(false);
        when(lessonService.requireOwned(1L)).thenReturn(lesson());
        when(sectionMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
                section(1, citation(101L)))));
        when(sourceMapper.selectById(101L)).thenReturn(webSource(101L, 9L, now.minusDays(99)));

        RefreshCheckVO vo = service.check(1L);
        assertFalse(vo.isStale());
        assertEquals(0, vo.getStaleCount());
        assertEquals(30, vo.getStaleDays(), "阈值回显给前端");
    }

    @Test
    void checkAggregatesAndSetsStale() {
        properties.getRefresh().setEnabled(true);
        when(lessonService.requireOwned(1L)).thenReturn(lesson());
        when(sectionMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
                section(2, citation(101L)))));
        when(sourceMapper.selectById(101L)).thenReturn(webSource(101L, 9L, now.minusDays(31)));

        RefreshCheckVO vo = service.check(1L);
        assertTrue(vo.isStale());
        assertEquals(1, vo.getStaleCount());
        assertEquals(101L, vo.getSources().get(0).getSourceId());
    }

    private TeachLesson lesson() {
        TeachLesson lesson = new TeachLesson();
        lesson.setId(1L);
        lesson.setTenantId(9L);
        lesson.setUserId(1L);
        lesson.setVersion(1);
        return lesson;
    }

    private TeachLessonSection section(int seq, CitationVO... citations) {
        TeachLessonSection section = new TeachLessonSection();
        section.setId((long) seq);
        section.setLessonId(1L);
        section.setVersion(1);
        section.setSeq(seq);
        section.setStatus("DONE");
        List<CitationVO> list = new ArrayList<>();
        for (CitationVO citation : citations) {
            list.add(citation);
        }
        section.setCitations(JsonUtils.toJson(list));
        return section;
    }

    private CitationVO citation(long sourceId) {
        CitationVO citation = new CitationVO();
        citation.setIndex(1);
        citation.setSourceId(sourceId);
        citation.setDocName("来源" + sourceId);
        return citation;
    }

    private TeachSource webSource(long id, long tenantId, LocalDateTime fetchedAt) {
        TeachSource source = new TeachSource();
        source.setId(id);
        source.setTenantId(tenantId);
        source.setSourceType("WEB");
        source.setTitle("来源" + id);
        source.setUrl("https://example.com/" + id);
        source.setFetchedAt(fetchedAt);
        return source;
    }
}
