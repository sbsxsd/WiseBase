package com.wisebase.teach.enums;

/**
 * 学习路线状态。
 *
 * <pre>
 * DRAFT      待确认（规划生成后停留，可重规划覆盖）
 * CONFIRMED  已确认（允许批量生成课时）
 * GENERATING 课时批量生成中
 * DONE       全部课时生成完成
 * </pre>
 */
public enum PlanStatus {
    DRAFT, CONFIRMED, GENERATING, DONE
}
