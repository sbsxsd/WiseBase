package com.wisebase.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.kb.entity.KbDocument;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 文档 Mapper。
 *
 * <p>状态流转用显式 SQL 而非 MP 的 updateById，原因有二：
 * 一是需要把 fail_reason 置回 NULL（MP 的 set 对 null 处理不直观），
 * 二是状态与计数字段的变更需要原子化，避免并发下互相覆盖。
 */
@Mapper
public interface KbDocumentMapper extends BaseMapper<KbDocument> {

    /** 流转到中间态，并清空上次失败原因 */
    @Update("UPDATE kb_document SET status = #{status}, fail_reason = NULL, update_time = NOW() "
            + "WHERE id = #{docId} AND deleted = 0")
    int updateStatus(@Param("docId") Long docId, @Param("status") String status);

    /**
     * CAS 状态流转（W5 消费幂等核心）：
     * 仅当文档处于「阶段入口态 或 本阶段运行态（重试场景）」之一时才更新，返回 0 行即视为
     * 重复投递 / 非法流转 / 状态已推进，消费者直接 ACK 丢弃，实现数据库层面的幂等。
     */
    @Update("UPDATE kb_document SET status = #{target}, fail_reason = NULL, update_time = NOW() "
            + "WHERE id = #{docId} AND deleted = 0 AND status IN (#{initial}, #{running})")
    int casUpdateStatus(@Param("docId") Long docId, @Param("target") String target,
                        @Param("initial") String initial, @Param("running") String running);

    /** 处理完成，回填切片数量 */
    @Update("UPDATE kb_document SET status = 'COMPLETED', chunk_count = #{chunkCount}, "
            + "fail_reason = NULL, update_time = NOW() WHERE id = #{docId} AND deleted = 0")
    int markCompleted(@Param("docId") Long docId, @Param("chunkCount") int chunkCount);

    /** 处理失败，记录原因并累加失败次数 */
    @Update("UPDATE kb_document SET status = 'FAILED', fail_reason = #{reason}, "
            + "retry_count = retry_count + 1, update_time = NOW() WHERE id = #{docId} AND deleted = 0")
    int markFailed(@Param("docId") Long docId, @Param("reason") String reason);

    /** 重置为待处理，用于手动重试 */
    @Update("UPDATE kb_document SET status = 'UPLOADED', fail_reason = NULL, update_time = NOW() "
            + "WHERE id = #{docId} AND deleted = 0")
    int resetForRetry(@Param("docId") Long docId);
}
