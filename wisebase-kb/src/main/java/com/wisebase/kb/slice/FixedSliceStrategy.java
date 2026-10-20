package com.wisebase.kb.slice;

import com.wisebase.common.util.TokenEstimator;
import com.wisebase.kb.enums.SliceStrategyType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 固定长度切片策略。
 *
 * <p>按 size 定长滑动窗口切分，步长 = size - overlap。
 * 实现最简单、切片长度最均匀，但可能在句子中间截断，适合日志、结构化文本等场景。
 */
@Component
public class FixedSliceStrategy implements SliceStrategy {

    @Override
    public SliceStrategyType type() {
        return SliceStrategyType.FIXED;
    }

    @Override
    public List<TextChunk> slice(String text, int size, int overlap) {
        if (text == null || text.isBlank()) {
            return Collections.emptyList();
        }
        int safeSize = Math.max(size, 100);
        int safeOverlap = Math.min(Math.max(overlap, 0), safeSize / 2);
        int step = safeSize - safeOverlap;

        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
        List<TextChunk> chunks = new ArrayList<>();
        int seq = 0;
        for (int start = 0; start < normalized.length(); start += step) {
            int end = Math.min(start + safeSize, normalized.length());
            String content = normalized.substring(start, end);
            if (!content.isBlank()) {
                chunks.add(new TextChunk(seq++, content, TokenEstimator.estimate(content)));
            }
            if (end >= normalized.length()) {
                break;
            }
        }
        return chunks;
    }
}
