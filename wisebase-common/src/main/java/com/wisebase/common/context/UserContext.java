package com.wisebase.common.context;

/**
 * 用户上下文：基于 ThreadLocal 保存当前请求的登录态，由鉴权拦截器写入、请求结束时清理。
 *
 * <p>注意：异步线程（如 MQ 消费、@Async）不会自动继承 ThreadLocal，
 * 如需在异步链路中获取，请在提交任务前手动取值透传。
 */
public final class UserContext {

    private static final ThreadLocal<LoginUser> HOLDER = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(LoginUser user) {
        HOLDER.set(user);
    }

    public static LoginUser get() {
        return HOLDER.get();
    }

    public static Long getUserId() {
        LoginUser user = HOLDER.get();
        return user == null ? null : user.userId();
    }

    public static Long getTenantId() {
        LoginUser user = HOLDER.get();
        return user == null ? null : user.tenantId();
    }

    public static String getUsername() {
        LoginUser user = HOLDER.get();
        return user == null ? null : user.username();
    }

    /** 必须在请求结束（finally）中调用，防止线程池复用导致用户信息串号 */
    public static void clear() {
        HOLDER.remove();
    }

    /**
     * 登录用户信息
     */
    public record LoginUser(Long userId, Long tenantId, String username, String role) {
    }
}
