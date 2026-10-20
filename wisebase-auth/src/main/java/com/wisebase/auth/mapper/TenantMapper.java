package com.wisebase.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.auth.entity.Tenant;
import org.apache.ibatis.annotations.Mapper;

/**
 * 租户 Mapper
 */
@Mapper
public interface TenantMapper extends BaseMapper<Tenant> {
}
