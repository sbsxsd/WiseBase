package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 学习目标澄清对话 */
@Data
@TableName("teach_intake_message")
public class TeachIntakeMessage {

    public static final String ROLE_USER = "USER";
    public static final String ROLE_ASSISTANT = "ASSISTANT";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long goalId;
    private String role;
    private String content;
    /** JSON 字符串：本轮结构化问题 */
    private String questions;
    /** JSON 字符串：用户回答 */
    private String answers;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
