package com.wisebase.kb.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 文档处理状态机。
 *
 * <pre>
 * 第 2 周（同步管道）：
 *   UPLOADED → PARSING → SLICING → COMPLETED / FAILED
 * 第 3 周（接入向量化后）追加：
 *   SLICING → EMBEDDING → INDEXING → COMPLETED
 * </pre>
 */
@Getter
@RequiredArgsConstructor
public enum DocStatus {

    /** 已上传，待处理 */
    UPLOADED("UPLOADED"),
    /** 解析中：Tika 抽取纯文本 */
    PARSING("PARSING"),
    /** 切片中：文本切分为 chunk 并落库 */
    SLICING("SLICING"),
    /** 向量化中：调用 Embedding 模型（第 3 周启用） */
    EMBEDDING("EMBEDDING"),
    /** 索引中：写入 Milvus / ES（第 3 周启用） */
    INDEXING("INDEXING"),
    /** 处理完成，可被检索 */
    COMPLETED("COMPLETED"),
    /** 处理失败，可通过重试接口重跑 */
    FAILED("FAILED");

    /** 落库值，与 sql/01_schema.sql 中的注释保持一致 */
    @EnumValue
    private final String value;

    /** 是否为终态 */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED;
    }
}
