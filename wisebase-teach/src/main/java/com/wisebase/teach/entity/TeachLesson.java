package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 讲解文档 */
@Data
@TableName("teach_lesson")
public class TeachLesson {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long userId;
    private Long goalId;
    private Long planItemId;
    private String title;
    private String subtitle;
    private String outputFormat;
    private String outputLanguage;
    /** DRAFT/QUEUED/PLANNING/OUTLINE_READY/CONFIRMED/GENERATING/REVIEWING/RENDERING/DONE/PARTIAL/FAILED */
    private String status;
    /** JSON 字符串：大纲快照 */
    private String outline;
    /** JSON 字符串：渲染目录 */
    private String toc;
    private String summary;
    /** JSON 字符串：技术版本锁定 */
    private String frameworkVersions;
    /** JSON 字符串：术语表 */
    private String glossary;
    private String htmlObjectKey;
    private String mdObjectKey;
    private Long htmlSize;
    private Integer wordCount;
    private Integer sectionCount;
    private Integer doneSectionCount;
    private Integer sourceCount;
    private Integer citationCount;
    private Integer qualityScore;
    private String model;
    private Long tokenUsed;
    private Integer genMs;
    private Integer version;
    private String learnStatus;
    private Integer readProgress;
    private LocalDateTime lastReadAt;
    private LocalDateTime completedAt;
    private Integer feedback;
    private String feedbackComment;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    private Integer deleted;
}
