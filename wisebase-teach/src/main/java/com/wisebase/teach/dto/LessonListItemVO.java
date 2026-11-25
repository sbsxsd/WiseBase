package com.wisebase.teach.dto;

import com.wisebase.teach.entity.TeachLesson;
import lombok.Data;

import java.time.LocalDateTime;

/** 讲解文档列表条目（不含大纲与章节正文） */
@Data
public class LessonListItemVO {

    private Long id;
    private Long goalId;
    private String title;
    private String subtitle;
    private String status;
    private Integer version;
    private Integer sectionCount;
    private Integer doneSectionCount;
    private Integer wordCount;
    private Integer qualityScore;
    private String learnStatus;
    private Integer readProgress;
    private LocalDateTime lastReadAt;
    private LocalDateTime updateTime;

    public static LessonListItemVO from(TeachLesson lesson) {
        LessonListItemVO vo = new LessonListItemVO();
        vo.setId(lesson.getId());
        vo.setGoalId(lesson.getGoalId());
        vo.setTitle(lesson.getTitle());
        vo.setSubtitle(lesson.getSubtitle());
        vo.setStatus(lesson.getStatus());
        vo.setVersion(lesson.getVersion());
        vo.setSectionCount(lesson.getSectionCount());
        vo.setDoneSectionCount(lesson.getDoneSectionCount());
        vo.setWordCount(lesson.getWordCount());
        vo.setQualityScore(lesson.getQualityScore());
        vo.setLearnStatus(lesson.getLearnStatus());
        vo.setReadProgress(lesson.getReadProgress());
        vo.setLastReadAt(lesson.getLastReadAt());
        vo.setUpdateTime(lesson.getUpdateTime());
        return vo;
    }
}
