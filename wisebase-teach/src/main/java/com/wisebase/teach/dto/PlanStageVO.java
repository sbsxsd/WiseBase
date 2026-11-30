package com.wisebase.teach.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/** 路线阶段视图 */
@Data
public class PlanStageVO {

    private Long id;
    private Integer seq;
    private String title;
    private String objective;
    private String outcome;
    private BigDecimal estHours;
    private List<PlanItemVO> items;
}
