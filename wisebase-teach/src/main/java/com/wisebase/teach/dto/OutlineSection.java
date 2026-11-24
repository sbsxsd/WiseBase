package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 大纲章节 */
@Data
public class OutlineSection {

    private Integer seq;
    private String title;
    private String objective;
    private List<String> points;
    private Boolean needResearch;
    private Integer estWords;
}
