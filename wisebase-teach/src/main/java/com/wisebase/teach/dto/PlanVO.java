package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 路线详情（阶段 + 课时） */
@Data
public class PlanVO {

    private Long id;
    private Long goalId;
    private String title;
    private String summary;
    private String learnerLevel;
    private Integer stageCount;
    private Integer itemCount;
    private String status;
    private Integer version;
    private List<PlanStageVO> stages;
}
