package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 教学模型调用明细 */
@Data
@TableName("teach_ai_call")
public class TeachAiCall {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long jobId;
    private Long stepId;
    private Long lessonId;
    private String scene;
    private String model;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer costMs;
    private Integer success;
    private String error;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
