package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 路线课时视图 */
@Data
public class PlanItemVO {

    private Long id;
    private Integer seq;
    private String title;
    private List<String> points;
    private List<String> prereq;
    private List<String> resourceTypes;
    /** PENDING / GENERATING / DONE / PARTIAL / FAILED / SKIPPED */
    private String status;
    /** 关联的讲解文档 ID（progress 汇总时回填，未生成为空） */
    private Long lessonId;
    /** 关联文档的生成状态（progress 汇总时回填） */
    private String lessonStatus;
    /** 关联文档的学习状态（progress 汇总时回填） */
    private String learnStatus;
}
