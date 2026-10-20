package com.wisebase.common.util;

/**
 * Token 数量估算器。
 *
 * <p>第 2 周尚未接入真实分词器，先用启发式估算，够用于配额统计与切片长度控制：
 * 中日韩字符约 1 字 = 1 token，其余字符（英文/数字/符号）约 4 字符 = 1 token。
 *
 * <p>第 3 周接入 Embedding 模型后，可用真实 usage 数据校准（见项目设计文档 M2）。
 */
public final class TokenEstimator {

    private TokenEstimator() {
    }

    public static int estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjkCount = 0;
        int otherCount = 0;
        for (int i = 0; i < text.length(); i++) {
            if (isCjk(text.charAt(i))) {
                cjkCount++;
            } else {
                otherCount++;
            }
        }
        return cjkCount + (int) Math.ceil(otherCount / 4.0);
    }

    /** 判断是否为中日韩统一表意文字及其扩展区、中文标点 */
    private static boolean isCjk(char c) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
        return Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS.equals(block)
                || Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A.equals(block)
                || Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS.equals(block)
                || Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION.equals(block)
                || Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS.equals(block)
                || Character.UnicodeBlock.HIRAGANA.equals(block)
                || Character.UnicodeBlock.KATAKANA.equals(block)
                || Character.UnicodeBlock.HANGUL_SYLLABLES.equals(block);
    }
}
