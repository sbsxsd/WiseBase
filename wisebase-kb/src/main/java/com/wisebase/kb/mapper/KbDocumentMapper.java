package com.wisebase.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.kb.entity.KbDocument;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.List;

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
     * 仅当文档处于 allowed 中的任一状态时才更新，返回 0 行即视为重复投递 / 非法流转 /
     * 状态已推进，消费者直接 ACK 丢弃，实现数据库层面的幂等。
     *
     * <p>allowed 必须包含「阶段入口态」与「本阶段所有可能的失败停留态」，否则失败重试
     * 消息回来时 CAS 不命中会被当成重复投递丢弃，文档将永久卡在该状态。
     */
    @Update("<script>"
            + "UPDATE kb_document SET status = #{target}, fail_reason = NULL, update_time = NOW() "
            + "WHERE id = #{docId} AND deleted = 0 AND status IN "
            + "<foreach item='s' collection='allowed' open='(' separator=',' close=')'>#{s}</foreach>"
            + "</script>")
    int casUpdateStatus(@Param("docId") Long docId, @Param("target") String target,
                        @Param("allowed") List<String> allowed);

    /** 处理完成，回填切片数量；reason 非空时落库提示（S3#35 切片截断标记），正常完成传 null */
    @Update("UPDATE kb_document SET status = 'COMPLETED', chunk_count = #{chunkCount}, "
            + "fail_reason = #{reason}, update_time = NOW() WHERE id = #{docId} AND deleted = 0")
    int markCompleted(@Param("docId") Long docId, @Param("chunkCount") int chunkCount,
                      @Param("reason") String reason);

    /** 处理失败，记录原因并累加失败次数 */
    @Update("UPDATE kb_document SET status = 'FAILED', fail_reason = #{reason}, "
            + "retry_count = retry_count + 1, update_time = NOW() WHERE id = #{docId} AND deleted = 0")
    int markFailed(@Param("docId") Long docId, @Param("reason") String reason);

    /**
     * 投递失败补偿：仅当文档仍在非终态时落 FAILED。
     * 用于 Publisher Confirm 补偿——消息没进队列就不会有消费者推进它，文档会静默停在
     * UPLOADED/PARSING/... 等非终态；而已完成或已失败的文档不应被覆盖。
     */
    @Update("UPDATE kb_document SET status = 'FAILED', fail_reason = #{reason}, update_time = NOW() "
            + "WHERE id = #{docId} AND deleted = 0 AND status NOT IN ('COMPLETED', 'FAILED')")
    int markFailedIfUnfinished(@Param("docId") Long docId, @Param("reason") String reason);

    /** 重置为待处理，用于手动重试 */
    @Update("UPDATE kb_document SET status = 'UPLOADED', fail_reason = NULL, update_time = NOW() "
            + "WHERE id = #{docId} AND deleted = 0")
    int resetForRetry(@Param("docId") Long docId);

    /**
     * 看门狗（#27）：查询长时间停留在非终态（UPLOADED/PARSING/SLICING/EMBEDDING/INDEXING）的文档。
     *
     * <p>用于兜底「消息丢失/消费者崩溃未重投」导致的永久卡死——这类文档不会被对账任务
     * （只比对索引）发现，前端会无限轮询。判据用 update_time，因每次状态流转都会刷新它，
     * 正常处理中的文档不会被误判。
     */
    @org.apache.ibatis.annotations.Select(
            "SELECT * FROM kb_document WHERE deleted = 0 "
            + "AND status NOT IN ('COMPLETED', 'FAILED') "
            + "AND update_time < #{before} "
            + "ORDER BY update_time ASC LIMIT #{limit}")
    List<KbDocument> selectStaleUnfinished(@Param("before") java.time.LocalDateTime before,
                                           @Param("limit") int limit);

    /** 看门狗重新投递前的状态归位：回到 UPLOADED 并累加 retry_count（作为看门狗触发次数上限） */
    @Update("UPDATE kb_document SET status = 'UPLOADED', fail_reason = NULL, "
            + "retry_count = retry_count + 1, update_time = NOW() "
            + "WHERE id = #{docId} AND deleted = 0 AND status NOT IN ('COMPLETED', 'FAILED')")
    int resetForWatchdog(@Param("docId") Long docId);
}
