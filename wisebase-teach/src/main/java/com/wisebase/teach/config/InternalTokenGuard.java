package com.wisebase.teach.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 内部 kb 令牌启动校验。
 *
 * <p>kb 的 /api/internal/** 只认 X-Internal-Token，teach 是唯一调用方；
 * 生产环境若沿用仓库里的默认令牌，等同于内部检索接口无鉴权。
 * 严格模式下（wisebase.internal.strict=true）直接拒绝启动。
 */
@Component
public class InternalTokenGuard {

    /** 仓库内公开的默认值，严格模式下等同于未配置 */
    private static final String WEAK_DEFAULT_TOKEN = "wisebase-dev-internal-token";

    public InternalTokenGuard(TeachProperties properties,
                              @Value("${wisebase.internal.strict:false}") boolean strict) {
        String token = properties.getKb().getInternalToken();
        if (token == null || token.isBlank()) {
            throw new IllegalStateException(
                    "[WiseBase] kb 内部令牌未配置：请设置 WISEBASE_INTERNAL_TOKEN");
        }
        if (strict && WEAK_DEFAULT_TOKEN.equals(token)) {
            throw new IllegalStateException(
                    "[WiseBase] kb 内部令牌使用已知默认值，生产环境必须通过 WISEBASE_INTERNAL_TOKEN 覆盖");
        }
    }
}
