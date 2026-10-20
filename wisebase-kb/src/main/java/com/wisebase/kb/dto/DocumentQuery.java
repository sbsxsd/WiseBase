package com.wisebase.kb.dto;

import com.wisebase.common.result.PageQuery;
import com.wisebase.kb.enums.DocStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 文档分页查询条件
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class DocumentQuery extends PageQuery {

    /** 文档名模糊匹配 */
    private String keyword;

    /** 处理状态过滤 */
    private DocStatus status;
}
