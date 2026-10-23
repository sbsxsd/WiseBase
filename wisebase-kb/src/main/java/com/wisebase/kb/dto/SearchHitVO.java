package com.wisebase.kb.dto;

import com.wisebase.kb.entity.KbChunk;
import lombok.Data;

/**
 * 混合检索单条命中：RRF 融合后的排序结果
 */
@Data
public class SearchHitVO {

    private Long chunkId;

    private Long docId;

    /** 所属文档名（回表补全，便于前端展示来源） */
    private String docName;

    private Integer seq;

    private String content;

    /** RRF 融合得分（多路排名倒数之和，仅用于排序展示，无绝对含义） */
    private Double score;

    /**
     * Rerank 精排语义相关度（0~1，有绝对含义，阈值兜底依据）。
     * 精排关闭或失败降级时为 null（jackson non_null 不输出该字段）。
     */
    private Double rerankScore;

    public static SearchHitVO from(KbChunk chunk, String docName, Double score) {
        SearchHitVO vo = new SearchHitVO();
        vo.setChunkId(chunk.getId());
        vo.setDocId(chunk.getDocId());
        vo.setDocName(docName);
        vo.setSeq(chunk.getSeq());
        vo.setContent(chunk.getContent());
        vo.setScore(score);
        return vo;
    }
}
