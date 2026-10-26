package com.wisebase.common.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口级角色鉴权（W8 RBAC 落地）：标注在 Controller 方法或类上，
 * 由 {@link AuthInterceptor} 在进入业务逻辑前校验 {@link com.wisebase.common.context.UserContext} 中的角色。
 *
 * <pre>
 * &#64;RequireRole("ADMIN")                    // 仅管理员
 * &#64;RequireRole({"ADMIN", "USER"})          // 多角色任一满足
 * </pre>
 *
 * <p>轻量实现说明：不引入 Spring Security，与现有 JWT 拦截器链路保持一致；
 * role 取自 JWT claim（登录时写入），服务间透传场景由 JWT 验签保证可信。
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface RequireRole {

    /** 允许访问的角色列表，任一匹配即放行；不区分大小写 */
    String[] value();
}
