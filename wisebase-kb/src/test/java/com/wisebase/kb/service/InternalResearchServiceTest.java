package com.wisebase.kb.service;

import com.wisebase.common.exception.BusinessException;
import com.wisebase.kb.dto.ResearchDocVO;
import com.wisebase.kb.dto.ResearchIngestRequest;
import com.wisebase.kb.dto.ResearchKbVO;
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.entity.KnowledgeBase;
import com.wisebase.kb.enums.DocType;
import com.wisebase.kb.enums.KbType;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.mapper.KnowledgeBaseMapper;
import com.wisebase.kb.mq.DocMessageSender;
import com.wisebase.kb.service.KnowledgeBaseService;
import com.wisebase.kb.storage.MinioStorageService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 研究素材库建库/入库规则回归：幂等去重与来源键。
 */
class InternalResearchServiceTest {

    private final KnowledgeBaseMapper kbMapper = mock(KnowledgeBaseMapper.class);
    private final KbDocumentMapper docMapper = mock(KbDocumentMapper.class);
    private final KnowledgeBaseService kbService = mock(KnowledgeBaseService.class);
    private final MinioStorageService storage = mock(MinioStorageService.class);
    private final DocMessageSender sender = mock(DocMessageSender.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);

    private final InternalResearchService service =
            new InternalResearchService(kbMapper, docMapper, kbService, storage, sender, tx);

    @Test
    void ensureResearchKbReturnsExistingWithoutInsert() {
        when(kbMapper.selectOne(any())).thenReturn(researchKb(10L));

        ResearchKbVO vo = service.ensureResearchKb(2L, 3L);

        assertEquals(10L, vo.kbId());
        assertTrue(vo.reused(), "库已存在时不应重复建库");
        verify(kbMapper, never()).insert(any(KnowledgeBase.class));
    }

    @Test
    void ensureResearchKbCreatesWhenMissing() {
        when(kbMapper.selectOne(any())).thenReturn(null);
        when(kbMapper.insert(any(KnowledgeBase.class))).thenAnswer(inv -> {
            ((KnowledgeBase) inv.getArgument(0)).setId(11L);
            return 1;
        });

        ResearchKbVO vo = service.ensureResearchKb(2L, 3L);

        assertEquals(11L, vo.kbId());
        assertTrue(!vo.reused());
        ArgumentCaptor<KnowledgeBase> captor = ArgumentCaptor.forClass(KnowledgeBase.class);
        verify(kbMapper).insert(captor.capture());
        assertEquals(KbType.RESEARCH, captor.getValue().getKbType());
        assertEquals("TENANT", captor.getValue().getVisibility());
    }

    @Test
    void ingestReusesExistingSourceKeyDocument() {
        when(kbMapper.selectById(10L)).thenReturn(researchKb(10L));
        KbDocument existing = new KbDocument();
        existing.setId(88L);
        when(docMapper.selectOne(any())).thenReturn(existing);

        ResearchDocVO vo = service.ingestDocument(2L, 3L, request());

        assertEquals(88L, vo.docId());
        assertTrue(vo.reused(), "同一 URL 重复入库应复用已有文档");
        verify(storage, never()).upload(any(), any(), any(Long.class), any());
        verify(sender, never()).sendParse(any());
    }

    @Test
    void ingestNewDocumentUploadsSlicesAndIndexes() {
        when(kbMapper.selectById(10L)).thenReturn(researchKb(10L));
        when(docMapper.selectOne(any())).thenReturn(null);
        when(docMapper.insert(any(KbDocument.class))).thenAnswer(inv -> {
            ((KbDocument) inv.getArgument(0)).setId(77L);
            return 1;
        });
        runTransaction();

        ResearchDocVO vo = service.ingestDocument(2L, 3L, request());

        assertEquals(77L, vo.docId());
        assertTrue(!vo.reused());
        ArgumentCaptor<KbDocument> captor = ArgumentCaptor.forClass(KbDocument.class);
        verify(docMapper).insert(captor.capture());
        assertEquals(DocType.MD, captor.getValue().getDocType());
        assertEquals("官方指南 title.md", captor.getValue().getDocName(), "非法字符替换为空格并压缩连续空白");
        assertTrue(captor.getValue().getSourceKey().startsWith("web-"));
        assertEquals("https://example.com/guide", captor.getValue().getSourceUrl());
        verify(storage).upload(any(), any(), any(Long.class), any());
        verify(kbService).changeDocCount(10L, 1);
        verify(sender).sendParse(77L);
    }

    @Test
    void ingestRejectsNonResearchKb() {
        KnowledgeBase userKb = researchKb(20L);
        userKb.setKbType(KbType.USER);
        when(kbMapper.selectById(20L)).thenReturn(userKb);

        ResearchIngestRequest req = request();
        req.setKbId(20L);
        assertThrows(BusinessException.class, () -> service.ingestDocument(2L, 3L, req));
    }

    @Test
    void ingestMarksFailedWhenParseDispatchFails() {
        when(kbMapper.selectById(10L)).thenReturn(researchKb(10L));
        when(docMapper.selectOne(any())).thenReturn(null);
        when(docMapper.insert(any(KbDocument.class))).thenAnswer(inv -> {
            ((KbDocument) inv.getArgument(0)).setId(77L);
            return 1;
        });
        runTransaction();
        doThrow(new RuntimeException("broker down")).when(sender).sendParse(any());

        ResearchDocVO vo = service.ingestDocument(2L, 3L, request());

        assertEquals(77L, vo.docId());
        verify(docMapper).markFailed(eq(77L), contains("解析任务投递失败"));
    }

    @SuppressWarnings("unchecked")
    private void runTransaction() {
        doAnswer(inv -> {
            ((Consumer<TransactionStatus>) inv.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
    }

    private ResearchIngestRequest request() {
        ResearchIngestRequest req = new ResearchIngestRequest();
        req.setKbId(10L);
        req.setTitle("官方指南<title>");
        req.setUrl("https://example.com/guide");
        req.setContent("# 指南\n这是清洗后的网页正文内容。");
        return req;
    }

    private KnowledgeBase researchKb(Long id) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(id);
        kb.setTenantId(2L);
        kb.setKbType(KbType.RESEARCH);
        return kb;
    }
}
