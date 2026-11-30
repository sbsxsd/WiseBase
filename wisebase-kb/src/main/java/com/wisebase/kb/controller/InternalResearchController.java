package com.wisebase.kb.controller;

import com.wisebase.common.result.Result;
import com.wisebase.kb.dto.ResearchDocVO;
import com.wisebase.kb.dto.ResearchIngestRequest;
import com.wisebase.kb.dto.ResearchKbVO;
import com.wisebase.kb.service.InternalResearchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内部研究素材接口：供 wisebase-teach 在权威检索后建库与入库。
 *
 * <p>不走 JWT 拦截器，由 InternalAuthFilter 校验 X-Internal-Token；
 * 租户/用户身份通过 X-Tenant-Id / X-User-Id 显式传递（MQ 线程无 UserContext）。
 */
@RestController
@RequestMapping("/api/internal")
@RequiredArgsConstructor
public class InternalResearchController {

    private final InternalResearchService researchService;

    /** 确保租户存在研究素材库，返回 kbId（已存在时 reused=true） */
    @PostMapping("/research/kb")
    public Result<ResearchKbVO> ensureKb(@RequestHeader("X-Tenant-Id") Long tenantId,
                                         @RequestHeader("X-User-Id") Long userId) {
        return Result.success(researchService.ensureResearchKb(tenantId, userId));
    }

    /** 网页素材入库，按来源去重键幂等；复用已有文档时 reused=true */
    @PostMapping("/research/doc")
    public Result<ResearchDocVO> ingest(@RequestHeader("X-Tenant-Id") Long tenantId,
                                        @RequestHeader("X-User-Id") Long userId,
                                        @Valid @RequestBody ResearchIngestRequest request) {
        return Result.success(researchService.ingestDocument(tenantId, userId, request));
    }
}
