package com.wisebase.teach.service;

import com.wisebase.teach.entity.TeachAiCall;
import com.wisebase.teach.mapper.TeachAiCallMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/** 模型调用明细记录（旁路逻辑，失败不影响主流程） */
@Slf4j
@Service
public class AiCallService {

    /** 统一的 LLM 调用指标名，chat/agent/teach 共用同一前缀，便于 Grafana 按 service 聚合 */
    public static final String LLM_DURATION_METRIC = "wisebase.llm.duration";

    private final TeachAiCallMapper aiCallMapper;
    private final MeterRegistry meterRegistry;

    public AiCallService(TeachAiCallMapper aiCallMapper, MeterRegistry meterRegistry) {
        this.aiCallMapper = aiCallMapper;
        this.meterRegistry = meterRegistry;
    }

    public void record(Long tenantId, Long jobId, Long stepId, Long lessonId, String scene,
                       String model, int promptTokens, int completionTokens,
                       int costMs, boolean success, String error) {
        recordMetrics(scene, model, costMs, success);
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

    /** 指标埋点：调用耗时分布（按模型/场景）+ 成功失败计数，用于定位「生成慢在哪一步」 */
    private void recordMetrics(String scene, String model, int costMs, boolean success) {
        try {
            Timer.builder(LLM_DURATION_METRIC)
                    .description("LLM 调用耗时")
                    .tag("service", "teach")
                    .tag("scene", scene == null ? "unknown" : scene)
                    .tag("model", model == null ? "unknown" : model)
                    .tag("outcome", success ? "success" : "failure")
                    .register(meterRegistry)
                    .record(Math.max(costMs, 0), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            // 指标属旁路，任何异常不得影响主流程
            log.debug("[teach-ai-call] 指标记录失败: {}", e.getMessage());
        }
    }
}
