package com.wisebase.teach.service;

import com.wisebase.teach.entity.TeachAiCall;
import com.wisebase.teach.mapper.TeachAiCallMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 模型调用明细记录（旁路逻辑，失败不影响主流程） */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiCallService {

    private final TeachAiCallMapper aiCallMapper;

    public void record(Long tenantId, Long jobId, Long stepId, Long lessonId, String scene,
                       String model, int promptTokens, int completionTokens,
                       int costMs, boolean success, String error) {
        try {
            TeachAiCall call = new TeachAiCall();
            call.setTenantId(tenantId == null ? 0L : tenantId);
            call.setJobId(jobId);
            call.setStepId(stepId);
            call.setLessonId(lessonId);
            call.setScene(scene);
            call.setModel(model);
            call.setPromptTokens(promptTokens);
            call.setCompletionTokens(completionTokens);
            call.setCostMs(costMs);
            call.setSuccess(success ? 1 : 0);
            call.setError(error);
            aiCallMapper.insert(call);
        } catch (Exception e) {
            log.warn("[teach-ai-call] 明细落库失败 jobId={}: {}", jobId, e.getMessage());
        }
    }
}
