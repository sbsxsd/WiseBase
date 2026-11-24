package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 章节引用关系 */
@Data
@TableName("teach_lesson_citation")
public class TeachLessonCitation {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long lessonId;
    private Long sectionId;
    private Long sourceId;
    private String quote;
    private String locator;
    private BigDecimal relevance;
    private Integer orderNo;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
