package com.wisebase.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.kb.entity.KnowledgeBase;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 知识库 Mapper
 */
@Mapper
public interface KnowledgeBaseMapper extends BaseMapper<KnowledgeBase> {

    /**
     * 原子增减文档数量，避免"读-改-写"并发覆盖。
     *
     * @param delta 增量，可为负数
     */
    @Update("UPDATE knowledge_base SET doc_count = GREATEST(doc_count + #{delta}, 0), update_time = NOW() "
            + "WHERE id = #{kbId} AND deleted = 0")
    int updateDocCount(@Param("kbId") Long kbId, @Param("delta") int delta);
}
