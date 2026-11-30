package com.wisebase.teach.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/** 增量更新提醒检查结果（P3）：网页来源抓取时间超过阈值时提醒用户重生成 */
@Data
public class RefreshCheckVO {

    /** 是否有过期来源 */
    private boolean stale;
    /** 过期来源数 */
    private int staleCount;
    /** 阈值天数 */
    private int staleDays;
    private List<StaleSource> sources;

    @Data
    public static class StaleSource {

        private Long sourceId;
        private String docName;
        private String url;
        /** 来源类型（仅 WEB 来源参与过期判断） */
        private String sourceType;
        private LocalDateTime fetchedAt;
        /** 距抓取已过去的天数 */
        private Integer daysOld;
        /** 引用该来源的章节序号（用于前端定位） */
        private List<Integer> sectionSeqs;
    }
}
