package com.wisebase.teach.dto;

import com.wisebase.teach.entity.TeachGoal;
import lombok.Data;

import java.time.LocalDateTime;

/** 学习目标列表条目（不含澄清问题，避免列表页触发逐条澄清计算） */
@Data
public class GoalListItemVO {

    private Long id;
    private String title;
    private String topic;
    private String subject;
    private String goalType;
    private String status;
    private Integer clarityScore;
    private String learnerLevel;
    private String purpose;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public static GoalListItemVO from(TeachGoal goal) {
        GoalListItemVO vo = new GoalListItemVO();
        vo.setId(goal.getId());
        vo.setTitle(goal.getTitle());
        vo.setTopic(goal.getTopic());
        vo.setSubject(goal.getSubject());
        vo.setGoalType(goal.getGoalType());
        vo.setStatus(goal.getStatus());
        vo.setClarityScore(goal.getClarityScore());
        vo.setLearnerLevel(goal.getLearnerLevel());
        vo.setPurpose(goal.getPurpose());
        vo.setCreateTime(goal.getCreateTime());
        vo.setUpdateTime(goal.getUpdateTime());
        return vo;
    }
}
