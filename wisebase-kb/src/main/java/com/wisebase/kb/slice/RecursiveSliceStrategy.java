package com.wisebase.kb.slice;

import com.wisebase.common.util.TokenEstimator;
import com.wisebase.kb.enums.SliceStrategyType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 递归切片策略（默认）。
 *
 * <p>两阶段处理：
 * <ol>
 *     <li>递归降级切分：先按段落（\n\n）切，仍超长则按换行、中文句号、逗号逐级降级，最后硬切，
 *         尽可能保证语义边界完整；</li>
 *     <li>相邻合并：把小片段拼回接近目标长度，并从上一块尾部回退 overlap 个字符作为下一块开头，
 *         避免关键信息正好落在切缝上。</li>
 * </ol>
 */
@Component
public class RecursiveSliceStrategy implements SliceStrategy {

    /** 分隔符优先级：从粗粒度到细粒度逐级降级 */
    private static final String[] SEPARATORS = {
            "\n\n", "\n", "。", "！", "？", "；", ". ", "! ", "? ", "; ", "，", ", ", " "
    };

    @Override
    public SliceStrategyType type() {
        return SliceStrategyType.RECURSIVE;
    }

    @Override
    public List<TextChunk> slice(String text, int size, int overlap) {
        if (text == null || text.isBlank()) {
            return Collections.emptyList();
        }
        int safeSize = Math.max(size, 100);
        // 重叠不得超过目标长度的一半，否则合并时会原地打转
        int safeOverlap = Math.min(Math.max(overlap, 0), safeSize / 2);

        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
        List<String> pieces = splitRecursively(normalized, 0, safeSize);
        List<String> chunks = merge(pieces, safeSize, safeOverlap);
        return toTextChunks(chunks);
    }

    /**
     * 递归降级切分：把 text 切成若干长度不超过 size 的片段
     */
    private List<String> splitRecursively(String text, int separatorIndex, int size) {
        if (text.length() <= size) {
            return new ArrayList<>(List.of(text));
        }
        if (separatorIndex >= SEPARATORS.length) {
            return hardSplit(text, size);
        }

        String separator = SEPARATORS[separatorIndex];
        List<String> parts = splitKeepingSeparator(text, separator);
        if (parts.size() <= 1) {
            // 当前分隔符切不开，换更细的分隔符
            return splitRecursively(text, separatorIndex + 1, size);
        }

        List<String> result = new ArrayList<>();
        for (String part : parts) {
            if (part.length() <= size) {
                result.add(part);
            } else {
                result.addAll(splitRecursively(part, separatorIndex + 1, size));
            }
        }
        return result;
    }

    /** 按分隔符切分，分隔符保留在前一段末尾（保持标点句读完整） */
    private List<String> splitKeepingSeparator(String text, String separator) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        int index;
        while ((index = text.indexOf(separator, start)) >= 0) {
            parts.add(text.substring(start, index + separator.length()));
            start = index + separator.length();
        }
        if (start < text.length()) {
            parts.add(text.substring(start));
        }
        return parts;
    }

    /** 无可用分隔符时的兜底：定长硬切 */
    private List<String> hardSplit(String text, int size) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < text.length(); i += size) {
            parts.add(text.substring(i, Math.min(i + size, text.length())));
        }
        return parts;
    }

    /** 相邻片段合并到接近 size，并保留 overlap 重叠 */
    private List<String> merge(List<String> pieces, int size, int overlap) {
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String piece : pieces) {
            if (piece == null || piece.isBlank()) {
                continue;
            }
            if (current.length() > 0 && current.length() + piece.length() > size) {
                String finished = current.toString();
                chunks.add(finished);
                current.setLength(0);
                current.append(tailOf(finished, overlap));
            }
            current.append(piece);
        }
        if (!current.isEmpty()) {
            chunks.add(current.toString());
        }
        return chunks;
    }

    private String tailOf(String source, int overlap) {
        if (overlap <= 0 || source.length() <= overlap) {
            return overlap <= 0 ? "" : source;
        }
        return source.substring(source.length() - overlap);
    }

    private List<TextChunk> toTextChunks(List<String> chunks) {
        List<TextChunk> result = new ArrayList<>(chunks.size());
        int seq = 0;
        for (String content : chunks) {
            if (content.isBlank()) {
                continue;
            }
            result.add(new TextChunk(seq++, content, TokenEstimator.estimate(content)));
        }
        return result;
    }
}
