package com.wisebase.teach.dto;

/**
 * 检索命中的来源引用（Prompt 中的 [S1]..[Sn] 与之一一对应）。
 */
public record SourceRef(
        int index,
        Long kbId,
        Long chunkId,
        Long docId,
        String docName,
        Integer seq,
        String content,
        Double rerankScore
) {
}
