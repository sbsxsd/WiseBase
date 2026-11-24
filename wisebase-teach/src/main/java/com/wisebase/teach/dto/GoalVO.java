package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 学习目标视图 */
@Data
public class GoalVO {

    private Long id;
    private String title;
    private String topic;
    private String subject;
    private String goalType;
    private String status;
    private Integer clarityScore;
    private String learnerLevel;
    private String purpose;
    private String timeBudget;

    /** 是否已收集齐信息 */
    private boolean ready;
    /** 未补齐槽位时的默认假设说明 */
    private String assumption;
    private List<ClarifyQuestion> questions;

    private List<Long> kbIds;
    private List<Long> docIds;
}
