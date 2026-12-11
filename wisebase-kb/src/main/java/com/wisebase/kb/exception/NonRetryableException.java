package com.wisebase.kb.exception;

/**
 * 确定性（不可重试）失败：同类输入重跑必然同因失败，自动重试纯属浪费
 * （如文档损坏/加密、扫描件无文字层、切片结果恒为空）。
 *
 * <p>由 stage 业务方法抛出，消费骨架（AbstractStageConsumer）捕获后
 * 跳过全部自动重试直接投死信，由死信消费者统一落 FAILED 交用户处理。
 */
public class NonRetryableException extends RuntimeException {

    public NonRetryableException(String message) {
        super(message);
    }

    public NonRetryableException(String message, Throwable cause) {
        super(message, cause);
    }
}
