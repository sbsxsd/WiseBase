package com.wisebase.teach.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 文档意图识别结果 */
@Data
public class IntentSuggestVO {

    private Long docId;
    private String contentType;
    private Double confidence;
    private List<Action> actions;
    private String question;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Action {
        private String key;
        private String label;
    }
}
