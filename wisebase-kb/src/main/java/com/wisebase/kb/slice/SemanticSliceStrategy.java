package com.wisebase.kb.slice;

import com.wisebase.common.util.TokenEstimator;
import com.wisebase.kb.embedding.EmbeddingCacheService;
import com.wisebase.kb.embedding.EmbeddingService;
import com.wisebase.kb.enums.SliceStrategyType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 语义切片策略（W6）。
 *
 * <p>核心思想：递归/固定切片只按「字符」与「标点」切，标题、列表、跨句主题都可能被搅在一起；
 * 语义切片把文本先切成句子，用 Embedding 向量计算相邻句的余弦相似度，
 * 在相似度显著低于均值的地方判定为「话题边界」，从边界处断开——
 * 切出来的每一片内部主题一致，检索时整片与 query 的相关度更集中。
 *
 * <p>断点判定采用经典深度分位法简化版：sim(i) = cosine(vec_i, vec_i+1)，
 * 当 sim(i) < mean - std 时在句 i 之后断开（约 84 分位以下视为异常低）。
 *
 * <p>工程约束：
 * <ul>
 *     <li>句子数不足（结构意义不大）或 Embedding 失败时，降级为 {@link RecursiveSliceStrategy}，
 *         切片管道不因模型故障中断；</li>
 *     <li>单个句子超过目标长度时，对该句内部用递归策略二次切分；</li>
 *     <li>语义片段自带完整语义，不做跨边界 overlap；overlap 参数仅作用于超长句的硬切兜底，
 *         与递归策略的语义略有差异，属预期行为。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SemanticSliceStrategy implements SliceStrategy {

    /** 少于该句子数时向量断点无统计意义，直接走递归策略 */
    private static final int MIN_SENTENCES = 4;

    /**
     * 句子数上限（KB-02）：语义切片要对全文逐句 Embedding，超大规模文档（几千句）
     * 会造成一次几十倍于常规切片的模型调用，且结果还会被单文档 2000 片上限截断，
     * 成本与收益不成比例——超限直接降级递归切片。
     */
    private static final int MAX_SENTENCES = 500;

    /** 字符数上限：与句子数双保险，防御无标点长文本被切成海量碎片句 */
    private static final int MAX_CHARS = 300_000;

    private final EmbeddingService embeddingService;
    private final EmbeddingCacheService embeddingCacheService;
    private final RecursiveSliceStrategy fallback;

    @Override
    public SliceStrategyType type() {
        return SliceStrategyType.SEMANTIC;
    }

    @Override
    public List<TextChunk> slice(String text, int size, int overlap) {
        if (text == null || text.isBlank()) {
            return Collections.emptyList();
        }
        int safeSize = Math.max(size, 100);
        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");

        List<String> sentences = splitSentences(normalized);
        if (sentences.size() < MIN_SENTENCES) {
            return fallback.slice(text, size, overlap);
        }
        // KB-02：规模超限降级——避免对超大文档逐句 Embedding（成本失控且结果注定被截断）
        if (sentences.size() > MAX_SENTENCES || normalized.length() > MAX_CHARS) {
            log.info("[语义切片] 规模超限（{} 句 / {} 字符，上限 {}/{}），降级递归切片",
                    sentences.size(), normalized.length(), MAX_SENTENCES, MAX_CHARS);
            return fallback.slice(text, size, overlap);
        }

        List<String> semanticGroups;
        try {
            semanticGroups = groupBySemanticBoundary(sentences, safeSize);
        } catch (Exception e) {
            log.warn("[语义切片] Embedding 失败，降级递归切片：{}", e.getMessage());
            return fallback.slice(text, size, overlap);
        }
        return toTextChunks(semanticGroups);
    }

    /** 按句切分（保留句末标点/换行），过滤空白句 */
    private List<String> splitSentences(String text) {
        List<String> sentences = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ("。！？!?；;\n".indexOf(c) >= 0) {
                if (i + 1 < text.length() && c == '\n' && text.charAt(i + 1) == '\n') {
                    i++; // 连续空行并入当前句
                }
                String sentence = text.substring(start, i + 1).strip();
                if (!sentence.isEmpty()) {
                    sentences.add(sentence);
                }
                start = i + 1;
            }
        }
        if (start < text.length()) {
            String tail = text.substring(start).strip();
            if (!tail.isEmpty()) {
                sentences.add(tail);
            }
        }
        return sentences;
    }

    /**
     * 句向量化（带缓存，KB-02）：按内容 hash 先查缓存，未命中才批量外调 Embedding 并回填。
     * 重试/同文档重切片时命中缓存零外呼。
     */
    private List<float[]> embedSentencesCached(List<String> sentences) {
        List<String> hashes = sentences.stream().map(EmbeddingCacheService::sha256Hex).toList();
        List<float[]> cached = embeddingCacheService.getCached(hashes);
        List<Integer> missIdx = new ArrayList<>();
        for (int i = 0; i < cached.size(); i++) {
            if (cached.get(i) == null) {
                missIdx.add(i);
            }
        }
        if (!missIdx.isEmpty()) {
            List<float[]> fresh = embeddingService.embedAll(missIdx.stream()
                    .map(sentences::get).toList());
            for (int j = 0; j < missIdx.size(); j++) {
                cached.set(missIdx.get(j), fresh.get(j));
            }
            embeddingCacheService.putAll(hashes, cached);
        }
        return cached;
    }

    /** 句向量断点分组：相邻句余弦相似度 < mean - std 处断开；组达到目标长度时在句边界强制断开 */
    private List<String> groupBySemanticBoundary(List<String> sentences, int size) {
        // KB-02：句向量走 Embedding 缓存（与对账补齐同一套 hash 键），
        // 重试/重切片时命中缓存零外呼，未命中才批量外调
        List<float[]> vectors = embedSentencesCached(sentences);
        if (vectors.size() != sentences.size()) {
            throw new IllegalStateException("句向量条数不匹配");
        }

        int n = sentences.size();
        double[] sim = new double[n - 1];
        for (int i = 0; i < n - 1; i++) {
            sim[i] = cosine(vectors.get(i), vectors.get(i + 1));
        }
        double mean = 0;
        for (double v : sim) {
            mean += v;
        }
        mean /= Math.max(sim.length, 1);
        double variance = 0;
        for (double v : sim) {
            variance += (v - mean) * (v - mean);
        }
        double std = Math.sqrt(variance / Math.max(sim.length, 1));
        double threshold = mean - std;

        List<String> groups = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (current.length() > 0
                    && (current.length() + sentences.get(i).length() > size
                    || (i > 0 && sim[i - 1] < threshold))) {
                groups.add(current.toString());
                current.setLength(0);
            }
            current.append(sentences.get(i));
        }
        if (!current.isEmpty()) {
            groups.add(current.toString());
        }

        // 超长组（单句超长或统计无断点）用递归策略二次切分
        List<String> result = new ArrayList<>();
        for (String group : groups) {
            if (group.length() > size) {
                result.addAll(fallback.slice(group, size, 0)
                        .stream().map(TextChunk::content).toList());
            } else {
                result.add(group);
            }
        }
        log.info("[语义切片] {} 句 → {} 组（相似度阈值 {}）", n, result.size(),
                String.format("%.4f", threshold));
        return result;
    }

    private double cosine(float[] a, float[] b) {
        double dot = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
        }
        // 向量在 EmbeddingService 已 L2 归一化，点积即余弦
        return dot;
    }

    private List<TextChunk> toTextChunks(List<String> chunks) {
        List<TextChunk> result = new ArrayList<>(chunks.size());
        int seq = 0;
        for (String content : chunks) {
            if (content.isBlank()) {
                continue;
            }
            result.add(new TextChunk(seq++, content, TokenEstimator.estimate(content)));
        }
        return result;
    }
}
