package com.wisebase.kb.controller;

import com.wisebase.common.result.PageResult;
import com.wisebase.common.result.Result;
import com.wisebase.kb.dto.KnowledgeBaseCreateRequest;
import com.wisebase.kb.dto.KnowledgeBaseQuery;
import com.wisebase.kb.dto.KnowledgeBaseUpdateRequest;
import com.wisebase.kb.dto.KnowledgeBaseVO;
import com.wisebase.kb.service.KnowledgeBaseService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库接口
 */
@RestController
@RequestMapping("/api/kb")
@RequiredArgsConstructor
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;

    /** 创建知识库 */
    @PostMapping
    public Result<KnowledgeBaseVO> create(@Valid @RequestBody KnowledgeBaseCreateRequest request) {
        return Result.success("创建成功", knowledgeBaseService.create(request));
    }

    /** 分页查询当前租户的知识库（PageResult 已继承 Result，直接返回，避免二次包装） */
    @GetMapping
    public PageResult<KnowledgeBaseVO> page(@Valid KnowledgeBaseQuery query) {
        return knowledgeBaseService.page(query);
    }

    /** 知识库详情 */
    @GetMapping("/{id}")
    public Result<KnowledgeBaseVO> detail(@PathVariable Long id) {
        return Result.success(knowledgeBaseService.detail(id));
    }

    /** 更新知识库 */
    @PutMapping("/{id}")
    public Result<KnowledgeBaseVO> update(@PathVariable Long id,
                                          @Valid @RequestBody KnowledgeBaseUpdateRequest request) {
        return Result.success("更新成功", knowledgeBaseService.update(id, request));
    }

    /** 删除知识库（软删除，级联软删其下文档） */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        knowledgeBaseService.delete(id);
        return Result.success();
    }
}
