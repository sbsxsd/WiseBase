package com.wisebase.teach.service;

import com.wisebase.common.modelconfig.ModelNameSupplier;
import com.wisebase.common.util.TokenEstimator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.stereotype.Service;

import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;

/**
 * LLM 统一调用入口：计量、异常转换、调用明细落库。
 *
 * <p>P0 使用同步调用；章节并发由 MQ 消费端控制。
 * TEACH-12：显式连接/读超时（见 AiConfig）+ 有界重试（仅瞬时错误重试一次，避免参数类
 * 错误翻倍计费）；对外统一错误文案，异常细节只进日志，防止上游栈信息泄露到前端。
 */
@Slf4j
@Service
public class LlmService {

    /** 总尝试次数：1 次原始调用 + 1 次瞬时错误重试 */
    private static final int MAX_ATTEMPTS = 2;

    /** 对外统一文案：不携带任何上游异常细节 */
    private static final String GENERIC_ERROR = "模型调用失败，请稍后重试";

    private final ChatClient chatClient;
    private final AiCallService aiCallService;
    private final ModelNameSupplier modelNameSupplier;

    public LlmService(ChatClient chatClient,
                      AiCallService aiCallService,
                      ModelNameSupplier modelNameSupplier) {
        this.chatClient = chatClient;
        this.aiCallService = aiCallService;
        this.modelNameSupplier = modelNameSupplier;
    }

    public String complete(String scene, Long tenantId, Long jobId, Long lessonId,
                           String system, String user) {
        long start = System.currentTimeMillis();
        int promptTokens = TokenEstimator.estimate(user);
        Exception lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                // P1-2 真实计量：取响应元数据中的 usage（OpenAI 兼容协议同步返回），
                // 拿不到时回退估算，保证计量链路不因上游差异中断
                org.springframework.ai.chat.model.ChatResponse response = chatClient.prompt()
                        .system(system)
                        .user(user)
                        .call()
                        .chatResponse();
                String content = response == null ? null : response.getResult().getOutput().getText();
                if (content == null || content.isBlank()) {
                    throw new IllegalStateException("模型返回空内容");
                }
                Integer[] usage = realUsage(response);
                aiCallService.record(tenantId, jobId, null, lessonId, scene, modelNameSupplier.currentModelName(),
                        usage[0] != null ? usage[0] : promptTokens,
                        usage[1] != null ? usage[1] : TokenEstimator.estimate(content),
                        (int) (System.currentTimeMillis() - start), true, null);
                return content;
            } catch (Exception e) {
                lastError = e;
                log.warn("[teach-llm] 第 {}/{} 次调用失败 scene={}, jobId={}: {}",
                        attempt, MAX_ATTEMPTS, scene, jobId, e.getMessage());
                if (attempt < MAX_ATTEMPTS && transientError(e)) {
                    continue;
                }
                break;
            }
        }
        aiCallService.record(tenantId, jobId, null, lessonId, scene, modelNameSupplier.currentModelName(),
                promptTokens, 0, (int) (System.currentTimeMillis() - start), false,
                abbreviate(lastError == null ? null : lastError.getMessage()));
        log.error("[teach-llm] 调用失败（含重试）scene={}, jobId={}", jobId, lastError);
        throw new BusinessException(ErrorCode.LLM_CALL_FAILED, GENERIC_ERROR);
    }

    /**
     * 从响应元数据提取真实 [promptTokens, completionTokens]；缺失返回 [null, null]。
     * package-private 以便单元测试。
     */
    Integer[] realUsage(org.springframework.ai.chat.model.ChatResponse response) {
        try {
            Usage usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
            if (usage == null || usage.getPromptTokens() == null || usage.getCompletionTokens() == null
                    || usage.getPromptTokens() + usage.getCompletionTokens() <= 0) {
                return new Integer[]{null, null};
            }
            return new Integer[]{(int) usage.getPromptTokens(), (int) usage.getCompletionTokens()};
        } catch (Exception e) {
            return new Integer[]{null, null};
        }
    }

    /**
     * 仅连接/超时/网关类瞬时错误值得重试；参数、鉴权类错误重试同样失败，直接放弃。
     * Spring AI 1.0 内部自带 RetryTemplate（429/5xx 最多重试 10 次），其重试耗尽抛出的
     * RetryExhaustedException 不再进入外层重试，避免最坏 2×10 次调用。
     * package-private 以便单元测试。
     */
    boolean transientError(Exception e) {
        String text = (e.getClass().getSimpleName() + " " + e.getMessage()).toLowerCase();
        if (text.contains("retry") || text.contains("nontransient")) {
            return false;
        }
        return text.contains("timeout") || text.contains("timed out") || text.contains("connection")
                || text.contains("502") || text.contains("503") || text.contains("504")
                || text.contains("unavailable") || text.contains("overloaded");
    }

    private String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 300 ? text : text.substring(0, 300);
    }
}
