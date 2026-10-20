package com.wisebase.common.util;

import cn.hutool.core.util.IdUtil;

/**
 * 全局 ID 生成器：基于雪花算法，用于切片向量主键（Milvus vector_id）等跨存储场景。
 *
 * <p>说明：业务表主键仍使用 MySQL 自增，仅跨库/跨存储需要全局唯一 ID 时使用本工具。
 */
public final class IdGenerator {

    private IdGenerator() {
    }

    /**
     * 雪花 ID（字符串形式，可直接作为 Milvus 主键）
     */
    public static String nextIdStr() {
        return IdUtil.getSnowflakeNextIdStr();
    }

    public static long nextId() {
        return IdUtil.getSnowflakeNextId();
    }
}
