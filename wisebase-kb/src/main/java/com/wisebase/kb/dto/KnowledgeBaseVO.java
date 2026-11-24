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
    /** USER / RESEARCH（内部研究库不会出现在普通列表） */
    private String kbType;
    /** 创建者用户ID，前端据此区分"我的/租户共享" */
    private Long ownerId;
    /** 当前用户是否可改删（创建者或 ADMIN）；只读的租户共享库为 false */
    private Boolean manageable;
    private Integer docCount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public static KnowledgeBaseVO from(KnowledgeBase entity, boolean manageable) {
        KnowledgeBaseVO vo = new KnowledgeBaseVO();
        vo.setId(entity.getId());
        vo.setName(entity.getName());
        vo.setDescription(entity.getDescription());
        vo.setEmbeddingModel(entity.getEmbeddingModel());
        vo.setSliceStrategy(entity.getSliceStrategy() == null ? null : entity.getSliceStrategy().getValue());
        vo.setSliceSize(entity.getSliceSize());
        vo.setSliceOverlap(entity.getSliceOverlap());
        vo.setVisibility(entity.getVisibility());
        vo.setKbType(entity.getKbType() == null ? null : entity.getKbType().getValue());
        vo.setOwnerId(entity.getOwnerId());
        vo.setManageable(manageable);
        vo.setDocCount(entity.getDocCount());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }
}
