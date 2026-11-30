package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 学习路线阶段 */
@Data
@TableName("teach_plan_stage")
public class TeachPlanStage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long planId;
    /** 阶段序号（从 1 开始） */
    private Integer seq;
    private String title;
    private String objective;
    /** 阶段产出物 */
    private String outcome;
    /** 预计投入小时 */
    private BigDecimal estHours;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
