package com.wisebase.agent.controller;

import com.wisebase.agent.dto.DigestVO;
import com.wisebase.agent.service.DailyDigestService;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.result.Result;
import com.wisebase.common.web.RequireRole;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 每日简报接口：查询最新/指定日期简报；ADMIN 可手动触发一次生成。
 */
@RestController
@RequestMapping("/api/agent/digests")
@RequiredArgsConstructor
public class DigestController {

    private final DailyDigestService digestService;

    /** 当前租户最新一份简报（无数据时 data 为 null） */
    @GetMapping("/latest")
    public Result<DigestVO> latest() {
        return Result.success(digestService.latest(UserContext.getTenantId()));
    }

    /** 指定日期简报 */
    @GetMapping
    public Result<DigestVO> byDate(@RequestParam("date")
                                   @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return Result.success(digestService.byDate(UserContext.getTenantId(), date));
    }

    /**
     * 手动生成（仅 ADMIN）：默认生成当天，已存在则直接返回；
     * force=true 时覆盖当天已有简报（重新采集与生成，会消耗 Token）。
     */
    @PostMapping("/run")
    @RequireRole("ADMIN")
    public Result<DigestVO> run(@RequestParam(value = "date", required = false)
                                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                @RequestParam(value = "force", defaultValue = "false") boolean force) {
        return Result.success("简报已生成", digestService.runNow(date, force));
    }
}
