package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 教学来源（租户级共享研究库） */
@Data
@TableName("teach_source")
public class TeachSource {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    /** KB_CHUNK / WEB / UPLOAD / MANUAL */
    private String sourceType;
    /** chunk-{id} / web-{sha1(url)} / doc-{id} */
    private String sourceKey;
    private Long kbId;
    private Long docId;
    private Long chunkId;
    private String url;
    private String canonicalUrl;
    private String domain;
    /** 1 官方 / 2 权威机构 / 3 社区 / 4 一般 */
    private Integer authorityLevel;
    private Integer unverified;
    private String title;
    private String snippet;
    private String contentHash;
    private String snapshotKey;
    private LocalDate publishedAt;
    private LocalDateTime fetchedAt;
    /** PENDING/ACTIVE/EXPIRED/FAILED */
    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    private Integer deleted;
}
