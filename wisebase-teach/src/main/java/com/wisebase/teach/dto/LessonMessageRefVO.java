package com.wisebase.teach.dto;

import lombok.Data;

/** 课中问答引用条目：sourceId 对应 teach_source，沉淀补充章节时据此回填引用关系 */
@Data
public class LessonMessageRefVO {

    /** 资料序号，对应回答中的 [Sn] */
    private Integer index;
    private Long sourceId;
    private String docName;
    private String url;
    private Integer authorityLevel;
}
