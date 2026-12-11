package com.wisebase.admin.controller;

import com.wisebase.admin.dto.ModelConfigRequest;
import com.wisebase.admin.dto.ModelConfigVO;
import com.wisebase.admin.service.ModelConfigService;
import com.wisebase.common.result.Result;
import com.wisebase.common.web.RequireRole;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理后台 - 模型配置（仅 ADMIN）：主备降级顺序维护、启停。
 */
@RestController
@RequestMapping("/api/admin/models")
@RequiredArgsConstructor
@RequireRole("ADMIN")
public class AdminModelConfigController {

    private final ModelConfigService modelConfigService;

    /** 模型配置列表（priority 升序 = 降级顺序） */
    @GetMapping
    public Result<List<ModelConfigVO>> list() {
        return Result.success(modelConfigService.list());
    }

    /** 新增模型配置 */
    @PostMapping
    public Result<ModelConfigVO> create(@Valid @RequestBody ModelConfigRequest request) {
        return Result.success("新增成功", modelConfigService.create(request));
    }

    /** 修改模型配置（apiKey 留空表示不修改） */
    @PutMapping("/{id}")
    public Result<ModelConfigVO> update(@PathVariable Long id,
                                        @Valid @RequestBody ModelConfigRequest request) {
        return Result.success("修改成功", modelConfigService.update(id, request));
    }

    /** 启停（status：1 启用 / 0 停用） */
    @PutMapping("/{id}/status")
    public Result<ModelConfigVO> toggleStatus(@PathVariable Long id,
                                              @RequestParam int status) {
        return Result.success("状态已更新", modelConfigService.toggleStatus(id, status));
    }

    /** 删除模型配置 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        modelConfigService.delete(id);
        return Result.success();
    }
}
