package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 讲解文档章节（按文档版本隔离） */
@Data
@TableName("teach_lesson_section")
public class TeachLessonSection {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long lessonId;
    private Integer version;
    private Integer seq;
    /** NORMAL / SUPPLEMENT */
    private String sectionType;
    private String title;
    private String objective;
    private String contentMd;
    private String contentHtml;
    /** 速读档要点摘要（Markdown，惰性生成），版本复制时随章节拷贝 */
    private String summaryMd;
    /** PENDING/RESEARCHING/GENERATING/REVIEWING/DONE/FAILED/SKIPPED */
    private String status;
    private String citations;
    private String qualityJson;
    private Integer researchMs;
    private Integer tokenIn;
    private Integer tokenOut;
    private Integer genMs;
    private Integer retryCount;
    private String error;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
