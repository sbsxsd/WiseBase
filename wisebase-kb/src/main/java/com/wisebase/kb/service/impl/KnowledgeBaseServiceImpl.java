package com.wisebase.kb.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.PageResult;
import com.wisebase.kb.dto.KnowledgeBaseCreateRequest;
import com.wisebase.kb.dto.KnowledgeBaseQuery;
import com.wisebase.kb.dto.KnowledgeBaseUpdateRequest;
import com.wisebase.kb.dto.KnowledgeBaseVO;
import com.wisebase.kb.entity.KnowledgeBase;
import com.wisebase.kb.entity.KbChunk;
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.enums.SliceStrategyType;
import com.wisebase.kb.mapper.KbChunkMapper;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.mapper.KnowledgeBaseMapper;
import com.wisebase.kb.service.DocumentProcessService;
import com.wisebase.kb.service.KnowledgeBaseService;
import com.wisebase.kb.storage.MinioStorageService;
import com.wisebase.kb.vector.VectorCleaner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 知识库服务实现。
 *
 * <p>多租户隔离原则：所有查询强制带 tenant_id，且校验逻辑集中在 {@link #requireOwned}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {

    private static final String DEFAULT_EMBEDDING_MODEL = "BAAI/bge-m3";

    private final KnowledgeBaseMapper knowledgeBaseMapper;

    private final KbDocumentMapper kbDocumentMapper;

    private final KbChunkMapper kbChunkMapper;

    private final VectorCleaner vectorCleaner;

    private final MinioStorageService storageService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeBaseVO create(KnowledgeBaseCreateRequest request) {
        Long tenantId = currentTenantId();
        assertNameAvailable(tenantId, request.getName(), null);

        KnowledgeBase entity = new KnowledgeBase();
        entity.setTenantId(tenantId);
        entity.setName(request.getName());
        entity.setDescription(request.getDescription());
        entity.setEmbeddingModel(DEFAULT_EMBEDDING_MODEL);
        entity.setSliceStrategy(request.getSliceStrategy() == null
                ? SliceStrategyType.RECURSIVE : request.getSliceStrategy());
        entity.setSliceSize(request.getSliceSize());
        entity.setSliceOverlap(request.getSliceOverlap());
        entity.setVisibility(request.getVisibility());
        entity.setDocCount(0);
        knowledgeBaseMapper.insert(entity);

        log.info("[知识库] 创建成功 id={}, tenantId={}, name={}", entity.getId(), tenantId, entity.getName());
        return KnowledgeBaseVO.from(entity);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeBaseVO update(Long id, KnowledgeBaseUpdateRequest request) {
        KnowledgeBase exist = requireOwned(id);
        assertNameAvailable(exist.getTenantId(), request.getName(), id);

        KnowledgeBase update = new KnowledgeBase();
        update.setId(id);
        update.setName(request.getName());
        update.setDescription(request.getDescription());
        update.setSliceStrategy(request.getSliceStrategy());
        update.setSliceSize(request.getSliceSize());
        update.setSliceOverlap(request.getSliceOverlap());
        update.setVisibility(request.getVisibility());
        knowledgeBaseMapper.updateById(update);

        log.info("[知识库] 更新成功 id={}, name={}", id, request.getName());
        return KnowledgeBaseVO.from(knowledgeBaseMapper.selectById(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        requireOwned(id);
        // 级联清理其下文档的三端数据，顺序与单文档删除一致：
        // 向量索引（Milvus/ES 的映射依赖 kb_chunk，必须在删切片前清）→ 删切片 → 删对象（原文 + 解析派生对象）→ 软删记录。
        // 任一步失败即抛异常回滚，避免留下无法定位的孤儿向量/ES 文档/对象。
        List<KbDocument> documents = kbDocumentMapper.selectList(
                Wrappers.<KbDocument>lambdaQuery().eq(KbDocument::getKbId, id));
        for (KbDocument document : documents) {
            vectorCleaner.cleanByDoc(document.getId());
            kbChunkMapper.delete(Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getDocId, document.getId()));
            storageService.delete(document.getObjectKey());
            storageService.delete(DocumentProcessService.derivedKey(document.getObjectKey()));
            kbDocumentMapper.deleteById(document.getId());
        }
        knowledgeBaseMapper.deleteById(id);
        log.info("[知识库] 级联删除成功 id={}, 清理文档数={}", id, documents.size());
    }

    @Override
    public KnowledgeBaseVO detail(Long id) {
        return KnowledgeBaseVO.from(requireOwned(id));
    }

    @Override
    public PageResult<KnowledgeBaseVO> page(KnowledgeBaseQuery query) {
        Long tenantId = currentTenantId();
        String keyword = query.getKeyword();

        Page<KnowledgeBase> page = Page.of(query.getPageNum(), query.getPageSize());
        IPage<KnowledgeBase> result = knowledgeBaseMapper.selectPage(page,
                Wrappers.<KnowledgeBase>lambdaQuery()
                        .eq(KnowledgeBase::getTenantId, tenantId)
                        .eq(StringUtils.hasText(query.getVisibility()),
                                KnowledgeBase::getVisibility, query.getVisibility())
                        .and(StringUtils.hasText(keyword), wrapper -> wrapper
                                .like(KnowledgeBase::getName, keyword)
                                .or()
                                .like(KnowledgeBase::getDescription, keyword))
                        .orderByDesc(KnowledgeBase::getUpdateTime));

        List<KnowledgeBaseVO> records = result.getRecords().stream()
                .map(KnowledgeBaseVO::from)
                .toList();
        return PageResult.of(records, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public KnowledgeBase requireOwned(Long kbId) {
        if (kbId == null) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        KnowledgeBase entity = knowledgeBaseMapper.selectById(kbId);
        if (entity == null || !entity.getTenantId().equals(currentTenantId())) {
            // 不区分"不存在"与"无权访问"，避免泄露其他租户的数据存在性
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        return entity;
    }

    @Override
    public void changeDocCount(Long kbId, int delta) {
        knowledgeBaseMapper.updateDocCount(kbId, delta);
    }

    /** 同一租户内名称唯一（逻辑删除的记录不参与判重） */
    private void assertNameAvailable(Long tenantId, String name, Long excludeId) {
        Long count = knowledgeBaseMapper.selectCount(Wrappers.<KnowledgeBase>lambdaQuery()
                .eq(KnowledgeBase::getTenantId, tenantId)
                .eq(KnowledgeBase::getName, name)
                .ne(excludeId != null, KnowledgeBase::getId, excludeId));
        if (count != null && count > 0) {
            throw new BusinessException(ErrorCode.KB_NAME_EXISTS);
        }
    }

    private Long currentTenantId() {
        Long tenantId = UserContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return tenantId;
    }
}
