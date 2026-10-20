package com.wisebase.kb.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 文本切片策略。
 *
 * <p>SEMANTIC（语义切片，按句向量相似度断句）计划在第 6 周实现，
 * 当前仅作为占位，工厂中会抛出明确的"暂不支持"提示。
 */
@Getter
@RequiredArgsConstructor
public enum SliceStrategyType {

    /** 递归按分隔符切分后再合并，通用性最好，默认策略 */
    RECURSIVE("RECURSIVE"),
    /** 固定长度滑动窗口，实现简单但可能在句中截断 */
    FIXED("FIXED"),
    /** 语义切片（第 6 周实现） */
    SEMANTIC("SEMANTIC");

    @EnumValue
    private final String value;
}
