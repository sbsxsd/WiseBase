package com.wisebase.common.modelconfig;

/**
 * 当前实际使用的模型名。
 *
 * <p>{@link DynamicChatModel} 实现该接口，业务侧注入本接口即可在落库、事件回传中
 * 使用「管理后台此刻生效的模型」，而不是启动时固化的 yml 值。
 * 测试可直接用 lambda 提供固定模型名。
 */
@FunctionalInterface
public interface ModelNameSupplier {

    /** 当前生效的模型名（后台未配置时返回 yml 默认值） */
    String currentModelName();
}
