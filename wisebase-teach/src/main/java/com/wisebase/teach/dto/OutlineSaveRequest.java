package com.wisebase.teach.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

/** 保存用户编辑后的大纲 */
@Data
public class OutlineSaveRequest {

    @NotEmpty(message = "大纲章节不能为空")
    private List<OutlineSection> sections;
}
