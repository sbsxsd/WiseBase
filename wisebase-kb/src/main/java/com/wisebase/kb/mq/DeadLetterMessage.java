package com.wisebase.kb.mq;

/**
 * 死信消息体：自动重试耗尽后由业务消费者投递，死信消费者据此统一 markFailed 落库。
 *
 * @param docId      文档 ID
 * @param stage      失败所在阶段的 routing key（doc.parse / doc.slice / doc.index）
 * @param retryCount 已自动重试的次数
 * @param reason     失败原因摘要（落库到 fail_reason，最长 500 字）
 */
public record DeadLetterMessage(Long docId, String stage, int retryCount, String reason) {
}
