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
import com.wisebase.kb.enums.KbType;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 知识库服务实现。
 *
 * <p>隔离原则分两层：
 * <ul>
 *   <li>租户层：所有查询强制带 tenant_id，跨租户一律按"不存在"处理（不泄露存在性）</li>
 *   <li>owner 层：PRIVATE 仅创建者可见可管理；TENANT 租户内可读，但只有创建者/ADMIN 可改删</li>
 * </ul>
 * 校验入口集中在 {@link #requireReadable}（读）与 {@link #requireManageable}（写）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {

    private static final String DEFAULT_EMBEDDING_MODEL = "BAAI/bge-m3";

    /** 可见性：租户内可读（默认 PRIVATE 仅创建者） */
    private static final String VISIBILITY_TENANT = "TENANT";

    /** 管理员角色：可管理租户内全部知识库 */
    private static final String ROLE_ADMIN = "ADMIN";

    private final KnowledgeBaseMapper knowledgeBaseMapper;

    private final KbDocumentMapper kbDocumentMapper;

    private final KbChunkMapper kbChunkMapper;

    private final VectorCleaner vectorCleaner;

    private final MinioStorageService storageService;

    private final TransactionTemplate transactionTemplate;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeBaseVO create(KnowledgeBaseCreateRequest request) {
        Long tenantId = currentTenantId();
        assertNameAvailable(tenantId, request.getName(), null);

        KnowledgeBase entity = new KnowledgeBase();
        entity.setTenantId(tenantId);
        entity.setOwnerId(currentUserId());
        entity.setName(request.getName());
        entity.setDescription(request.getDescription());
        entity.setEmbeddingModel(DEFAULT_EMBEDDING_MODEL);
        entity.setSliceStrategy(request.getSliceStrategy() == null
                ? SliceStrategyType.RECURSIVE : request.getSliceStrategy());
        entity.setSliceSize(request.getSliceSize());
        entity.setSliceOverlap(request.getSliceOverlap());
        entity.setVisibility(request.getVisibility());
        entity.setKbType(KbType.USER);
        entity.setDocCount(0);
        knowledgeBaseMapper.insert(entity);

        log.info("[知识库] 创建成功 id={}, tenantId={}, ownerId={}, name={}",
                entity.getId(), tenantId, entity.getOwnerId(), entity.getName());
        return KnowledgeBaseVO.from(entity, true);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeBaseVO update(Long id, KnowledgeBaseUpdateRequest request) {
        KnowledgeBase exist = requireManageable(id);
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
        return KnowledgeBaseVO.from(knowledgeBaseMapper.selectById(id), true);
    }

    @Override
    public void delete(Long id) {
        requireManageable(id);
        // #25 一致性：级联删除涉及 N 个文档 × 3 个外部系统（Milvus/ES/MinIO），
        // 若包在 @Transactional 内会形成超长事务（持锁 + 连接），且外部删除不可回滚。
        // 改为「逐个文档先清外部 → 最后在独立短事务内删 DB」，外部残留由每日对账任务兜底。
        List<KbDocument> documents = kbDocumentMapper.selectList(
                Wrappers.<KbDocument>lambdaQuery().eq(KbDocument::getKbId, id));
        for (KbDocument document : documents) {
            // 先清向量索引（Milvus/ES 的映射依赖 kb_chunk，必须在删切片前清）
            vectorCleaner.cleanByDoc(document.getId());
            storageService.delete(document.getObjectKey());
            storageService.delete(DocumentProcessService.derivedKey(document.getObjectKey()));
        }
        transactionTemplate.executeWithoutResult(status -> {
            kbChunkMapper.delete(Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getKbId, id));
            kbDocumentMapper.delete(Wrappers.<KbDocument>lambdaQuery().eq(KbDocument::getKbId, id));
            knowledgeBaseMapper.deleteById(id);
        });
        log.info("[知识库] 级联删除成功 id={}, 清理文档数={}", id, documents.size());
    }

    @Override
    public KnowledgeBaseVO detail(Long id) {
        KnowledgeBase entity = requireReadable(id);
        return KnowledgeBaseVO.from(entity, manageable(entity));
    }

    @Override
    public PageResult<KnowledgeBaseVO> page(KnowledgeBaseQuery query) {
        Long tenantId = currentTenantId();
        Long userId = currentUserId();
        String keyword = query.getKeyword();

        Page<KnowledgeBase> page = Page.of(query.getPageNum(), query.getPageSize());
        IPage<KnowledgeBase> result = knowledgeBaseMapper.selectPage(page,
                Wrappers.<KnowledgeBase>lambdaQuery()
                        .eq(KnowledgeBase::getTenantId, tenantId)
                        // 研究素材库仅内部可见，普通列表统一过滤
                        .eq(KnowledgeBase::getKbType, KbType.USER)
                        // owner 维度过滤：我创建的 + 租户内共享(TENANT)的
                        .and(wrapper -> wrapper
                                .eq(KnowledgeBase::getOwnerId, userId)
                                .or()
                                .eq(KnowledgeBase::getVisibility, VISIBILITY_TENANT))
                        .eq(StringUtils.hasText(query.getVisibility()),
                                KnowledgeBase::getVisibility, query.getVisibility())
                        .and(StringUtils.hasText(keyword), wrapper -> wrapper
                                .like(KnowledgeBase::getName, keyword)
                                .or()
                                .like(KnowledgeBase::getDescription, keyword))
                        .orderByDesc(KnowledgeBase::getUpdateTime));

        List<KnowledgeBaseVO> records = result.getRecords().stream()
                .map(entity -> KnowledgeBaseVO.from(entity, manageable(entity)))
                .toList();
        return PageResult.of(records, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public KnowledgeBase requireReadable(Long kbId) {
        KnowledgeBase entity = loadInTenant(kbId);
        if (KbType.RESEARCH.equals(entity.getKbType())) {
            // 研究素材库只允许内部接口访问，用户侧按不存在处理
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        if (!manageable(entity) && !VISIBILITY_TENANT.equals(entity.getVisibility())) {
            // PRIVATE 且非创建者：按"不存在"返回，避免泄露他人数据的存在性
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        return entity;
    }

    @Override
    public KnowledgeBase requireManageable(Long kbId) {
        KnowledgeBase entity = loadInTenant(kbId);
        if (KbType.RESEARCH.equals(entity.getKbType()) || !manageable(entity)) {
            // 租户共享(TENANT)库对非创建者只读：改写删一律按"不存在"返回
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        return entity;
    }

    @Override
    public KnowledgeBase requireReadableForUser(Long kbId, Long tenantId, Long userId) {
        if (kbId == null || tenantId == null || userId == null) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        KnowledgeBase entity = knowledgeBaseMapper.selectById(kbId);
        if (entity == null || !entity.getTenantId().equals(tenantId)) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        // 内部链路允许研究素材库
        if (KbType.RESEARCH.equals(entity.getKbType())) {
            return entity;
        }
        if (userId.equals(entity.getOwnerId()) || VISIBILITY_TENANT.equals(entity.getVisibility())) {
            return entity;
        }
        throw new BusinessException(ErrorCode.KB_NOT_FOUND);
    }

    /** 取知识库并校验租户归属；不存在或跨租户一律 KB_NOT_FOUND */
    private KnowledgeBase loadInTenant(Long kbId) {
        if (kbId == null) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        KnowledgeBase entity = knowledgeBaseMapper.selectById(kbId);
        if (entity == null || !entity.getTenantId().equals(currentTenantId())) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        return entity;
    }

    /** 是否可改删：创建者本人或 ADMIN */
    private boolean manageable(KnowledgeBase entity) {
        Long userId = UserContext.getUserId();
        if (userId != null && userId.equals(entity.getOwnerId())) {
            return true;
        }
        UserContext.LoginUser user = UserContext.get();
        return user != null && ROLE_ADMIN.equalsIgnoreCase(user.role());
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

    private Long currentUserId() {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }
}
