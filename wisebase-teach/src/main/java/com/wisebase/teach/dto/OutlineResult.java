package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** LLM 大纲返回结构 */
@Data
public class OutlineResult {

    private String title;
    private String summary;
    private Boolean templateMissing;
    private List<OutlineSection> sections;
}
