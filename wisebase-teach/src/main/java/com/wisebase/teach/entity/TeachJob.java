package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 教学生成任务 */
@Data
@TableName("teach_job")
public class TeachJob {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long userId;
    private Long goalId;
    private Long planId;
    private Long lessonId;
    /** OUTLINE/PLAN/LESSON/SECTION_REGENERATE/LESSON_REGENERATE/EXPORT */
    private String jobType;
    private String idempotencyKey;
    /** QUEUED/RUNNING/DONE/PARTIAL/FAILED/CANCELED */
    private String status;
    /** OUTLINE/PLAN/RESEARCH/GENERATE/REVIEW/RENDER/EXPORT */
    private String phase;
    private Integer progress;
    private Integer totalSteps;
    private Integer doneSteps;
    private Integer failedSteps;
    private Long tokenBudget;
    private Long tokenUsed;
    private String error;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
