package com.wisebase.admin.controller;

import com.wisebase.admin.dto.UsageSummaryVO;
import com.wisebase.admin.service.UsageReportService;
import com.wisebase.common.result.Result;
import com.wisebase.common.web.RequireRole;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 管理后台 - 用量报表（仅 ADMIN）。
 *
 * <p>一次性返回总量、按模型、按租户、按日四组维度，避免前端多次请求。
 */
@RestController
@RequestMapping("/api/admin/usage")
@RequiredArgsConstructor
@RequireRole("ADMIN")
public class AdminUsageController {

    private final UsageReportService usageReportService;

    /**
     * 用量汇总报表；日期缺省为最近 30 天（含今天）。
     *
     * @param startDate 起始日（含），格式 yyyy-MM-dd
     * @param endDate   结束日（含），格式 yyyy-MM-dd
     */
    @GetMapping("/summary")
    public Result<UsageSummaryVO> summary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return Result.success(usageReportService.summary(startDate, endDate));
    }
}
