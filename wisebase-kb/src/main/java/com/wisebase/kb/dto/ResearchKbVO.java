package com.wisebase.kb.dto;

/**
 * 研究素材库建库结果。
 *
 * @param kbId   研究素材库 ID（已存在时直接返回）
 * @param reused true=库已存在，本次未新建
 */
public record ResearchKbVO(Long kbId, boolean reused) {
}
