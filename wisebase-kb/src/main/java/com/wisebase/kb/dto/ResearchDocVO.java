package com.wisebase.kb.dto;

/**
 * 研究素材入库结果。
 *
 * @param docId  文档 ID（复用时返回已有文档）
 * @param reused true=该来源已入库过，本次直接复用未重复入库
 */
public record ResearchDocVO(Long docId, boolean reused) {
}
