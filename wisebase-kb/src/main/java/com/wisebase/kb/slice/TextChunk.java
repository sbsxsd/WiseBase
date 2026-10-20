package com.wisebase.kb.slice;

/**
 * 切片结果
 *
 * @param seq        切片序号，从 0 开始
 * @param content    切片正文
 * @param tokenCount Token 数（估算值）
 */
public record TextChunk(int seq, String content, int tokenCount) {
}
