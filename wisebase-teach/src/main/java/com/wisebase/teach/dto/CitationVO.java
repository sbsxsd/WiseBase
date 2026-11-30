package com.wisebase.teach.dto;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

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
    /** 网页来源的原始链接与域名（KB_CHUNK 为空） */
    private String url;
    private String domain;
    private LocalDate publishedAt;
    /** 原文快照对象 Key（存在时前端可请求预签名链接查看快照） */
    private String snapshotKey;
    /** 抓取时间（来源面板展示） */
    private LocalDateTime fetchedAt;
}
