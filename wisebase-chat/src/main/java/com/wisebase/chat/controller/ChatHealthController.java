package com.wisebase.chat.controller;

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
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatHealthController {

    @GetMapping("/ping")
    public Result<Map<String, Object>> ping() {
        return Result.success(Map.of(
                "service", "wisebase-chat",
                "status", "UP"
        ));
    }
}
