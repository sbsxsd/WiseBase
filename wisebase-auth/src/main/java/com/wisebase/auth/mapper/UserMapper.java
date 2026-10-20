package com.wisebase.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.auth.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 用户 Mapper
 */
@Mapper
public interface UserMapper extends BaseMapper<User> {

    /**
     * 按租户 + 用户名精确查询（含逻辑删除过滤）
     */
    @Select("SELECT * FROM `user` WHERE tenant_id = #{tenantId} AND username = #{username} AND deleted = 0 LIMIT 1")
    User selectByTenantAndUsername(@Param("tenantId") Long tenantId, @Param("username") String username);
}
