package com.wisebase.teach.dto;

import lombok.Data;

import java.util.Map;

/** 回答澄清问题 */
@Data
public class GoalMessageRequest {

    private String content;

    /** 结构化回答：key → value */
    private Map<String, String> answers;
}
