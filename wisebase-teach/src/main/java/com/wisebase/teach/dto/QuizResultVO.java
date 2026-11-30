package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 测验判分结果 */
@Data
public class QuizResultVO {

    private Long quizId;
    /** 客观题总数（SINGLE/MULTI，可自动判分） */
    private Integer objectiveTotal;
    /** 客观题答对数 */
    private Integer correctCount;
    /** 得分（0-100，客观题正确率；无客观题时为 null） */
    private Integer score;
    private List<QuizResultItemVO> items;
}
