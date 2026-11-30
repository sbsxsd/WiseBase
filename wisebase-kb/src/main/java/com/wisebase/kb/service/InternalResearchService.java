package com.wisebase.kb.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.kb.dto.ResearchDocVO;
import com.wisebase.kb.dto.ResearchIngestRequest;
import com.wisebase.kb.dto.ResearchKbVO;
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.entity.KnowledgeBase;
import com.wisebase.kb.enums.DocStatus;
import com.wisebase.kb.enums.DocType;
import com.wisebase.kb.enums.KbType;
import com.wisebase.kb.enums.SliceStrategyType;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.mapper.KnowledgeBaseMapper;
import com.wisebase.kb.mq.DocMessageSender;
import com.wisebase.kb.service.KnowledgeBaseService;
import com.wisebase.kb.storage.MinioStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * 教学研究素材库内部服务（P1-B）：建库与网页素材入库。
 *
 * <p>建库：每个租户保证存在一个 RESEARCH 类型知识库（用户侧列表不可见，仅内部链路可检索）。
 * 入库：清洗后的网页正文按 .md 上传对象存储并落文档记录，复用既有
 * 解析→切片→索引 MQ 管道；以 source_key（web-{sha256(url)}）做幂等去重，
 * 同一 URL 重复入库直接返回已有文档，不重复切片索引。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InternalResearchService {

    private static final String RESEARCH_KB_NAME = "教学研究素材库";
    private static final String RESEARCH_KB_DESC = "权威检索抓取的网页素材，由教学服务内部维护";
    private static final String DEFAULT_EMBEDDING_MODEL = "BAAI/bge-m3";
    /** 文档名最大长度，超长截主干保留 .md 后缀 */
    private static final int MAX_DOC_NAME = 200;

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KbDocumentMapper documentMapper;
    private final KnowledgeBaseService knowledgeBaseService;
    private final MinioStorageService storageService;
    private final DocMessageSender docMessageSender;
    private final TransactionTemplate transactionTemplate;

    /**
     * 确保租户存在研究素材库，返回其 ID。
     * 极端并发下可能各建一个库，不影响功能（检索会同时覆盖），此处不做分布式锁。
     */
    public ResearchKbVO ensureResearchKb(Long tenantId, Long userId) {
        if (tenantId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        KnowledgeBase existing = knowledgeBaseMapper.selectOne(Wrappers.<KnowledgeBase>lambdaQuery()
                .eq(KnowledgeBase::getTenantId, tenantId)
                .eq(KnowledgeBase::getKbType, KbType.RESEARCH)
                .last("LIMIT 1"));
        if (existing != null) {
            return new ResearchKbVO(existing.getId(), true);
        }
        KnowledgeBase kb = new KnowledgeBase();
        kb.setTenantId(tenantId);
        kb.setOwnerId(userId == null ? 0L : userId);
        kb.setName(RESEARCH_KB_NAME);
        kb.setDescription(RESEARCH_KB_DESC);
        kb.setEmbeddingModel(DEFAULT_EMBEDDING_MODEL);
        kb.setSliceStrategy(SliceStrategyType.RECURSIVE);
        kb.setSliceSize(512);
        kb.setSliceOverlap(64);
        kb.setVisibility("TENANT");
        kb.setKbType(KbType.RESEARCH);
        kb.setDocCount(0);
        knowledgeBaseMapper.insert(kb);
        log.info("[研究素材库] 建库成功 kbId={}, tenantId={}", kb.getId(), tenantId);
        return new ResearchKbVO(kb.getId(), false);
    }

    /**
     * 网页素材入库：同一租户同一 URL 只保留一份文档，重复请求复用已有文档。
     *
     * @throws BusinessException 素材库不存在或跨租户
     */
    public ResearchDocVO ingestDocument(Long tenantId, Long userId, ResearchIngestRequest request) {
        KnowledgeBase kb = knowledgeBaseMapper.selectById(request.getKbId());
        if (kb == null || !kb.getTenantId().equals(tenantId) || !KbType.RESEARCH.equals(kb.getKbType())) {
            // 跨租户/非研究库一律按不存在处理，避免内部接口被当作任意写入口
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        String sourceKey = "web-" + sha256(request.getUrl());
        KbDocument existing = documentMapper.selectOne(Wrappers.<KbDocument>lambdaQuery()
                .eq(KbDocument::getTenantId, tenantId)
                .eq(KbDocument::getSourceKey, sourceKey)
                .last("LIMIT 1"));
        if (existing != null) {
            log.info("[研究素材库] 命中已入库素材，复用 docId={}, url={}", existing.getId(), request.getUrl());
            return new ResearchDocVO(existing.getId(), true);
        }

        String objectKey = tenantId + "/" + kb.getId() + "/research-" + sha256(request.getUrl()) + ".md";
        byte[] bytes = request.getContent().getBytes(StandardCharsets.UTF_8);
        // 先落对象存储再写库，与用户上传保持同一顺序，避免"有记录没文件"
        storageService.upload(objectKey, new ByteArrayInputStream(bytes), bytes.length, "text/markdown");

        KbDocument document = new KbDocument();
        document.setKbId(kb.getId());
        document.setTenantId(tenantId);
        document.setDocName(buildDocName(request.getTitle()));
        document.setDocType(DocType.MD);
        document.setObjectKey(objectKey);
        document.setSourceUrl(request.getUrl());
        document.setSourceKey(sourceKey);
        document.setFileSize((long) bytes.length);
        document.setStatus(DocStatus.UPLOADED);
        document.setChunkCount(0);
        document.setRetryCount(0);
        document.setVersion(1);
        transactionTemplate.executeWithoutResult(tx -> {
            documentMapper.insert(document);
            knowledgeBaseService.changeDocCount(kb.getId(), 1);
        });
        log.info("[研究素材库] 入库成功 docId={}, kbId={}, url={}, size={}B",
                document.getId(), kb.getId(), request.getUrl(), bytes.length);

        // 复用解析→切片→索引管道；投递失败落 FAILED，等待下次入库或人工重试
        try {
            docMessageSender.sendParse(document.getId());
        } catch (Exception e) {
            log.error("[研究素材库] 解析任务投递失败 docId={}", document.getId(), e);
            documentMapper.markFailed(document.getId(), "解析任务投递失败：" + e.getMessage());
        }
        return new ResearchDocVO(document.getId(), false);
    }

    /** 文档名 = 网页标题（非法字符替换为空格并压缩连续空白），固定 .md 后缀 */
    private String buildDocName(String title) {
        String safe = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|\\r\\n]", " ")
                .replaceAll("\\s+", " ").strip();
        if (safe.isEmpty()) {
            safe = "未命名";
        }
        if (safe.length() > MAX_DOC_NAME - 3) {
            safe = safe.substring(0, MAX_DOC_NAME - 3);
        }
        return safe + ".md";
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("来源去重键计算失败", e);
        }
    }
}
