package com.wisebase.teach.controller;

import com.wisebase.common.result.Result;
import com.wisebase.teach.dto.PlanGenerateRequest;
import com.wisebase.teach.dto.PlanOutlineSaveRequest;
import com.wisebase.teach.service.TeachPlanService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 学习路线接口（P2 主题转路线）：
 * 生成走异步 PLAN 任务，确认后才能批量生成课时讲解。
 */
@RestController
@RequestMapping("/api/teach")
@RequiredArgsConstructor
public class TeachPlanController {

    private final TeachPlanService planService;

    /** 生成路线（创建 PLAN 任务，异步） */
    @PostMapping("/goals/{id}/plans")
    public Result<Map<String, Object>> create(@PathVariable Long id) {
        return Result.success("已提交", planService.createPlan(id));
    }

    /** 路线详情（阶段 + 课时） */
    @GetMapping("/plans/{id}")
    public Result<?> detail(@PathVariable Long id) {
        return Result.success(planService.detail(id));
    }

    /** 确认路线（DRAFT → CONFIRMED） */
    @PostMapping("/plans/{id}/confirm")
    public Result<Void> confirm(@PathVariable Long id) {
        planService.confirm(id);
        return Result.success("已确认", null);
    }

    /** 路线学习/生成进度汇总 */
    @GetMapping("/plans/{id}/progress")
    public Result<Map<String, Object>> progress(@PathVariable Long id) {
        return Result.success(planService.progress(id));
    }

    /** 批量生成课时讲解（可指定 itemIds，同一课时不重复创建） */
    @PostMapping("/plans/{id}/generate")
    public Result<Map<String, Object>> generate(@PathVariable Long id,
                                                @RequestBody(required = false) PlanGenerateRequest request) {
        return Result.success("已提交",
                planService.generateLessons(id, request == null ? new PlanGenerateRequest() : request));
    }

    /** 保存用户编辑的路线结构（仅待确认状态） */
    @PutMapping("/plans/{id}/outline")
    public Result<?> saveOutline(@PathVariable Long id,
                                 @RequestBody PlanOutlineSaveRequest request) {
        return Result.success("已保存", planService.saveOutline(id, request));
    }

    /** 删除路线（存在课时文档时拒绝） */
    @DeleteMapping("/plans/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        planService.delete(id);
        return Result.success();
    }
}
