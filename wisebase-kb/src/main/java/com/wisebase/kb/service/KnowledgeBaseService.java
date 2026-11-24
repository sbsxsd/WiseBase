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
     * 可读取校验：PRIVATE 仅创建者可见，TENANT 租户内所有人可见。
     * 不存在、跨租户、无可见权限一律抛 KB_NOT_FOUND，避免通过错误码差异探测他人数据是否存在。
     * 用于详情、文档列表/切片查看、检索与问答链路。
     */
    KnowledgeBase requireReadable(Long kbId);

    /**
     * 可管理校验：仅创建者或 ADMIN 通过。
     * 用于改删知识库、上传/重试/删除其下文档等写操作（TENANT 共享库对其余人只读）。
     */
    KnowledgeBase requireManageable(Long kbId);

    /**
     * 内部服务读取校验：显式传入 tenantId/userId（MQ 线程无 UserContext）。
     * 允许 RESEARCH 研究素材库；USER 库仍按 owner/TENANT 可见性校验。
     */
    KnowledgeBase requireReadableForUser(Long kbId, Long tenantId, Long userId);

    /** 文档数量增减（供文档服务调用） */
    void changeDocCount(Long kbId, int delta);
}
