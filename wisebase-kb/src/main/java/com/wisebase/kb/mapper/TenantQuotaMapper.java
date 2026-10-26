package com.wisebase.kb.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 租户配额只读 Mapper（kb 服务视角）。
 *
 * <p>过渡期说明：单体拆微服务后共库运行，tenant 表属 auth 服务域，
 * 这里直查只读配额字段；M2 网关化后应改为调用 auth 服务接口获取配额，
 * 避免跨服务共享表结构。
 */
@Mapper
public interface TenantQuotaMapper {

    /** 查租户存储配额（字节），返回 null 表示租户不存在或已停用 */
    @Select("SELECT quota_storage FROM tenant WHERE id = #{tenantId} AND deleted = 0")
    Long selectStorageQuota(@Param("tenantId") Long tenantId);

    /** 租户当前已用存储（字节，仅未删除文档） */
    @Select("SELECT COALESCE(SUM(file_size), 0) FROM kb_document "
            + "WHERE tenant_id = #{tenantId} AND deleted = 0")
    long sumUsedStorage(@Param("tenantId") Long tenantId);
}
