package com.wisebase.teach.controller;

import com.wisebase.common.result.PageQuery;
import com.wisebase.common.result.PageResult;
import com.wisebase.common.result.Result;
import com.wisebase.teach.dto.CreateLessonRequest;
import com.wisebase.teach.dto.GenerateLessonRequest;
import com.wisebase.teach.dto.LessonListItemVO;
import com.wisebase.teach.dto.LessonVO;
import com.wisebase.teach.dto.OutlineSaveRequest;
import com.wisebase.teach.dto.ProgressRequest;
import com.wisebase.teach.dto.RefreshCheckVO;
import com.wisebase.teach.dto.SectionVO;
import com.wisebase.teach.service.TeachDepthService;
import com.wisebase.teach.service.TeachExportService;
import com.wisebase.teach.service.TeachLessonService;
import com.wisebase.teach.service.TeachRefreshService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** 讲解文档接口 */
@RestController
@RequestMapping("/api/teach/lessons")
@RequiredArgsConstructor
public class TeachLessonController {

    private final TeachLessonService lessonService;
    private final TeachDepthService depthService;
    private final TeachExportService exportService;
    private final TeachRefreshService refreshService;

    /** 创建文档草稿（不触发生成） */
    @PostMapping
    public Result<LessonVO> create(@Valid @RequestBody CreateLessonRequest request) {
        return Result.success("创建成功", lessonService.create(request));
    }

    /** 生成大纲（OUTLINE 任务） */
    @PostMapping("/{id}/outline")
    public Result<Map<String, Object>> outline(@PathVariable Long id) {
        return Result.success("已提交", Map.of("jobId", lessonService.outline(id)));
    }

    /** 保存用户编辑后的大纲 */
    @PutMapping("/{id}/outline")
    public Result<LessonVO> saveOutline(@PathVariable Long id,
                                        @Valid @RequestBody OutlineSaveRequest request) {
        return Result.success("已保存", lessonService.saveOutline(id, request));
    }

    /** 确认大纲 */
    @PostMapping("/{id}/confirm")
    public Result<Void> confirm(@PathVariable Long id) {
        lessonService.confirm(id);
        return Result.success("已确认", null);
    }

    /** 确认大纲后启动全文生成 */
    @PostMapping("/{id}/generate")
    public Result<Map<String, Object>> generate(@PathVariable Long id,
                                                @RequestBody(required = false) GenerateLessonRequest request) {
        GenerateLessonRequest req = request == null ? new GenerateLessonRequest() : request;
        return Result.success("已提交", Map.of("jobId", lessonService.generate(id, req)));
    }

    /** 我的讲解文档列表（分页，按更新时间倒序） */
    @GetMapping
    public PageResult<LessonListItemVO> list(@Valid PageQuery query) {
        return lessonService.list(query);
    }

    @GetMapping("/{id}")
    public Result<LessonVO> detail(@PathVariable Long id) {
        return Result.success(lessonService.detail(id));
    }

    @GetMapping("/{id}/sections")
    public Result<List<SectionVO>> sections(@PathVariable Long id,
                                            @RequestParam(required = false) Integer version) {
        return Result.success(lessonService.sections(id, version));
    }

    @GetMapping("/{id}/sections/{seq}")
    public Result<SectionVO> section(@PathVariable Long id, @PathVariable Integer seq) {
        return Result.success(lessonService.section(id, seq));
    }

    /** 渲染后的整篇 HTML */
    @GetMapping(value = "/{id}/html", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> html(@PathVariable Long id) {
        // SEC-09：nosniff 防止内容被嗅探为其他类型；CSP 兜底拦截内联脚本与外站资源
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy",
                        "default-src 'none'; style-src 'unsafe-inline'; img-src https: data:; "
                                + "base-uri 'none'; form-action 'none'")
                .body(lessonService.html(id));
    }

    /** 导出（P3）：format=html/md/pdf，以附件下载；文件名按 RFC 5987 编码支持中文 */
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id, @RequestParam String format) {
        TeachExportService.ExportFile file = exportService.export(id, format);
        String encoded = URLEncoder.encode(file.filename(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                // attachment 强制下载而非内联打开；filename* 兼容中文文件名
                .header("Content-Disposition", "attachment; filename*=UTF-8''" + encoded)
                .body(file.content());
    }

    /** 阅读进度上报（P1 完整 UI，P0 已可用） */
    @PutMapping("/{id}/progress")
    public Result<Void> progress(@PathVariable Long id, @Valid @RequestBody ProgressRequest request) {
        lessonService.progress(id, request);
        return Result.success();
    }

    /** 来源面板：签发原文快照的短时效预签名链接（仅限本文档引用过的来源） */
    @GetMapping("/{id}/sources/{sourceId}/snapshot-url")
    public Result<Map<String, Object>> snapshotUrl(@PathVariable Long id, @PathVariable Long sourceId) {
        return Result.success(lessonService.snapshotUrl(id, sourceId));
    }

    /** 单章重生成（版本 +1） */
    @PostMapping("/{id}/sections/{seq}/regenerate")
    public Result<Map<String, Object>> regenerateSection(@PathVariable Long id, @PathVariable Integer seq) {
        return Result.success("已提交", Map.of("jobId", lessonService.regenerateSection(id, seq)));
    }

    /** 生成章节速读摘要（三档讲解·速读档，惰性 LLM 生成并落库） */
    @PostMapping("/{id}/sections/{seq}/summary")
    public Result<Map<String, Object>> generateSummary(@PathVariable Long id, @PathVariable Integer seq) {
        return Result.success("速读摘要已生成",
                Map.of("seq", seq, "summaryMd", depthService.generateSummary(id, seq)));
    }

    /** 当前版本缺失速读摘要的章节序号列表（批量生成进度用） */
    @GetMapping("/{id}/summaries/missing")
    public Result<List<Integer>> missingSummaries(@PathVariable Long id) {
        return Result.success(depthService.missingSummarySeqs(id));
    }

    /** 增量更新提醒（P3）：检查文档引用的网页来源是否超过时效阈值 */
    @GetMapping("/{id}/refresh-check")
    public Result<RefreshCheckVO> refreshCheck(@PathVariable Long id) {
        return Result.success(refreshService.check(id));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        lessonService.delete(id);
        return Result.success();
    }
}
