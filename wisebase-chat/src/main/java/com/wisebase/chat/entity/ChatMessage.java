package com.wisebase.chat.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 对话消息表实体（主键自增，物理保留——消息不删，反馈走 feedback 字段）。
 */
@Data
@TableName("chat_message")
public class ChatMessage {

    public static final String ROLE_USER = "USER";
    public static final String ROLE_ASSISTANT = "ASSISTANT";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sessionId;

    /** 角色：USER / ASSISTANT（SYSTEM 不落库，仅存在于 Prompt 中） */
    private String role;

    /** 消息内容（回答为最终全文） */
    private String content;

    /** 引用溯源 JSON：[{chunkId,docId,docName,seq,score}]，仅 ASSISTANT 消息有 */
    private String refs;

    /** 回答所用模型 */
    private String model;

    private Integer inputTokens;

    private Integer outputTokens;

    /** 生成段耗时 ms（从开始订阅 LLM 流到流结束，不含前置检索与落库） */
    private Integer latencyMs;

    /** 首 Token 延迟 ms，仅流式有 */
    private Integer firstTokenMs;

    /** 反馈：1 赞 / -1 踩 / NULL 未评价 */
    private Integer feedback;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
