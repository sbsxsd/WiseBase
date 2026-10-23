package com.wisebase.chat.service;

import com.wisebase.chat.config.SearchProperties;
import com.wisebase.chat.entity.ChatMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Query 改写（W6）：多轮对话中用户常用指代/省略（「它超时了怎么办」），
 * 直接拿去检索两路都失效。本服务结合最近 3 轮历史，用 LLM 把当前问题
 * 改写成一条独立、完整、不含指代的检索查询，再送混合检索。
 *
 * <p>失败策略：改写是增强项而非必需项——无历史、LLM 超时、输出异常时
 * 一律原样返回当前问题，绝不阻断问答主链路。
 *
 * <p>成本控制：小输出（maxTokens=128）、低温度、非流式单次调用，
 * 延迟增加约 0.5~1.5s，只在存在对话历史时触发。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QueryRewriteService {

    /** 拼入改写 Prompt 的历史条数（最近 3 轮），与 RagChatService 一致 */
    private static final int HISTORY_LIMIT = 6;

    /** 改写结果长度上限：超长视为模型输出异常，回退原问题 */
    private static final int MAX_REWRITE_LENGTH = 100;

    private final ChatClient chatClient;
    private final SearchProperties searchProperties;

    /**
     * 改写检索查询。
     *
     * @param question 当前问题
     * @param history  最近对话（升序），可为空
     * @return 改写后的查询；无需/失败时返回原问题
     */
    public String rewrite(String question, List<ChatMessage> history) {
        if (!searchProperties.isRewriteEnabled()
                || history == null || history.isEmpty() || question.length() > 200) {
            return question;
        }
        try {
            String prompt = buildPrompt(question, history);
            String rewritten = chatClient.prompt()
                    .user(prompt)
                    .options(OpenAiChatOptions.builder()
                            .maxTokens(128)
                            .temperature(0.1)
                            .build())
                    .call()
                    .content();
            if (rewritten == null || rewritten.isBlank()) {
                return question;
            }
            rewritten = rewritten.strip().replaceAll("^[\"'「『]+|[\"'」』]+$", "");
            if (rewritten.isEmpty() || rewritten.length() > MAX_REWRITE_LENGTH
                    || rewritten.contains("\n")) {
                log.warn("[Query改写] 输出异常，回退原问题: {}", abbreviate(rewritten));
                return question;
            }
            log.info("[Query改写] \"{}\" -> \"{}\"", question, rewritten);
            return rewritten;
        } catch (Exception e) {
            log.warn("[Query改写] 调用失败，回退原问题: {}", e.getMessage());
            return question;
        }
    }

    private String buildPrompt(String question, List<ChatMessage> history) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是检索查询改写器。根据【对话历史】把【当前问题】改写成一条独立完整的检索查询，")
                .append("要求：\n")
                .append("1. 补全代词（它/这个/那个/上面的）所指的具体对象；\n")
                .append("2. 保留原问题的关键词与意图，不超过 50 字；\n")
                .append("3. 只输出改写后的查询本身，不要任何解释、引号或前缀；\n")
                .append("4. 若问题本身已经完整，原样输出。\n\n【对话历史】\n");
        int from = Math.max(0, history.size() - HISTORY_LIMIT);
        for (int i = from; i < history.size(); i++) {
            ChatMessage m = history.get(i);
            sb.append(ChatMessage.ROLE_USER.equals(m.getRole()) ? "用户: " : "助手: ")
                    .append(abbreviate(m.getContent())).append('\n');
        }
        sb.append("\n【当前问题】").append(question);
        return sb.toString();
    }

    private String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 100 ? text : text.substring(0, 100) + "...";
    }
}
