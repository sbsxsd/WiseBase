package com.wisebase.kb.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档切片表实体。
 *
 * <p>注意：本表无 deleted 字段，切片删除为物理删除（文档删除/重建索引时整批清理），
 * 因此该实体不受全局逻辑删除配置影响。
 */
@Data
@TableName("kb_chunk")
public class KbChunk {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long docId;

    private Long kbId;

    private Long tenantId;

    /** 切片序号，从 0 开始 */
    private Integer seq;

    /** 切片原文 */
    private String content;

    /** Token 数量（估算值） */
    private Integer tokenCount;

    /** Milvus 主键，第 3 周写入向量时填充 */
    private String vectorId;

    /** 索引版本 */
    private Integer version;

    /** 切片内容 SHA-256，Embedding 缓存键（存量数据为 NULL） */
    private String contentHash;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
