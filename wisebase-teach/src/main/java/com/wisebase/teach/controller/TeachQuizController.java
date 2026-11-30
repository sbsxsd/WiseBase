package com.wisebase.teach.controller;

import com.wisebase.common.result.Result;
import com.wisebase.teach.dto.QuizGenerateRequest;
import com.wisebase.teach.dto.QuizResultVO;
import com.wisebase.teach.dto.QuizSubmitRequest;
import com.wisebase.teach.dto.QuizVO;
import com.wisebase.teach.service.TeachQuizService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 随堂测验接口（P3）：生成（同步 LLM，3-5 题）、查询最近一次、提交判分。
 */
@RestController
@RequestMapping("/api/teach/lessons/{id}/quizzes")
@RequiredArgsConstructor
public class TeachQuizController {

    private final TeachQuizService quizService;

    /** 生成测验：body.sectionSeq 为空表示全文出题 */
    @PostMapping
    public Result<QuizVO> generate(@PathVariable Long id, @RequestBody(required = false) QuizGenerateRequest request) {
        QuizGenerateRequest body = request == null ? new QuizGenerateRequest() : request;
        return Result.success("测验已生成", quizService.generate(id, body));
    }

    /** 最近一次测验（不含答案与解析） */
    @GetMapping("/latest")
    public Result<QuizVO> latest(@PathVariable Long id) {
        return Result.success(quizService.latest(id));
    }

    /** 提交答案并判分：选择题自动判分，简答/代码题返回参考答案 */
    @PostMapping("/{quizId}/answers")
    public Result<QuizResultVO> submit(@PathVariable Long id, @PathVariable Long quizId,
                                       @Valid @RequestBody QuizSubmitRequest request) {
        return Result.success(quizService.submit(id, quizId, request));
    }
}
