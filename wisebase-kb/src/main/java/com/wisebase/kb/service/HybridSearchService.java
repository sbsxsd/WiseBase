package com.wisebase.kb.service;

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
 * <p>失败策略：任一路召回失败则整体失败（检索语义要求两路一致可用）；
 * 精排失败/超时仅降级为 RRF 顺序并告警，不影响检索可用性。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HybridSearchService {

    /** RRF 常数：平滑排名差距，避免单路头部结果独大 */
    private static final double RRF_K = 60.0;

    private final KnowledgeBaseService knowledgeBaseService;
    private final EmbeddingService embeddingService;
    private final MilvusRepository milvusRepository;
    private final EsRepository esRepository;
    private final KbChunkMapper chunkMapper;
    private final KbDocumentMapper documentMapper;
    private final RerankService rerankService;
    private final RerankProperties rerankProperties;

    public List<SearchHitVO> search(SearchRequest request) {
        Long kbId = request.getKbId();
        Long tenantId = currentTenantId();
        knowledgeBaseService.requireOwned(kbId);
        int topK = request.topK();
        boolean rerankOn = rerankProperties.isEnabled();
        // 精排开启时召回量扩大到 recall-size，融合后整体送排；关闭时保持原状直取 topK
        int recallSize = rerankOn ? Math.max(topK, rerankProperties.getRecallSize()) : topK;

        // 双路召回：查询文本向量化 + Milvus ANN；BM25 走 ik_smart 查询分词
        float[] queryVector = embeddingService.embed(request.getQuery());
        List<MilvusRepository.VectorHit> vectorHits =
                milvusRepository.search(kbId, tenantId, queryVector, recallSize);
        List<EsRepository.EsHit> esHits =
                esRepository.search(kbId, tenantId, request.getQuery(), recallSize);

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

        // 回表补全切片内容与文档名；索引存在但库里已删的切片跳过（清理竞态兜底）
        Map<Long, KbChunk> chunkMap = chunkMapper.selectBatchIds(fusedChunkIds).stream()
                .collect(Collectors.toMap(KbChunk::getId, Function.identity()));
        Set<Long> docIds = chunkMap.values().stream()
                .map(KbChunk::getDocId).collect(Collectors.toSet());
        Map<Long, KbDocument> docMap = docIds.isEmpty() ? Map.of()
                : documentMapper.selectBatchIds(docIds).stream()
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
        log.info("[混合检索] kbId={}, query={}, 向量路 {} 条 / 关键词路 {} 条 → 融合 {} 条 → {} 返回 {} 条",
                kbId, request.getQuery(), vectorHits.size(), esHits.size(), fusedChunkIds.size(),
                rerankScores.isEmpty() ? "RRF(降级)" : "精排", result.size());
        return result;
    }

    private Long currentTenantId() {
        Long tenantId = UserContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return tenantId;
    }
}
