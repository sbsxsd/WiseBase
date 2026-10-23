package com.wisebase.chat.dto;

import lombok.Data;

/**
 * 引用溯源条目：与 kb 服务 /api/search 的 SearchHitVO 字段对齐。
 * 存入 chat_message.refs（JSON），随消息历史返回前端。
 */
@Data
public class RefVO {

    private Long chunkId;

    private Long docId;

    private String docName;

    /** 切片序号（从 0 开始） */
    private Integer seq;

    private String content;

    /** RRF 融合得分，仅排序展示用 */
    private Double score;

    /** Rerank 精排语义相关度（0~1，有绝对含义，阈值兜底依据）；降级时为 null */
    private Double rerankScore;
}
