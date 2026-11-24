package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 章节视图 */
@Data
public class SectionVO {

    private Long id;
    private Integer seq;
    private String title;
    private String status;
    private Integer version;
    private String sectionType;
    private String objective;
    private String contentMd;
    private String contentHtml;
    private List<CitationVO> citations;
    private String error;
}
