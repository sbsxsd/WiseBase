package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/** 文档意图识别请求 */
@Data
public class IntentSuggestRequest {

    private List<Long> docIds;
    private String content;
}
