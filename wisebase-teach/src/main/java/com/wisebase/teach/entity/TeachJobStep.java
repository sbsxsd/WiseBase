package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 教学生成任务步骤 */
@Data
@TableName("teach_job_step")
public class TeachJobStep {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long jobId;
    private Integer seq;
    /** OUTLINE/SECTION/REVIEW/RENDER/EXPORT */
    private String stepType;
    private Long refId;
    private String title;
    /** PENDING/RUNNING/DONE/FAILED/SKIPPED */
    private String status;
    private Integer retryCount;
    private Long tokenUsed;
    private Integer costMs;
    private String error;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
