package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 测验题目：选项/答案/解析均以文本或 JSON 字符串存储 */
@Data
@TableName("teach_quiz_question")
public class TeachQuizQuestion {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long quizId;
    /** 题号（quiz 内从 1 开始） */
    private Integer seq;
    /** SINGLE / MULTI / SHORT / CODE */
    private String questionType;
    private String stem;
    /** JSON 字符串：选项数组 ["A. ...","B. ..."]，简答/代码题为 null */
    private String options;
    /** 选择题为选项字母（多选按字母顺序如 "AB"），简答/代码题为参考答案文本 */
    private String answer;
    /** 答案解析，可引用 [Sn] 来源序号；explain 为 MySQL 保留字，必须显式转义 */
    @TableField(value = "`explain`")
    private String explain;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
