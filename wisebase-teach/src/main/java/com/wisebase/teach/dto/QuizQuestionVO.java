package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 测验题目 VO（查询阶段不含答案与解析，提交判分后回填） */
@Data
public class QuizQuestionVO {

    private Long id;
    private Integer seq;
    /** SINGLE / MULTI / SHORT / CODE */
    private String questionType;
    private String stem;
    /** 选项数组 ["A. ...","B. ..."]，简答/代码题为 null */
    private List<String> options;
    /** 参考答案（仅判分结果中返回） */
    private String answer;
    /** 解析，可含 [Sn] 来源序号（仅判分结果中返回） */
    private String explain;
    /** 判分结果：true 正确 false 错误，简答/代码题无法自动判分为 null */
    private Boolean correct;
    /** 用户提交的答案（仅判分结果中返回） */
    private String userAnswer;
}
