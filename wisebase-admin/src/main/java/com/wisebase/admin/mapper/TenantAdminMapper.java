package com.wisebase.admin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.admin.entity.Tenant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** 租户 Mapper（管理后台：分页查询走 BaseMapper，配额更新用条件更新） */
@Mapper
public interface TenantAdminMapper extends BaseMapper<Tenant> {

    /** 调整配额（只改配额列，不触碰 used_token） */
    @Update("UPDATE tenant SET quota_token = #{quotaToken}, quota_storage = #{quotaStorage}, "
            + "update_time = NOW() WHERE id = #{tenantId} AND deleted = 0")
    int updateQuota(@Param("tenantId") Long tenantId,
                    @Param("quotaToken") long quotaToken,
                    @Param("quotaStorage") long quotaStorage);

    /** 重置本月已用量（切换计费周期 / 手工纠偏） */
    @Update("UPDATE tenant SET used_token = 0, update_time = NOW() "
            + "WHERE id = #{tenantId} AND deleted = 0")
    int resetUsedToken(@Param("tenantId") Long tenantId);
}
