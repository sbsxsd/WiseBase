package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 课中问答消息（USER 提问 / ASSISTANT 回答） */
@Data
@TableName("teach_lesson_message")
public class TeachLessonMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long lessonId;
    /** 提问时所在章节，可能为空 */
    private Long sectionId;
    /** USER / ASSISTANT */
    private String role;
    private String content;
    /** JSON 字符串：引用列表 [{index,sourceId,docName,url,authorityLevel}] */
    private String refs;
    private String model;
    private Integer tokenIn;
    private Integer tokenOut;
    private Integer latencyMs;
    /** 反馈：1 赞 -1 踩，其余为未评价 */
    private Integer feedback;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
