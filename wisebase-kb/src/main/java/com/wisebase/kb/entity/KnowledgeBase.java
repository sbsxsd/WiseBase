package com.wisebase.kb.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.wisebase.kb.enums.KbType;
import com.wisebase.kb.enums.SliceStrategyType;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库表实体
 */
@Data
@TableName("knowledge_base")
public class KnowledgeBase {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属租户，所有查询必须带上以做数据隔离 */
    private Long tenantId;

    /** 创建者用户ID（0=历史数据，仅 ADMIN 可管理），用于 owner 维度的可见性与可管理性判定 */
    private Long ownerId;

    private String name;

    private String description;

    /** 向量模型标识，第 3 周启用 */
    private String embeddingModel;

    private SliceStrategyType sliceStrategy;

    /** 切片长度（字符） */
    private Integer sliceSize;

    /** 相邻切片重叠长度（字符） */
    private Integer sliceOverlap;

    /** PRIVATE / TENANT / PUBLIC */
    private String visibility;

    /** USER=用户库；RESEARCH=教学研究素材库（租户共享，普通列表不可见） */
    private KbType kbType;

    /** 文档数量（冗余字段，避免列表页 count 查询） */
    private Integer docCount;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    private Integer deleted;
}
