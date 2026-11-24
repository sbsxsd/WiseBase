package com.wisebase.teach.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 澄清问题卡片 */
@Data
public class ClarifyQuestion {

    private String key;
    private String question;
    private List<Option> options;
    private boolean allowSkip;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Option {
        private String label;
        private String value;
    }
}
