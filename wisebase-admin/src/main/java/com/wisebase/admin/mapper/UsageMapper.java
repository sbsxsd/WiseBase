package com.wisebase.admin.mapper;

import com.wisebase.admin.dto.DailyAggRow;
import com.wisebase.admin.dto.ModelAggRow;
import com.wisebase.admin.dto.TenantAggRow;
import com.wisebase.admin.dto.TokenAggRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用量报表聚合查询（跨服务共库读取：chat_message / teach_ai_call / tenant）。
 *
 * <p>日期区间统一用 [start, endExclusive) 半开区间，null 表示不限。
 * 对话侧只统计 ASSISTANT 消息（USER 消息 token 为 0，且 ASSISTANT 记录已含完整输入输出）。
 */
@Mapper
public interface UsageMapper {

    /** 对话侧汇总（chat 服务调用计量，落 chat_message） */
    @Select("""
            SELECT COALESCE(SUM(input_tokens), 0)  AS promptTokens,
                   COALESCE(SUM(output_tokens), 0) AS completionTokens,
                   COUNT(*)                        AS calls
            FROM chat_message
            WHERE role = 'ASSISTANT'
              AND (#{start} IS NULL OR create_time >= #{start})
              AND (#{endExclusive} IS NULL OR create_time < #{endExclusive})
            """)
    TokenAggRow chatSummary(@Param("start") LocalDateTime start,
                            @Param("endExclusive") LocalDateTime endExclusive);

    /** 教研侧汇总（teach 服务调用明细） */
    @Select("""
            SELECT COALESCE(SUM(prompt_tokens), 0)     AS promptTokens,
                   COALESCE(SUM(completion_tokens), 0) AS completionTokens,
                   COUNT(*)                            AS calls
            FROM teach_ai_call
            WHERE success = 1
              AND (#{start} IS NULL OR create_time >= #{start})
              AND (#{endExclusive} IS NULL OR create_time < #{endExclusive})
            """)
    TokenAggRow teachSummary(@Param("start") LocalDateTime start,
                             @Param("endExclusive") LocalDateTime endExclusive);

    /** 对话侧按模型聚合 */
    @Select("""
            SELECT COALESCE(model, 'unknown')                  AS model,
                   COUNT(*)                                    AS calls,
                   COALESCE(SUM(input_tokens + output_tokens), 0) AS tokens
            FROM chat_message
            WHERE role = 'ASSISTANT'
              AND (#{start} IS NULL OR create_time >= #{start})
              AND (#{endExclusive} IS NULL OR create_time < #{endExclusive})
            GROUP BY COALESCE(model, 'unknown')
            """)
    List<ModelAggRow> chatByModel(@Param("start") LocalDateTime start,
                                 @Param("endExclusive") LocalDateTime endExclusive);

    /** 教研侧按模型聚合 */
    @Select("""
            SELECT COALESCE(model, 'unknown')                  AS model,
                   COUNT(*)                                    AS calls,
                   COALESCE(SUM(prompt_tokens + completion_tokens), 0) AS tokens
            FROM teach_ai_call
            WHERE success = 1
              AND (#{start} IS NULL OR create_time >= #{start})
              AND (#{endExclusive} IS NULL OR create_time < #{endExclusive})
            GROUP BY COALESCE(model, 'unknown')
            """)
    List<ModelAggRow> teachByModel(@Param("start") LocalDateTime start,
                                  @Param("endExclusive") LocalDateTime endExclusive);

    /** 对话侧按日聚合 */
    @Select("""
            SELECT DATE_FORMAT(create_time, '%Y-%m-%d')        AS day,
                   COUNT(*)                                    AS calls,
                   COALESCE(SUM(input_tokens + output_tokens), 0) AS tokens
            FROM chat_message
            WHERE role = 'ASSISTANT'
              AND (#{start} IS NULL OR create_time >= #{start})
              AND (#{endExclusive} IS NULL OR create_time < #{endExclusive})
            GROUP BY DATE_FORMAT(create_time, '%Y-%m-%d')
            ORDER BY day
            """)
    List<DailyAggRow> chatDaily(@Param("start") LocalDateTime start,
                                @Param("endExclusive") LocalDateTime endExclusive);

    /** 教研侧按日聚合 */
    @Select("""
            SELECT DATE_FORMAT(create_time, '%Y-%m-%d')        AS day,
                   COUNT(*)                                    AS calls,
                   COALESCE(SUM(prompt_tokens + completion_tokens), 0) AS tokens
            FROM teach_ai_call
            WHERE success = 1
              AND (#{start} IS NULL OR create_time >= #{start})
              AND (#{endExclusive} IS NULL OR create_time < #{endExclusive})
            GROUP BY DATE_FORMAT(create_time, '%Y-%m-%d')
            ORDER BY day
            """)
    List<DailyAggRow> teachDaily(@Param("start") LocalDateTime start,
                                 @Param("endExclusive") LocalDateTime endExclusive);

    /**
     * 按租户聚合：used_token 为 chat/agent 配额计数（累计口径，不受日期过滤），
     * teach 调用量取自明细表（受日期过滤）。GET 详情在 VO 注释中说明口径差异。
     */
    @Select("""
            SELECT t.id            AS tenantId,
                   t.name          AS tenantName,
                   t.quota_token   AS quotaToken,
                   t.used_token    AS usedToken,
                   COALESCE(SUM(c.prompt_tokens), 0)     AS teachPromptTokens,
                   COALESCE(SUM(c.completion_tokens), 0) AS teachCompletionTokens,
                   COUNT(c.id)                           AS teachCalls
            FROM tenant t
            LEFT JOIN teach_ai_call c
                   ON c.tenant_id = t.id
                  AND c.success = 1
                  AND (#{start} IS NULL OR c.create_time >= #{start})
                  AND (#{endExclusive} IS NULL OR c.create_time < #{endExclusive})
            WHERE t.deleted = 0
            GROUP BY t.id, t.name, t.quota_token, t.used_token
            ORDER BY t.id
            """)
    List<TenantAggRow> byTenant(@Param("start") LocalDateTime start,
                                @Param("endExclusive") LocalDateTime endExclusive);
}
