package com.wisebase.admin;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 管理后台服务（P2）：租户配额调整 / 模型配置 / 用量报表。
 *
 * <p>全部接口位于 /api/admin/**，由 {@code @RequireRole("ADMIN")} 二次校验，
 * 网关统一入口 8080 转发（lb://wisebase-admin）。
 */
@SpringBootApplication
@MapperScan("com.wisebase.admin.mapper")
public class AdminApplication {

    public static void main(String[] args) {
        SpringApplication.run(AdminApplication.class, args);
    }
}
