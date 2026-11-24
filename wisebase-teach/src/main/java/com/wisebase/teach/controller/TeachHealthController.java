package com.wisebase.teach.controller;

import com.wisebase.common.result.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 健康检查（免鉴权） */
@RestController
@RequestMapping("/api/teach")
public class TeachHealthController {

    @GetMapping("/ping")
    public Result<String> ping() {
        return Result.success("wisebase-teach pong");
    }
}
