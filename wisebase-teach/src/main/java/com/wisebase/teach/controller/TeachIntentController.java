package com.wisebase.teach.controller;

import com.wisebase.common.result.Result;
import com.wisebase.teach.dto.IntentSuggestRequest;
import com.wisebase.teach.dto.IntentSuggestVO;
import com.wisebase.teach.service.IntentService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 文档意图识别 */
@RestController
@RequestMapping("/api/teach/intents")
@RequiredArgsConstructor
public class TeachIntentController {

    private final IntentService intentService;

    @PostMapping("/suggest")
    public Result<IntentSuggestVO> suggest(@RequestBody IntentSuggestRequest request) {
        return Result.success(intentService.suggest(request));
    }
}
