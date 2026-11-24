package com.wisebase.teach.dto;

import lombok.Data;

/** 任务步骤视图 */
@Data
public class JobStepVO {

    private Integer seq;
    private String type;
    private Long refId;
    private String title;
    private String status;
    private Integer costMs;
    private Long tokenUsed;
    private String error;
}
