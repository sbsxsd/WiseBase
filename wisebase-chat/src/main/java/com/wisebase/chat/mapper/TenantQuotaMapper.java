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

    /** 原子累加已用 Token：问答落库后调用，并发提问下不会丢失更新 */
    @Update("UPDATE tenant SET used_token = COALESCE(used_token, 0) + #{delta}, "
            + "update_time = NOW() WHERE id = #{tenantId} AND deleted = 0")
    int addUsedToken(@Param("tenantId") Long tenantId, @Param("delta") long delta);
}
