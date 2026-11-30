package com.wisebase.teach.dto;

import lombok.Data;

import java.util.List;

/**
 * 路线规划 LLM 输出（JSON）：阶段 → 课时两级结构。
 */
@Data
public class PlanDraft {

    private String title;
    private String summary;
    /** 无模板自主生成时为 true，前端据此提示用户确认大纲 */
    private Boolean templateMissing;
    private List<Stage> stages;

    @Data
    public static class Stage {
        private Integer seq;
        private String title;
        private String objective;
        /** 阶段产出物，如「能独立搭建一个 REST 服务」 */
        private String outcome;
        /** 预计投入小时 */
        private Double estHours;
        private List<Item> items;
    }

    @Data
    public static class Item {
        private Integer seq;
        private String title;
        /** 知识点，如 ["IoC 容器","Bean 生命周期"] */
        private List<String> points;
        /** 前置知识点（必须在前面的课时或本课时内被解释） */
        private List<String> prereq;
        /** 期望资源类型：DOC / CODE / DIAGRAM / QUIZ */
        private List<String> resourceTypes;
    }
}
