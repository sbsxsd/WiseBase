package com.wisebase.teach.service;

import com.wisebase.teach.dto.SourceRef;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachSource;
import com.wisebase.teach.mapper.TeachGoalSourceMapper;
import com.wisebase.teach.mapper.TeachLessonCitationMapper;
import com.wisebase.teach.mapper.TeachSourceMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 引用溯源 [Sn] 标记解析规则回归（SEC-07 白名单校验的数据来源）。
 */
class CitationServiceTest {

    private final CitationService citationService = new CitationService(null, null, null);

    @Test
    void parsesPlainMarkers() {
        assertEquals(java.util.Set.of(1, 2, 3),
                citationService.parseCitationIndices("开头[S1]中间[S2]结尾[S3]"));
    }

    @Test
    void deduplicatesMarkers() {
        assertEquals(java.util.Set.of(1), citationService.parseCitationIndices("[S1][S1][S1]"));
    }

    @Test
    void ignoresInvalidMarkers() {
        assertTrue(citationService.parseCitationIndices("[SA][S][S1x][S-1]").isEmpty(), "非法序号一律忽略");
    }

    @Test
    void emptyOrNullContentYieldsEmpty() {
        assertTrue(citationService.parseCitationIndices("").isEmpty());
        assertTrue(citationService.parseCitationIndices(null).isEmpty());
    }

    @Test
    void webSourceRecordsSnapshotKey() {
        TeachSourceMapper sourceMapper = mock(TeachSourceMapper.class);
        TeachGoalSourceMapper goalSourceMapper = mock(TeachGoalSourceMapper.class);
        TeachLessonCitationMapper citationMapper = mock(TeachLessonCitationMapper.class);
        when(sourceMapper.selectOne(any())).thenReturn(null);
        when(sourceMapper.insert(any(TeachSource.class))).thenAnswer(invocation -> {
            ((TeachSource) invocation.getArgument(0)).setId(99L);
            return 1;
        });
        when(goalSourceMapper.selectOne(any())).thenReturn(null);
        when(citationMapper.selectOne(any())).thenReturn(null);

        CitationService service = new CitationService(sourceMapper, goalSourceMapper, citationMapper);
        service.persist(lesson(), 10L, "正文[S1]", List.of(webRef("teach/snapshot/2/abc.html")));

        ArgumentCaptor<TeachSource> captor = ArgumentCaptor.forClass(TeachSource.class);
        verify(sourceMapper).insert(captor.capture());
        assertEquals("teach/snapshot/2/abc.html", captor.getValue().getSnapshotKey(), "新来源应落库快照地址");
    }

    @Test
    void existingWebSourceWithoutSnapshotIsBackfilled() {
        TeachSourceMapper sourceMapper = mock(TeachSourceMapper.class);
        TeachGoalSourceMapper goalSourceMapper = mock(TeachGoalSourceMapper.class);
        TeachLessonCitationMapper citationMapper = mock(TeachLessonCitationMapper.class);
        TeachSource existing = new TeachSource();
        existing.setId(5L);
        existing.setSourceType("WEB");
        when(sourceMapper.selectOne(any())).thenReturn(existing);
        when(goalSourceMapper.selectOne(any())).thenReturn(null);
        when(citationMapper.selectOne(any())).thenReturn(null);

        CitationService service = new CitationService(sourceMapper, goalSourceMapper, citationMapper);
        service.persist(lesson(), 10L, "正文[S1]", List.of(webRef("teach/snapshot/2/abc.html")));

        verify(sourceMapper, never()).insert(any(TeachSource.class));
        ArgumentCaptor<TeachSource> captor = ArgumentCaptor.forClass(TeachSource.class);
        verify(sourceMapper).updateById(captor.capture());
        assertEquals("teach/snapshot/2/abc.html", captor.getValue().getSnapshotKey(), "历史来源应补齐快照地址");
    }

    private TeachLesson lesson() {
        TeachLesson lesson = new TeachLesson();
        lesson.setId(1L);
        lesson.setTenantId(2L);
        lesson.setGoalId(3L);
        return lesson;
    }

    private SourceRef webRef(String snapshotKey) {
        return SourceRef.web(1, "示例页面", "https://example.com/a", "https://example.com/a",
                "example.com", 1, "网页正文", 0.9, null, snapshotKey);
    }
}
