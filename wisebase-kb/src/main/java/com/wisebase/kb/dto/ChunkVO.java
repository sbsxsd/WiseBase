package com.wisebase.kb.dto;

import com.wisebase.kb.entity.KbChunk;
import lombok.Data;

/**
 * 切片返回体
 */
@Data
public class ChunkVO {

    private Long id;
    private Integer seq;
    private String content;
    private Integer tokenCount;

    public static ChunkVO from(KbChunk entity) {
        ChunkVO vo = new ChunkVO();
        vo.setId(entity.getId());
        vo.setSeq(entity.getSeq());
        vo.setContent(entity.getContent());
        vo.setTokenCount(entity.getTokenCount());
        return vo;
    }
}
