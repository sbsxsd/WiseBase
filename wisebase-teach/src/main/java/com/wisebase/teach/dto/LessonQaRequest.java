package com.wisebase.teach.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 课中问答请求 */
@Data
public class LessonQaRequest {

    @NotBlank(message = "问题不能为空")
    @Size(max = 1000, message = "问题长度不能超过 1000 字")
    private String question;

    /** 提问时所在章节序号（当前版本），可为空表示不限定章节 */
    private Integer sectionSeq;
}
