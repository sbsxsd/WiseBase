package com.wisebase.kb.controller;

import com.wisebase.common.result.Result;
import com.wisebase.kb.dto.SearchHitVO;
import com.wisebase.kb.dto.SearchRequest;
import com.wisebase.kb.service.HybridSearchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 内部检索接口：供 wisebase-teach 等内部服务调用。
 *
 * <p>不走 JWT 拦截器，由 InternalAuthFilter 校验 X-Internal-Token；
 * 租户/用户身份通过 X-Tenant-Id / X-User-Id 显式传递（MQ 线程无 UserContext）。
 */
@RestController
@RequestMapping("/api/internal")
@RequiredArgsConstructor
public class InternalSearchController {

    private final HybridSearchService hybridSearchService;

    @PostMapping("/search")
    public Result<List<SearchHitVO>> search(@RequestHeader("X-Tenant-Id") Long tenantId,
                                            @RequestHeader("X-User-Id") Long userId,
                                            @Valid @RequestBody SearchRequest request) {
        return Result.success(hybridSearchService.searchInternal(tenantId, userId, request));
    }
}
