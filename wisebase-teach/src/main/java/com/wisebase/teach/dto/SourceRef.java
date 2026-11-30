package com.wisebase.teach.dto;

import java.time.LocalDate;

/**
 * 检索命中的来源引用（Prompt 中的 [S1]..[Sn] 与之一一对应）。
 *
 * <p>KB_CHUNK 来源只带 kbId/chunkId/docId；WEB 来源带 url/domain/authorityLevel/snapshotKey，
 * 二者共用 index 与 content 参与引用落库。
 */
public record SourceRef(
        int index,
        String sourceType,
        Long kbId,
        Long chunkId,
        Long docId,
        String docName,
        Integer seq,
        String content,
        Double rerankScore,
        String url,
        String canonicalUrl,
        String domain,
        Integer authorityLevel,
        LocalDate publishedAt,
        /** 原文快照对象 Key，抓取失败或未开启抓取时为 null */
        String snapshotKey
) {

    /** 用户知识库切片 */
    public static SourceRef kbChunk(int index, Long kbId, Long chunkId, Long docId,
                                    String docName, Integer seq, String content, Double rerankScore) {
        return new SourceRef(index, "KB_CHUNK", kbId, chunkId, docId, docName, seq, content,
                rerankScore, null, null, null, null, null, null);
    }

    /** 权威检索命中的网页（无快照） */
    public static SourceRef web(int index, String title, String url, String canonicalUrl,
                                String domain, int authorityLevel, String content,
                                Double relevance, LocalDate publishedAt) {
        return web(index, title, url, canonicalUrl, domain, authorityLevel, content,
                relevance, publishedAt, null);
    }

    /** 权威检索命中的网页（带原文快照） */
    public static SourceRef web(int index, String title, String url, String canonicalUrl,
                                String domain, int authorityLevel, String content,
                                Double relevance, LocalDate publishedAt, String snapshotKey) {
        return new SourceRef(index, "WEB", null, null, null, title, null, content,
                relevance, url, canonicalUrl, domain, authorityLevel, publishedAt, snapshotKey);
    }

    public boolean isWeb() {
        return "WEB".equals(sourceType);
    }
}
