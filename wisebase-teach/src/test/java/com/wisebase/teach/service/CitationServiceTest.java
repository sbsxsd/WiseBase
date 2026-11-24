package com.wisebase.teach.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
