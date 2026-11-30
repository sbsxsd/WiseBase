package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 学习路线（P2 主题转路线） */
@Data
@TableName("teach_plan")
public class TeachPlan {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long userId;
    private Long goalId;
    private String title;
    private String summary;
    private String learnerLevel;
    private Integer stageCount;
    private Integer itemCount;
    /** 引用的技能图谱模板 ID（暂无模板库，为空表示 LLM 自主生成） */
    private Long templateId;
    /** DRAFT / CONFIRMED / GENERATING / DONE */
    private String status;
    /** 版本号（重规划自增） */
    private Integer version;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    private Integer deleted;
}
