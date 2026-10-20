package com.wisebase.kb.slice;

import com.wisebase.kb.enums.SliceStrategyType;

import java.util.List;

/**
 * 文本切片策略。
 *
 * <p>不同文档结构适配不同策略，通过 {@link SliceStrategyFactory} 按知识库配置选择。
 */
public interface SliceStrategy {

    /** 策略类型，用于工厂注册与查找 */
    SliceStrategyType type();

    /**
     * 切分文本
     *
     * @param text    待切分原文
     * @param size    目标切片长度（字符）
     * @param overlap 相邻切片重叠长度（字符）
     * @return 切片列表，顺序即 seq
     */
    List<TextChunk> slice(String text, int size, int overlap);
}
