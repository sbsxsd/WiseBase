package com.wisebase.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 每日 AI 简报（daily_digest 表）。
 *
 * <p>表结构由 Flyway V1 创建，唯一键 (kb_id, digest_date) 保证同一天同一素材库只有一份简报；
 * create_time 由数据库默认值填充，无需应用侧赋值。
 */
@Data
@TableName("daily_digest")
public class DailyDigest {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    /** 关联的研究素材库 ID（每日素材入库到这里） */
    private Long kbId;

    private LocalDate digestDate;

    /** 来源 URL 列表（JSON 数组） */
    private String sourceUrls;

    /** AI 生成的简报正文（Markdown） */
    private String content;

    private LocalDateTime createTime;
}
