package com.wisebase.chat.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 租户配额 Mapper（chat 服务视角）。
 *
 * <p>过渡期说明：单体拆微服务后共库运行，tenant 表属 auth 服务域，
 * 这里直查配额字段并在问答落库后原子累加 used_token；
 * M2 网关化后应改为调用 auth 服务接口，避免跨服务共享表结构。
 */
@Mapper
public interface TenantQuotaMapper {

    /** 查租户月度 Token 配额，返回 null 表示租户不存在或已停用 */
    @Select("SELECT quota_token FROM tenant WHERE id = #{tenantId} AND deleted = 0")
    Long selectTokenQuota(@Param("tenantId") Long tenantId);

    /** 本月已用 Token（历史口径：tenant.used_token 累计值） */
    @Select("SELECT COALESCE(used_token, 0) FROM tenant WHERE id = #{tenantId} AND deleted = 0")
    long selectUsedToken(@Param("tenantId") Long tenantId);

    /** 原子预留：仅当 used + delta 不超配额时累加，返回 0 行 = 余量不足。
     *  单条 UPDATE 条件更新消除 check-then-act 竞态（并发提问不能合力越过配额） */
    @Update("UPDATE tenant SET used_token = COALESCE(used_token, 0) + #{delta}, "
            + "update_time = NOW() WHERE id = #{tenantId} AND deleted = 0 "
            + "AND COALESCE(used_token, 0) + #{delta} <= quota_token")
    int tryReserveToken(@Param("tenantId") Long tenantId, @Param("delta") long delta);

    /** 计量校准：按「实际用量 - 预留量」原子补差（可为负数），结果钳制不低于 0 */
    @Update("UPDATE tenant SET used_token = GREATEST(COALESCE(used_token, 0) + #{delta}, 0), "
            + "update_time = NOW() WHERE id = #{tenantId} AND deleted = 0")
    int adjustUsedToken(@Param("tenantId") Long tenantId, @Param("delta") long delta);
}
