package com.wisebase.kb.service;

import com.wisebase.common.result.PageResult;
import com.wisebase.kb.dto.KnowledgeBaseCreateRequest;
import com.wisebase.kb.dto.KnowledgeBaseQuery;
import com.wisebase.kb.dto.KnowledgeBaseUpdateRequest;
import com.wisebase.kb.dto.KnowledgeBaseVO;
import com.wisebase.kb.entity.KnowledgeBase;

/**
 * 知识库服务
 */
public interface KnowledgeBaseService {

    KnowledgeBaseVO create(KnowledgeBaseCreateRequest request);

    KnowledgeBaseVO update(Long id, KnowledgeBaseUpdateRequest request);

    /** 删除知识库并级联清理其下文档的三端数据（Milvus/ES 索引 + kb_chunk + MinIO 对象 + 记录） */
    void delete(Long id);

    KnowledgeBaseVO detail(Long id);

    PageResult<KnowledgeBaseVO> page(KnowledgeBaseQuery query);

    /**
     * 校验知识库属于当前租户并返回实体；不存在或跨租户一律抛 KB_NOT_FOUND，
     * 避免通过错误码差异探测他人数据是否存在。
     */
    KnowledgeBase requireOwned(Long kbId);

    /** 文档数量增减（供文档服务调用） */
    void changeDocCount(Long kbId, int delta);
}
