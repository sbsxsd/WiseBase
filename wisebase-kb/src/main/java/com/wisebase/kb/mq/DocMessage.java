package com.wisebase.kb.mq;

/**
 * 文档管道消息体。
 *
 * <p>刻意只带 docId：消费者从 DB 反查文档全量信息，天然容忍消息在途期间文档被删除/重置。
 * retryCount / lastError 仅在失败重试链路上有意义，段间首投递恒为 (0, null)。
 *
 * @param docId      文档 ID
 * @param retryCount 已自动重试的次数（首次投递为 0）
 * @param lastError  上一次失败的摘要原因（重试时携带，便于死信后落库展示）
 */
public record DocMessage(Long docId, int retryCount, String lastError) {

    public static DocMessage first(Long docId) {
        return new DocMessage(docId, 0, null);
    }

    /** 失败后生成重试消息：计数 +1 并记录原因 */
    public DocMessage nextRetry(String error) {
        return new DocMessage(docId, retryCount + 1, error);
    }
}
