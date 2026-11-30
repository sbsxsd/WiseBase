package com.wisebase.teach.controller;

import com.wisebase.common.result.PageQuery;
import com.wisebase.common.result.PageResult;
import com.wisebase.common.result.Result;
import com.wisebase.teach.dto.CreateGoalRequest;
import com.wisebase.teach.dto.GoalListItemVO;
import com.wisebase.teach.dto.GoalMessageRequest;
import com.wisebase.teach.dto.GoalVO;
import com.wisebase.teach.service.TeachGoalService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 学习目标与澄清接口 */
@RestController
@RequestMapping("/api/teach/goals")
@RequiredArgsConstructor
public class TeachGoalController {

    private final TeachGoalService goalService;

    /** 创建学习目标草稿，同时返回第一轮澄清问题 */
    @PostMapping
    public Result<GoalVO> create(@Valid @RequestBody CreateGoalRequest request) {
        return Result.success("创建成功", goalService.create(request));
    }

    /** 我的学习目标列表（分页，按更新时间倒序） */
    @GetMapping
    public PageResult<GoalListItemVO> list(@Valid PageQuery query) {
        return goalService.list(query);
    }

    @GetMapping("/{id}")
    public Result<GoalVO> detail(@PathVariable Long id) {
        return Result.success(goalService.detail(id));
    }

    /** 回答澄清问题 */
    @PostMapping("/{id}/messages")
    public Result<GoalVO> answer(@PathVariable Long id, @RequestBody GoalMessageRequest request) {
        return Result.success(goalService.answer(id, request));
    }

    /** 确认画像，进入规划/生成 */
    @PostMapping("/{id}/confirm")
    public Result<Void> confirm(@PathVariable Long id) {
        goalService.confirm(id);
        return Result.success("已确认", null);
    }

    /** 归档学习目标（不删除其下讲解文档） */
    @PostMapping("/{id}/archive")
    public Result<Void> archive(@PathVariable Long id) {
        goalService.archive(id);
        return Result.success("已归档", null);
    }
}
