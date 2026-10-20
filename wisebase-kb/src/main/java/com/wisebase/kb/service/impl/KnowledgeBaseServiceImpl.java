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
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.enums.SliceStrategyType;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.mapper.KnowledgeBaseMapper;
import com.wisebase.kb.service.KnowledgeBaseService;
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
        // 级联软删除其下文档；切片与 MinIO 对象的物理清理由后续定时任务处理（M2）
        kbDocumentMapper.delete(Wrappers.<KbDocument>lambdaQuery().eq(KbDocument::getKbId, id));
        knowledgeBaseMapper.deleteById(id);
        log.info("[知识库] 软删除成功 id={}", id);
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
