package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 讲解文档视图 */
@Data
public class LessonVO {

    private Long id;
    private Long goalId;
    private Long planItemId;
    private String title;
    private String subtitle;
    private String status;
    private Integer version;
    private String outputFormat;
    private String outputLanguage;
    private String summary;
    private Integer sectionCount;
    private Integer doneSectionCount;
    private Integer sourceCount;
    private Integer citationCount;
    private Integer qualityScore;
    private String learnStatus;
    private Integer readProgress;
    private List<OutlineSection> outline;
    private List<SectionVO> sections;
}
