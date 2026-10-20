package com.wisebase.kb.controller;

import com.wisebase.common.result.PageResult;
import com.wisebase.common.result.Result;
import com.wisebase.kb.dto.ChunkVO;
import com.wisebase.kb.dto.DocumentQuery;
import com.wisebase.kb.dto.DocumentVO;
import com.wisebase.kb.service.DocumentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 文档接口。
 *
 * <p>路径按资源层级设计：知识库下的文档用 /kb/{kbId}/documents，
 * 文档自身的操作（切片、重试、删除）用 /documents/{id}。
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class DocumentController {

    private final DocumentService documentService;

    /** 上传文档并触发解析切片 */
    @PostMapping("/kb/{kbId}/documents")
    public Result<DocumentVO> upload(@PathVariable Long kbId,
                                     @RequestPart("file") MultipartFile file) {
        return Result.success("上传成功", documentService.upload(kbId, file));
    }

    /** 文档列表（支持状态过滤与名称模糊查询）；PageResult 已继承 Result，直接返回 */
    @GetMapping("/kb/{kbId}/documents")
    public PageResult<DocumentVO> page(@PathVariable Long kbId, @Valid DocumentQuery query) {
        return documentService.page(kbId, query);
    }

    /** 查看切片明细，用于验证切片效果 */
    @GetMapping("/documents/{id}/chunks")
    public Result<List<ChunkVO>> chunks(@PathVariable Long id) {
        return Result.success(documentService.chunks(id));
    }

    /** 重试处理失败的文档 */
    @PostMapping("/documents/{id}/retry")
    public Result<Void> retry(@PathVariable Long id) {
        documentService.retry(id);
        return Result.success("已重新提交处理", null);
    }

    /** 删除文档（软删记录 + 删切片 + 删对象文件） */
    @DeleteMapping("/documents/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        documentService.delete(id);
        return Result.success();
    }
}
