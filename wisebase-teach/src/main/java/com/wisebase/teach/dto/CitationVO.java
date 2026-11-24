package com.wisebase.teach.dto;

import lombok.Data;

/** 章节引用视图（前端角标 / 来源面板） */
@Data
public class CitationVO {

    /** 章节内引用序号：1 对应 [S1] */
    private Integer index;
    private Long sourceId;
    private Long kbId;
    private Long chunkId;
    private Long docId;
    private String docName;
    private String quote;
    private String locator;
    private Double relevance;
    private Integer authorityLevel;
    private String sourceType;
}
