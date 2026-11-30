package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 章节测验（P3）：一份测验挂在文档或某个章节下 */
@Data
@TableName("teach_quiz")
public class TeachQuiz {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long lessonId;
    /** 关联章节，全文测验时为空 */
    private Long sectionId;
    /** DRAFT / PUBLISHED */
    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
