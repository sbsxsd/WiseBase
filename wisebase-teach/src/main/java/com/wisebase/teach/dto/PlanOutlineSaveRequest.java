package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/**
 * 保存用户编辑后的路线结构（阶段 → 课时），整体替换。
 */
@Data
public class PlanOutlineSaveRequest {

    /** 路线标题，为空保持不变 */
    private String title;

    /** 路线概述，为空保持不变 */
    private String summary;

    private List<StageSpec> stages;

    @Data
    public static class StageSpec {
        private String title;
        private String objective;
        private String outcome;
        private Double estHours;
        private List<ItemSpec> items;
    }

    @Data
    public static class ItemSpec {
        private String title;
        private List<String> points;
        private List<String> prereq;
        private List<String> resourceTypes;
    }
}
