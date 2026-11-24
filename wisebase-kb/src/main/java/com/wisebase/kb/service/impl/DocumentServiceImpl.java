package com.wisebase.kb.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.PageResult;
import com.wisebase.common.util.IdGenerator;
import com.wisebase.kb.dto.ChunkVO;
import com.wisebase.kb.dto.DocumentQuery;
import com.wisebase.kb.dto.DocumentVO;
import com.wisebase.kb.entity.KbChunk;
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.enums.DocStatus;
import com.wisebase.kb.enums.DocType;
import com.wisebase.kb.mapper.KbChunkMapper;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.mapper.TenantQuotaMapper;
import com.wisebase.kb.mq.DocMessageSender;
import com.wisebase.kb.service.DocumentProcessService;
import com.wisebase.kb.service.DocumentService;
import com.wisebase.kb.service.KnowledgeBaseService;
import com.wisebase.kb.storage.MinioStorageService;
import com.wisebase.kb.vector.VectorCleaner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * 文档服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentServiceImpl implements DocumentService {

    /** 对象 Key 中原始文件名的最大保留长度 */
    private static final int MAX_NAME_IN_KEY = 100;

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final KnowledgeBaseService knowledgeBaseService;
    private final TenantQuotaMapper tenantQuotaMapper;
    private final MinioStorageService storageService;
    private final VectorCleaner vectorCleaner;
    private final DocMessageSender docMessageSender;
    private final TransactionTemplate transactionTemplate;

    @Override
    public DocumentVO upload(Long kbId, MultipartFile file) {
        // 文档写入属管理操作：租户共享(TENANT)库对其余人只读
        knowledgeBaseService.requireManageable(kbId);

        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "上传文件不能为空");
        }
        String originalFilename = StringUtils.hasText(file.getOriginalFilename())
                ? file.getOriginalFilename() : "unnamed";
        DocType docType = DocType.fromUploadFilename(originalFilename);
        if (docType == null) {
            throw new BusinessException(ErrorCode.DOC_TYPE_UNSUPPORTED,
                    "暂不支持的文件类型，请上传 PDF / DOCX / Markdown / TXT / HTML 文件");
        }

        Long tenantId = currentTenantId();
        // W8 配额拦截：租户存储余量不足直接拒绝（P1-15）
        checkStorageQuota(tenantId, file.getSize());
        String objectKey = buildObjectKey(tenantId, kbId, originalFilename);

        // 1. 先落对象存储，成功后再写库，避免出现"有记录没文件"的脏数据
        try (InputStream in = file.getInputStream()) {
            storageService.upload(objectKey, in, file.getSize(), file.getContentType());
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.FILE_STORAGE_ERROR, "读取上传文件失败：" + e.getMessage());
        }

        // 2. 落库为待处理状态（S3#34：insert 与 doc_count +1 纳入同一短事务，
        //    避免单边失败导致文档记录在而 doc_count 不准；MinIO 孤儿由对账兜底）
        KbDocument document = new KbDocument();
        document.setKbId(kbId);
        document.setTenantId(tenantId);
        document.setDocName(originalFilename);
        document.setDocType(docType);
        document.setObjectKey(objectKey);
        document.setFileSize(file.getSize());
        document.setStatus(DocStatus.UPLOADED);
        document.setChunkCount(0);
        document.setRetryCount(0);
        document.setVersion(1);
        transactionTemplate.executeWithoutResult(tx -> {
            documentMapper.insert(document);
            knowledgeBaseService.changeDocCount(kbId, 1);
        });

        log.info("[文档] 上传成功 docId={}, kbId={}, type={}, size={}B",
                document.getId(), kbId, docType.getValue(), file.getSize());

        // 3. 投递解析任务后立即返回（W5 异步管道）：解析→切片→索引由消费者完成，
        //    前端轮询文档状态直至 COMPLETED。投递失败（Broker 不可用）则落 FAILED，可手动重试
        try {
            docMessageSender.sendParse(document.getId());
        } catch (Exception e) {
            log.error("[文档] 解析任务投递失败 docId={}", document.getId(), e);
            documentMapper.markFailed(document.getId(), "解析任务投递失败：" + e.getMessage());
        }

        return DocumentVO.from(documentMapper.selectById(document.getId()));
    }

    @Override
    public PageResult<DocumentVO> page(Long kbId, DocumentQuery query) {
        // 文档列表属读操作：TENANT 共享库对所有租户成员可读
        knowledgeBaseService.requireReadable(kbId);

        Page<KbDocument> page = Page.of(query.getPageNum(), query.getPageSize());
        // S4#40：分页 SQL 二次带 tenant_id，避免依赖上层校验导致纵深不足
        IPage<KbDocument> result = documentMapper.selectPage(page,
                Wrappers.<KbDocument>lambdaQuery()
                        .eq(KbDocument::getTenantId, currentTenantId())
                        .eq(KbDocument::getKbId, kbId)
                        .eq(query.getStatus() != null, KbDocument::getStatus, query.getStatus())
                        .like(StringUtils.hasText(query.getKeyword()),
                                KbDocument::getDocName, query.getKeyword())
                        .orderByDesc(KbDocument::getCreateTime));

        List<DocumentVO> records = result.getRecords().stream()
                .map(DocumentVO::from)
                .toList();
        return PageResult.of(records, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public List<ChunkVO> chunks(Long docId) {
        KbDocument document = requireOwned(docId);
        knowledgeBaseService.requireReadable(document.getKbId());
        return chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                        .eq(KbChunk::getDocId, docId)
                        .orderByAsc(KbChunk::getSeq))
                .stream()
                .map(ChunkVO::from)
                .toList();
    }

    @Override
    public void retry(Long docId) {
        KbDocument document = requireOwned(docId);
        knowledgeBaseService.requireManageable(document.getKbId());
        if (document.getStatus() != DocStatus.FAILED) {
            throw new BusinessException(ErrorCode.DOC_STATUS_ILLEGAL,
                    "仅处理失败的文档可以重试，当前状态：" + document.getStatus().getValue());
        }
        documentMapper.resetForRetry(docId);
        log.info("[文档] 手动重试，重新投递解析任务 docId={}", docId);
        try {
            docMessageSender.sendParse(docId);
        } catch (Exception e) {
            // 投递失败回滚为 FAILED，避免文档停留在无消息可消费的 UPLOADED 假等状态
            log.error("[文档] 重试任务投递失败 docId={}", docId, e);
            documentMapper.markFailed(docId, "重试任务投递失败：" + e.getMessage());
            throw new BusinessException(ErrorCode.FILE_STORAGE_ERROR, "任务投递失败，请稍后重试");
        }
    }

    @Override
    public void delete(Long docId) {
        KbDocument document = requireOwned(docId);
        knowledgeBaseService.requireManageable(document.getKbId());

        // #25 一致性：Milvus/ES/MinIO 是外部系统，DB 事务回滚无法撤销它们，
        // 故不能把跨系统 IO 放进 @Transactional（否则 DB 失败回滚后索引已丢，产生不一致且长事务）。
        // 改为「先清外部 → 再在独立短事务内删 DB」，外部残留由每日对账任务兜底。
        // 顺序：先清向量索引（Milvus/ES 的映射依赖 kb_chunk）→ 删对象 → 短事务删切片 + 软删记录 + 计数。
        vectorCleaner.cleanByDoc(docId);
        if (storageService.exists(document.getObjectKey())) {
            storageService.delete(document.getObjectKey());
        }
        // 解析阶段的纯文本派生对象（W5 三段式管道的段间载体），不存在时删除无副作用
        storageService.delete(DocumentProcessService.derivedKey(document.getObjectKey()));

        transactionTemplate.executeWithoutResult(status -> {
            chunkMapper.delete(Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getDocId, docId));
            documentMapper.deleteById(docId);
            knowledgeBaseService.changeDocCount(document.getKbId(), -1);
        });

        log.info("[文档] 删除成功 docId={}, kbId={}", docId, document.getKbId());
    }

    @Override
    public KbDocument requireOwned(Long docId) {
        if (docId == null) {
            throw new BusinessException(ErrorCode.DOC_NOT_FOUND);
        }
        KbDocument document = documentMapper.selectById(docId);
        if (document == null || !document.getTenantId().equals(currentTenantId())) {
            throw new BusinessException(ErrorCode.DOC_NOT_FOUND);
        }
        return document;
    }

    /**
     * 对象 Key：{tenantId}/{kbId}/{雪花ID}_{原始文件名}
     * 带租户与知识库前缀，便于控制台按目录排查与按前缀批量清理。
     */
    private String buildObjectKey(Long tenantId, Long kbId, String originalFilename) {
        String safeName = originalFilename.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (safeName.length() > MAX_NAME_IN_KEY) {
            // 超长名保留扩展名，截断主干，避免 objectKey 超长
            int dot = safeName.lastIndexOf('.');
            String ext = dot >= 0 ? safeName.substring(dot).toLowerCase(Locale.ROOT) : "";
            safeName = safeName.substring(0, MAX_NAME_IN_KEY - ext.length()) + ext;
        }
        return tenantId + "/" + kbId + "/" + IdGenerator.nextIdStr() + "_" + safeName;
    }

    private Long currentTenantId() {
        Long tenantId = UserContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return tenantId;
    }

    /** 存储配额校验：已用 + 本次上传 > 配额即拒绝（配额字段由注册时初始化，默认 1GB） */
    private void checkStorageQuota(Long tenantId, long fileSize) {
        Long quota = tenantQuotaMapper.selectStorageQuota(tenantId);
        if (quota == null) {
            throw new BusinessException(ErrorCode.TENANT_NOT_FOUND);
        }
        long used = tenantQuotaMapper.sumUsedStorage(tenantId);
        if (used + fileSize > quota) {
            log.warn("[文档] 存储配额不足 tenantId={}, 已用={}B, 配额={}B, 本次={}B",
                    tenantId, used, quota, fileSize);
            throw new BusinessException(ErrorCode.STORAGE_QUOTA_EXCEEDED,
                    "租户存储空间不足（已用 " + (used / 1024 / 1024) + "MB / 配额 "
                            + (quota / 1024 / 1024) + "MB），请删除部分文档后再上传");
        }
    }
}
