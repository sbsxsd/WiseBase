package com.wisebase.kb.embedding;

import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.kb.config.EmbeddingProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本向量化服务：批量切分 + 维度校验 + L2 归一化。
 *
 * <p>底层为 Spring AI 的 {@link EmbeddingModel}（OpenAI 兼容协议，base-url 指向 SiliconFlow，
 * 模型 BAAI/bge-m3）。429/5xx 的限流重试由 Spring AI 内置 RetryTemplate 处理
 * （spring.ai.retry.* 可调），本类不重复封装。
 *
 * <p>归一化说明：BGE-M3 返回的稠密向量不保证单位长度，写库前统一 L2 归一化，
 * 配合 Milvus IP 度量即等价余弦相似度（与设计文档 metric=IP 一致）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmbeddingService {

    private final EmbeddingModel embeddingModel;
    private final EmbeddingProperties properties;

    /**
     * 批量向量化：按 batch-size 分批调用，返回顺序与入参一致，向量已 L2 归一化
     */
    public List<float[]> embedAll(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        List<float[]> result = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += properties.getBatchSize()) {
            int to = Math.min(from + properties.getBatchSize(), texts.size());
            result.addAll(embedBatch(texts.subList(from, to)));
        }
        return result;
    }

    /** 单条向量化（检索 query / W4 RAG 检索用），已归一化 */
    public float[] embed(String text) {
        return embedAll(List.of(text)).get(0);
    }

    private List<float[]> embedBatch(List<String> batch) {
        List<float[]> vectors;
        try {
            vectors = embeddingModel.embed(batch);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            throw new BusinessException(ErrorCode.EMBEDDING_FAILED, "调用向量化模型失败：" + msg);
        }
        if (vectors.size() != batch.size()) {
            throw new BusinessException(ErrorCode.EMBEDDING_FAILED,
                    "向量化返回条数不匹配：期望 " + batch.size() + " 实际 " + vectors.size());
        }
        for (float[] v : vectors) {
            if (v.length != properties.getDimensions()) {
                throw new BusinessException(ErrorCode.EMBEDDING_FAILED,
                        "向量维度不匹配：期望 " + properties.getDimensions() + " 实际 " + v.length
                                + "，请检查 wisebase.embedding.dimensions 与模型配置是否一致");
            }
        }
        vectors.forEach(this::normalizeInPlace);
        return vectors;
    }

    /** 原地 L2 归一化 */
    private void normalizeInPlace(float[] v) {
        double sum = 0;
        for (float x : v) {
            sum += (double) x * x;
        }
        float norm = (float) Math.sqrt(sum);
        if (norm <= 1e-12f) {
            return;
        }
        for (int i = 0; i < v.length; i++) {
            v[i] /= norm;
        }
    }
}
