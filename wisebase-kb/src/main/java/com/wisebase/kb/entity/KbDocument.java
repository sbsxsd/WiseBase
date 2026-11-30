package com.wisebase.kb.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.wisebase.kb.enums.DocStatus;
import com.wisebase.kb.enums.DocType;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库文档表实体
 */
@Data
@TableName("kb_document")
public class KbDocument {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long kbId;

    private Long tenantId;

    /** 原始文件名，用于展示与类型推断 */
    private String docName;

    private DocType docType;

    /** MinIO 对象 Key */
    private String objectKey;

    /** 网页来源 URL（教学研究素材，内部入库时回填） */
    private String sourceUrl;

    /** 外部来源去重键（教学研究素材，web-{sha256(canonicalUrl)}） */
    private String sourceKey;

    private Long fileSize;

    private DocStatus status;

    /** 失败原因，便于前端展示与排查 */
    private String failReason;

    /** 切片数量 */
    private Integer chunkCount;

    /** 已重试次数 */
    private Integer retryCount;

    /** 索引版本，重建索引时自增（第 3 周启用） */
    private Integer version;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    private Integer deleted;
}
