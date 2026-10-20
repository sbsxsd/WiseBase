package com.wisebase.kb.dto;

import com.wisebase.common.result.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 知识库分页查询条件
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class KnowledgeBaseQuery extends PageQuery {

    /** 名称/描述模糊匹配 */
    private String keyword;

    /** 可见性过滤 */
    private String visibility;
}
