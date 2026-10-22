package com.wisebase.kb.controller;

import com.wisebase.common.result.Result;
import com.wisebase.kb.dto.SearchHitVO;
import com.wisebase.kb.dto.SearchRequest;
import com.wisebase.kb.service.HybridSearchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 检索接口
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class SearchController {

    private final HybridSearchService hybridSearchService;

    /** 混合检索：向量 + BM25 双路召回，RRF 融合排序 */
    @PostMapping("/search")
    public Result<List<SearchHitVO>> search(@Valid @RequestBody SearchRequest request) {
        return Result.success(hybridSearchService.search(request));
    }
}
