package com.wisebase.teach.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;

/** LLM 返回的测验题草稿（JSON 数组元素），多余字段忽略 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class QuizDraft {

    private String type;
    private String stem;
    private List<String> options;
    private String answer;
    private String explain;
}
