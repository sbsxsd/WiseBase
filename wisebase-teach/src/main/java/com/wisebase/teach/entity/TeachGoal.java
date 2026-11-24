package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 学习目标 */
@Data
@TableName("teach_goal")
public class TeachGoal {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long userId;
    private String title;
    private String topic;
    /** 计算机/AI 首发学科标识，如 computer-ai */
    private String subject;
    /** DOC_TO_LESSON / TOPIC_TO_PATH / CONTENT_TO_EXPLAIN */
    private String goalType;
    private String learnerLevel;
    private String purpose;
    private String timeBudget;
    /** JSON 字符串：["CODE","DIAGRAM"] */
    private String preference;
    /** JSON 字符串：{key:{value,source,confidence}} */
    private String slots;
    private Integer clarityScore;
    /** JSON 字符串：[1,2] */
    private String kbIds;
    /** JSON 字符串：[11,12] */
    private String docIds;
    /** DRAFT / READY / CONFIRMED / ARCHIVED */
    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    private Integer deleted;
}
