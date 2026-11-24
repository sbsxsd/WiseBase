package com.wisebase.teach.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/** 创建学习目标请求 */
@Data
public class CreateGoalRequest {

    @NotBlank(message = "标题不能为空")
    private String title;

    private String topic;

    /** 首发固定 computer-ai，可为空由服务端补默认值 */
    private String subject;

    /** DOC_TO_LESSON / TOPIC_TO_PATH / CONTENT_TO_EXPLAIN */
    private String goalType;

    private List<Long> kbIds;
    private List<Long> docIds;
}
