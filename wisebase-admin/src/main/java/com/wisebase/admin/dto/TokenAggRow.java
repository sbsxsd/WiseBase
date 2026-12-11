package com.wisebase.admin.dto;

import lombok.Data;

/** 汇总聚合行（chat / teach 共用） */
@Data
public class TokenAggRow {
    private Long promptTokens;
    private Long completionTokens;
    private Long calls;

    public long total() {
        return nz(promptTokens) + nz(completionTokens);
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
}
