package com.wisebase.teach.controller;

import com.wisebase.common.result.Result;
import com.wisebase.teach.dto.JobVO;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.service.JobRetryService;
import com.wisebase.teach.service.TeachJobService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 生成任务接口 */
@RestController
@RequestMapping("/api/teach/jobs")
@RequiredArgsConstructor
public class TeachJobController {

    private final TeachJobService jobService;
    private final JobRetryService jobRetryService;

    @GetMapping("/{id}")
    public Result<JobVO> detail(@PathVariable Long id) {
        TeachJob job = jobService.requireOwned(id);
        return Result.success(jobService.toVO(job));
    }

    @PostMapping("/{id}/cancel")
    public Result<Void> cancel(@PathVariable Long id) {
        jobService.requireOwned(id);
        jobService.cancel(id);
        return Result.success("已取消", null);
    }

    @PostMapping("/{id}/retry")
    public Result<Void> retry(@PathVariable Long id) {
        jobRetryService.retry(id);
        return Result.success("已重新提交失败步骤", null);
    }
}
