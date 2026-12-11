package com.wisebase.kb.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.kb.config.RerankProperties;
import com.wisebase.kb.dto.SearchHitVO;
import com.wisebase.kb.dto.SearchRequest;
import com.wisebase.kb.embedding.EmbeddingService;
import com.wisebase.kb.entity.KbChunk;
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.mapper.KbChunkMapper;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.rerank.RerankService;
import com.wisebase.kb.vector.EsRepository;
import com.wisebase.kb.vector.MilvusRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 混合检索：向量召回（语义相关性）+ BM25 关键词召回（精确词命中），
 * 用 RRF（Reciprocal Rank Fusion）融合两路排名，再经 Rerank 精排出最终 TopK。
 *
 * <p>RRF 融合公式：score(chunk) = Σ 1/(k + rank)，k 取业界默认 60。
 * 该算法只依赖排名不依赖原始分数，天然规避「IP 相似度与 BM25 分数量纲不可比」的问题，
 * 两路命中的切片得分叠加，自然浮到结果前列。
 *
 * <p>精排（W6）：RRF 只用名次、对语义相关度不敏感，头部排序可能失真。
 * 引入 Rerank 后召回量扩大到 recall-size（默认 20），融合排序整体送
 * BGE-Reranker-v2-M3 交叉编码精排，取语义相关度最高的 topK 条。
 * relevance_score（0~1）有绝对含义，供阈值兜底判断「库里是否真的有相关内容」。
 *
 * <p>失败策略：双路召回并行执行，单路失败降级为另一路并告警（检索仍可用），
 * 两路都失败才整体失败；精排失败/超时仅降级为 RRF 顺序并告警。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HybridSearchService {

    /** RRF 常数：平滑排名差距，避免单路头部结果独大 */
    private static final double RRF_K = 60.0;

    /**
     * 双路召回共享的总预算（毫秒）：两路按同一截止时间等待，最坏耗时 = 预算而非 2×预算（KB-06）。
     * 超过视为该路失败并降级，避免下游挂起拖死检索请求。
     */
    private static final long RECALL_TIMEOUT_MS = 8000L;

    /** 召回线程命名序号（仅用于日志可读性） */
    private static final AtomicInteger RECALL_THREAD_SEQ = new AtomicInteger();

    /**
     * 双路召回并行池：召回是阻塞 IO（Embedding HTTP + Milvus gRPC + ES HTTP），
     * 用独立命名线程池而非 ForkJoinPool.commonPool，避免阻塞公共池并便于日志排查。
     */
    private static final ExecutorService RECALL_EXECUTOR = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "wb-recall-" + RECALL_THREAD_SEQ.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    private final KnowledgeBaseService knowledgeBaseService;
    private final EmbeddingService embeddingService;
    private final MilvusRepository milvusRepository;
    private final EsRepository esRepository;
    private final KbChunkMapper chunkMapper;
    private final KbDocumentMapper documentMapper;
    private final RerankService rerankService;
    private final RerankProperties rerankProperties;
    private final io.micrometer.core.instrument.MeterRegistry meterRegistry;

    public List<SearchHitVO> search(SearchRequest request) {
        Long tenantId = currentTenantId();
        // 检索属读操作：PRIVATE 库仅创建者可检索，TENANT 共享库租户内均可检索；研究库对用户侧不可见
        knowledgeBaseService.requireReadable(request.getKbId());
        return doSearch(request, tenantId);
    }

    /**
     * 内部检索：供教学服务等内部调用方使用（MQ 线程无 UserContext）。
     * 允许 RESEARCH 研究素材库；USER 库仍按 owner/TENANT 可见性校验。
     */
    public List<SearchHitVO> searchInternal(Long tenantId, Long userId, SearchRequest request) {
        if (tenantId == null || userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        knowledgeBaseService.requireReadableForUser(request.getKbId(), tenantId, userId);
        return doSearch(request, tenantId);
    }

    private List<SearchHitVO> doSearch(SearchRequest request, Long tenantId) {
        io.micrometer.core.instrument.Timer.Sample sample =
                io.micrometer.core.instrument.Timer.start(meterRegistry);
        String outcome = "success";
        try {
            return doSearchMeasured(request, tenantId);
        } catch (RuntimeException e) {
            outcome = "failure";
            throw e;
        } finally {
            sample.stop(io.micrometer.core.instrument.Timer.builder("wisebase.kb.search.duration")
                    .description("混合检索耗时（召回 + RRF + 精排）")
                    .tag("outcome", outcome)
                    .register(meterRegistry));
        }
    }

    private List<SearchHitVO> doSearchMeasured(SearchRequest request, Long tenantId) {
        Long kbId = request.getKbId();
        int topK = request.topK();
        boolean rerankOn = rerankProperties.isEnabled();
        // 精排开启时召回量扩大到 recall-size，融合后整体送排；关闭时保持原状直取 topK
        int recallSize = rerankOn ? Math.max(topK, rerankProperties.getRecallSize()) : topK;

        // 双路召回并行：向量路（查询向量化 + Milvus ANN）与关键词路（ik_smart BM25）互不依赖
        CompletableFuture<List<MilvusRepository.VectorHit>> vectorFuture = CompletableFuture.supplyAsync(() -> {
            float[] queryVector = embeddingService.embed(request.getQuery());
            return milvusRepository.search(kbId, tenantId, queryVector, recallSize);
        }, RECALL_EXECUTOR);
        CompletableFuture<List<EsRepository.EsHit>> esFuture = CompletableFuture.supplyAsync(
                () -> esRepository.search(kbId, tenantId, request.getQuery(), recallSize), RECALL_EXECUTOR);

        // KB-06：两路共享同一截止时间——原实现先后各自 await 8s，最坏 16s；
        // 现在第一路消耗的等待时间会压缩第二路的剩余预算，总耗时收敛到 RECALL_TIMEOUT_MS
        long deadline = System.currentTimeMillis() + RECALL_TIMEOUT_MS;
        Recall<List<MilvusRepository.VectorHit>> vectorRecall = await(vectorFuture, deadline);
        Recall<List<EsRepository.EsHit>> esRecall = await(esFuture, deadline);
        if (vectorRecall.hits() == null && esRecall.hits() == null) {
            log.error("[混合检索] 双路召回均失败 kbId={}, 向量路={}, 关键词路={}",
                    kbId, brief(vectorRecall.error()), brief(esRecall.error()));
            throw new BusinessException(ErrorCode.SEARCH_FAILED, "检索服务暂时不可用，请稍后重试");
        }
        // 单路失败降级为另一路：索引单点抖动不应让整个问答不可用
        String recallMode = "双路";
        if (vectorRecall.hits() == null) {
            log.warn("[混合检索] 向量路召回失败，降级为仅关键词召回 kbId={}：{}",
                    kbId, brief(vectorRecall.error()));
            recallMode = "仅关键词(降级)";
        } else if (esRecall.hits() == null) {
            log.warn("[混合检索] 关键词路召回失败，降级为仅向量召回 kbId={}：{}",
                    kbId, brief(esRecall.error()));
            recallMode = "仅向量(降级)";
        }
        List<MilvusRepository.VectorHit> vectorHits =
                vectorRecall.hits() == null ? List.of() : vectorRecall.hits();
        List<EsRepository.EsHit> esHits = esRecall.hits() == null ? List.of() : esRecall.hits();

        // RRF 融合：rank 从 1 计
        Map<Long, Double> fused = new HashMap<>();
        for (int i = 0; i < vectorHits.size(); i++) {
            Long chunkId = vectorHits.get(i).chunkId();
            if (chunkId != null) {
                fused.merge(chunkId, 1.0 / (RRF_K + i + 1), Double::sum);
            }
        }
        for (int i = 0; i < esHits.size(); i++) {
            fused.merge(esHits.get(i).chunkId(), 1.0 / (RRF_K + i + 1), Double::sum);
        }
        if (fused.isEmpty()) {
            return List.of();
        }

        List<Long> fusedChunkIds = fused.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(recallSize)
                .map(Map.Entry::getKey)
                .toList();

        // 回表补全切片内容与文档名；索引存在但库里已删的切片跳过（清理竞态兜底）。
        // S4#40：回表 SQL 二次带 tenant_id/kb_id 条件，不单纯依赖召回侧过滤——
        // 索引脏数据或跨租户写入的向量即使被召回，也不会在这里被返回。
        Map<Long, KbChunk> chunkMap = chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                        .in(KbChunk::getId, fusedChunkIds)
                        .eq(KbChunk::getKbId, kbId)
                        .eq(KbChunk::getTenantId, tenantId))
                .stream()
                .collect(Collectors.toMap(KbChunk::getId, Function.identity()));
        Set<Long> docIds = chunkMap.values().stream()
                .map(KbChunk::getDocId).collect(Collectors.toSet());
        Map<Long, KbDocument> docMap = docIds.isEmpty() ? Map.of()
                : documentMapper.selectList(Wrappers.<KbDocument>lambdaQuery()
                                .in(KbDocument::getId, docIds)
                                .eq(KbDocument::getTenantId, tenantId))
                        .stream()
                        .collect(Collectors.toMap(KbDocument::getId, Function.identity()));

        // 精排：对融合候选重排；失败降级 RRF 顺序（rerankScore 置空）
        List<Long> orderedChunkIds = fusedChunkIds;
        Map<Long, Double> rerankScores = Map.of();
        if (rerankOn && !chunkMap.isEmpty()) {
            try {
                List<String> documents = new ArrayList<>(fusedChunkIds.size());
                for (Long chunkId : fusedChunkIds) {
                    KbChunk chunk = chunkMap.get(chunkId);
                    documents.add(chunk == null ? "" : chunk.getContent());
                }
                List<RerankService.RerankHit> reranked = rerankService.rerank(request.getQuery(), documents);
                orderedChunkIds = new ArrayList<>(reranked.size());
                rerankScores = new HashMap<>(reranked.size());
                for (RerankService.RerankHit hit : reranked) {
                    orderedChunkIds.add(fusedChunkIds.get(hit.index()));
                    rerankScores.put(fusedChunkIds.get(hit.index()), hit.score());
                }
            } catch (Exception e) {
                log.warn("[Rerank] 精排失败，降级 RRF 顺序：{}", e.getMessage());
            }
        }

        List<Long> topChunkIds = orderedChunkIds.stream().limit(topK).toList();

        List<SearchHitVO> result = new ArrayList<>(topChunkIds.size());
        for (Long chunkId : topChunkIds) {
            KbChunk chunk = chunkMap.get(chunkId);
            if (chunk == null) {
                continue;
            }
            KbDocument doc = docMap.get(chunk.getDocId());
            SearchHitVO vo = SearchHitVO.from(chunk,
                    doc == null ? null : doc.getDocName(), fused.get(chunkId));
            vo.setRerankScore(rerankScores.get(chunkId));
            result.add(vo);
        }
        log.info("[混合检索] kbId={}, query={}, 召回={}, 向量路 {} 条 / 关键词路 {} 条 → 融合 {} 条 → {} 返回 {} 条",
                kbId, request.getQuery(), recallMode, vectorHits.size(), esHits.size(), fusedChunkIds.size(),
                rerankScores.isEmpty() ? "RRF(降级)" : "精排", result.size());
        return result;
    }

    /** 单路召回结果：hits 为 null 表示该路失败（异常或超时，原因见 error） */
    private record Recall<T>(T hits, Throwable error) {
    }

    /** 等待单路召回到统一截止时间，失败或超时都不抛出，交由调用方决定降级策略 */
    private <T> Recall<T> await(CompletableFuture<T> future, long deadline) {
        long remaining = Math.max(1, deadline - System.currentTimeMillis());
        try {
            return new Recall<>(future.get(remaining, TimeUnit.MILLISECONDS), null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return new Recall<>(null, e);
        } catch (ExecutionException e) {
            return new Recall<>(null, e.getCause() == null ? e : e.getCause());
        } catch (TimeoutException e) {
            // #28 超时后必须 cancel，否则底层任务继续占用召回线程，
            // 下游持续慢时任务堆积会占满线程池、级联阻塞后续所有检索请求
            future.cancel(true);
            return new Recall<>(null, new TimeoutException("召回超时（总预算 " + RECALL_TIMEOUT_MS + "ms）"));
        }
    }

    /** 异常简述（日志用） */
    private String brief(Throwable e) {
        if (e == null) {
            return "未知";
        }
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private Long currentTenantId() {
        Long tenantId = UserContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return tenantId;
    }
}
