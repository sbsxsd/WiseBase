package com.wisebase.teach.dto;

import lombok.Data;

/** 生成测验请求：sectionSeq 为空表示全文出题，否则只针对指定章节 */
@Data
public class QuizGenerateRequest {

    /** 出题范围章节序号（当前版本），为空表示全文 */
    private Integer sectionSeq;
}
