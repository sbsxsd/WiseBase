package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 生成任务视图 */
@Data
public class JobVO {

    private Long jobId;
    private String jobType;
    private String status;
    private String phase;
    private Integer progress;
    private Integer totalSteps;
    private Integer doneSteps;
    private Integer failedSteps;
    private Long tokenUsed;
    private Long tokenBudget;
    private String error;
    private List<JobStepVO> steps;
}
