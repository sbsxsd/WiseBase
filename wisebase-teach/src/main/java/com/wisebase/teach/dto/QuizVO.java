package com.wisebase.teach.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/** 测验 VO（题目不含答案，防止提交前泄露） */
@Data
public class QuizVO {

    private Long id;
    private Long lessonId;
    private Long sectionId;
    /** 出题范围章节序号（全文测验为 null） */
    private Integer sectionSeq;
    private String status;
    private List<QuizQuestionVO> questions;
    /** 来源列表：解析中的 [Sn] 与此列表对应 */
    private List<LessonMessageRefVO> refs;
    private LocalDateTime createTime;
}
