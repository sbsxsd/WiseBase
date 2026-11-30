package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 学习路线课时（每课时对应一篇讲解文档） */
@Data
@TableName("teach_plan_item")
public class TeachPlanItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long planId;
    private Long stageId;
    /** 课时序号（阶段内） */
    private Integer seq;
    private String title;
    /** JSON 字符串：知识点 ["..."] */
    private String points;
    /** JSON 字符串：前置知识点 ["..."] */
    private String prereq;
    /** JSON 字符串：期望资源 ["DOC","CODE","DIAGRAM","QUIZ"] */
    private String resourceTypes;
    /** PENDING / GENERATING / DONE / PARTIAL / FAILED / SKIPPED */
    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
