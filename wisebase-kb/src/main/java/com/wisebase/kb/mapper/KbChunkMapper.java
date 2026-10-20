package com.wisebase.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.kb.entity.KbChunk;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 切片 Mapper
 */
@Mapper
public interface KbChunkMapper extends BaseMapper<KbChunk> {

    /** 统计某文档的切片数量（校验落库结果用） */
    @Select("SELECT COUNT(*) FROM kb_chunk WHERE doc_id = #{docId}")
    long countByDocId(@Param("docId") Long docId);
}
