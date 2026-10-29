package com.wisebase.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 租户配额 Mapper（agent 服务视角）。
 *
 * <p>过渡期说明：与 chat 服务一致共库直查 tenant 表（拆微服务前的过渡方案）。
 * 此前 agent 问答链路完全不计配额——持任意 JWT 即可无限消耗 LLM/工具调用（S4 安全加固项），
 * 现与 chat 对齐：问答前原子预留、结束后按实际用量校准。
 */
@Mapper
public interface TenantQuotaMapper {

    /** 查租户月度 Token 配额，返回 null 表示租户不存在或已停用 */
    @Select("SELECT quota_token FROM tenant WHERE id = #{tenantId} AND deleted = 0")
    Long selectTokenQuota(@Param("tenantId") Long tenantId);

    /** 本月已用 Token（历史口径：tenant.used_token 累计值） */
    @Select("SELECT COALESCE(used_token, 0) FROM tenant WHERE id = #{tenantId} AND deleted = 0")
    long selectUsedToken(@Param("tenantId") Long tenantId);

    /**
     * 原子预留：仅当 used + delta 不超配额时累加，返回 0 行 = 余量不足。
     * 单条 UPDATE 条件更新消除 check-then-act 竞态（并发提问不能合力越过配额）。
     */
    @Update("UPDATE tenant SET used_token = COALESCE(used_token, 0) + #{delta}, "
            + "update_time = NOW() WHERE id = #{tenantId} AND deleted = 0 "
            + "AND COALESCE(used_token, 0) + #{delta} <= quota_token")
    int tryReserveToken(@Param("tenantId") Long tenantId, @Param("delta") long delta);

    /**
     * 计量校准：按「实际用量 - 预留量」原子补差（可为负数），结果钳制不低于 0。
     * 并发补差不会丢失更新；超配额由预留阶段拦截，此处只做精度校准。
     */
    @Update("UPDATE tenant SET used_token = GREATEST(COALESCE(used_token, 0) + #{delta}, 0), "
            + "update_time = NOW() WHERE id = #{tenantId} AND deleted = 0")
    int adjustUsedToken(@Param("tenantId") Long tenantId, @Param("delta") long delta);
}
