package com.wisebase.teach.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 学习目标与共享来源关系 */
@Data
@TableName("teach_goal_source")
public class TeachGoalSource {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;
    private Long goalId;
    private Long sourceId;
    private LocalDateTime firstUsedAt;
}
