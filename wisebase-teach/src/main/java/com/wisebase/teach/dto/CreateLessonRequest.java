package com.wisebase.teach.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/** 创建讲解文档草稿 */
@Data
public class CreateLessonRequest {

    @NotNull(message = "goalId 不能为空")
    private Long goalId;

    private Long planItemId;
    private List<Long> kbIds;
    private List<Long> docIds;
    private String title;
    /** P0/P1 仅支持 zh-CN */
    private String outputLanguage;
}
