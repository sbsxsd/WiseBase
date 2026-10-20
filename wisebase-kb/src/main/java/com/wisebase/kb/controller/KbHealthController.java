package com.wisebase.kb.controller;

import com.wisebase.common.result.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 健康检查 / 骨架占位接口
 */
@RestController
@RequestMapping("/api/kb")
@RequiredArgsConstructor
public class KbHealthController {

    /** 模块健康检查：验证服务已启动、公共基建（鉴权/traceId/统一返回）已生效 */
    @GetMapping("/ping")
    public Result<Map<String, Object>> ping() {
        return Result.success(Map.of(
                "service", "wisebase-kb",
                "status", "UP"
        ));
    }
}
