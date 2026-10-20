package com.wisebase.kb.dto;

import com.wisebase.kb.entity.KnowledgeBase;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库返回体
 */
@Data
public class KnowledgeBaseVO {

    private Long id;
    private String name;
    private String description;
    private String embeddingModel;
    private String sliceStrategy;
    private Integer sliceSize;
    private Integer sliceOverlap;
    private String visibility;
    private Integer docCount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public static KnowledgeBaseVO from(KnowledgeBase entity) {
        KnowledgeBaseVO vo = new KnowledgeBaseVO();
        vo.setId(entity.getId());
        vo.setName(entity.getName());
        vo.setDescription(entity.getDescription());
        vo.setEmbeddingModel(entity.getEmbeddingModel());
        vo.setSliceStrategy(entity.getSliceStrategy() == null ? null : entity.getSliceStrategy().getValue());
        vo.setSliceSize(entity.getSliceSize());
        vo.setSliceOverlap(entity.getSliceOverlap());
        vo.setVisibility(entity.getVisibility());
        vo.setDocCount(entity.getDocCount());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }
}
