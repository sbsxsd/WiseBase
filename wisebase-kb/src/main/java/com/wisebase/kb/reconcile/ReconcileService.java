package com.wisebase.kb.reconcile;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.lock.RedisLock;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.kb.embedding.EmbeddingCacheService;
import com.wisebase.kb.embedding.EmbeddingService;
import com.wisebase.kb.entity.KbChunk;
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.entity.KnowledgeBase;
import com.wisebase.kb.mapper.KbChunkMapper;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.mapper.KnowledgeBaseMapper;
import com.wisebase.kb.service.DocumentProcessService;
import com.wisebase.kb.storage.MinioStorageService;
import com.wisebase.kb.vector.EsRepository;
import com.wisebase.kb.vector.MilvusRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 三端一致性对账任务（W5 管道增强项 5，W8 落地）。
 *
 * <p>背景：删除/重跑依赖「先清索引再删切片」的顺序，任一步失败都可能留下孤儿——
 * Milvus 向量、ES 文档、MinIO 对象。本任务每日巡检 + 支持手动触发：
 * <ol>
 *   <li>Milvus：比对 kb_chunk 与集合内 vector_id，多则删（孤儿向量）、缺则补
 *       （优先走内容 hash 缓存取向量，未命中才外呼 Embedding）</li>
 *   <li>ES：比对 kb_chunk 与索引内 chunk_id（_id），多则删、缺则按 MySQL 内容补写</li>
 *   <li>MinIO：扫描 bucket 全部对象，无 kb_document 记录的派生对象（.extracted.txt）直接删除；
 *       原文孤儿仅告警不删（防误删用户文件，人工确认后处理）</li>
 * </ol>
 *
 * <p>补齐成本说明：Milvus 缺失补齐依赖 Embedding 缓存（W8 P1-10 配套），
 * 有缓存零外呼；ES 补齐纯 MySQL 数据重写，无外呼。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcileService {

    /** 定时巡检开关（手动触发不受限）；@Scheduled 无法用条件注解，方法内判断 */
    @org.springframework.beans.factory.annotation.Value("${wisebase.reconcile.enabled:true}")
    private boolean scheduledEnabled;

    /**
     * 分布式锁：定时任务与手动触发共用同一把锁，任意时刻只允许一轮对账在执行。
     * 多副本（--scale kb=2）下避免重复全量扫描与外呼 Embedding。
     */
    private static final String LOCK_KEY = "wisebase:lock:kb:reconcile";

    /** TTL 取 2 小时：全量对账含 Embedding 外呼，耗时可观；进程崩溃时锁最多驻留 2 小时 */
    private static final Duration LOCK_TTL = Duration.ofHours(2);

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final MilvusRepository milvusRepository;
    private final EsRepository esRepository;
    private final MinioStorageService storageService;
    private final EmbeddingCacheService embeddingCacheService;
    private final EmbeddingService embeddingService;
    private final RedisLock redisLock;

    /** 对账结果摘要（手动触发接口返回 / 日志输出共用） */
    public record ReconcileReport(
            int milvusDeleted, int milvusRepaired,
            int esDeleted, int esRepaired,
            int minioDerivedDeleted, int minioOriginalOrphan) {

        @Override
        public String toString() {
            return "Milvus[删" + milvusDeleted + " 补" + milvusRepaired + "] "
                    + "ES[删" + esDeleted + " 补" + esRepaired + "] "
                    + "MinIO[派生孤儿删" + minioDerivedDeleted + " 原文孤儿" + minioOriginalOrphan + "]";
        }
    }

    /** 每日巡检（凌晨 3 点，wisebase.reconcile.cron 可调，enabled 可关） */
    @Scheduled(cron = "${wisebase.reconcile.cron:0 0 3 * * ?}")
    public void scheduledReconcile() {
        if (!scheduledEnabled) {
            return;
        }
        String lockToken = redisLock.tryLock(LOCK_KEY, LOCK_TTL);
        if (lockToken == null) {
            log.info("[对账] 其他实例正在执行，本轮跳过");
            return;
        }
        try {
            ReconcileReport report = reconcileAll();
            log.info("[对账] 定时巡检完成: {}", report);
        } catch (Exception e) {
            // 定时任务异常不允许外抛（会中断调度线程的后续触发），记录后下次巡检重试
            log.error("[对账] 定时巡检失败", e);
        } finally {
            redisLock.unlock(LOCK_KEY, lockToken);
        }
    }

    /** 执行一轮全量对账（系统定时任务使用，跨租户） */
    public ReconcileReport reconcileAll() {
        List<KnowledgeBase> kbs = knowledgeBaseMapper.selectList(Wrappers.emptyWrapper());
        return reconcileKbs(kbs, null);
    }

    /**
     * 按租户对账：只处理该租户的知识库、文档与 MinIO 前缀，
     * 避免任一租户 ADMIN 通过手动接口影响其他租户的数据。
     */
    public ReconcileReport reconcileTenant(Long tenantId) {
        List<KnowledgeBase> kbs = knowledgeBaseMapper.selectList(
                Wrappers.<KnowledgeBase>lambdaQuery().eq(KnowledgeBase::getTenantId, tenantId));
        return reconcileKbs(kbs, tenantId);
    }

    /**
     * 手动触发（单租户，供 ADMIN 接口调用）：与定时任务共用同一把锁。
     * 抢不到说明已有对账在执行（可能是其他实例的定时任务），直接提示稍后再试，
     * 避免两轮对账并发写 Milvus/ES 并重复外呼 Embedding。
     */
    public ReconcileReport reconcileTenantWithLock(Long tenantId) {
        String lockToken = redisLock.tryLock(LOCK_KEY, LOCK_TTL);
        if (lockToken == null) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "对账任务正在执行中，请稍后再试");
        }
        try {
            return reconcileTenant(tenantId);
        } finally {
            redisLock.unlock(LOCK_KEY, lockToken);
        }
    }

    private ReconcileReport reconcileKbs(List<KnowledgeBase> kbs, Long tenantId) {
        int milvusDeleted = 0, milvusRepaired = 0, esDeleted = 0, esRepaired = 0;

        for (KnowledgeBase kb : kbs) {
            List<KbChunk> chunks = chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                    .eq(KbChunk::getKbId, kb.getId()));
            Map<String, KbChunk> chunkByVectorId = new LinkedHashMap<>();
            Map<Long, KbChunk> chunkById = new LinkedHashMap<>();
            for (KbChunk chunk : chunks) {
                if (chunk.getVectorId() != null) {
                    chunkByVectorId.put(chunk.getVectorId(), chunk);
                }
                chunkById.put(chunk.getId(), chunk);
            }

            int[] milvus = reconcileMilvus(kb.getId(), chunkByVectorId);
            milvusDeleted += milvus[0];
            milvusRepaired += milvus[1];

            int[] es = reconcileEs(kb.getId(), chunkById);
            esDeleted += es[0];
            esRepaired += es[1];
        }

        int[] minio = reconcileMinio(tenantId);
        ReconcileReport report = new ReconcileReport(
                milvusDeleted, milvusRepaired, esDeleted, esRepaired, minio[0], minio[1]);
        log.info("[对账] {}对账完成, 知识库数={}: {}",
                tenantId == null ? "全量" : "租户" + tenantId, kbs.size(), report);
        return report;
    }

    /**
     * Milvus 侧对账：expected = kb_chunk（MySQL 权威数据），actual = 集合内现有向量。
     *
     * @return [删除的孤儿向量数, 补齐的缺失向量数]
     */
    private int[] reconcileMilvus(Long kbId, Map<String, KbChunk> chunkByVectorId) {
        List<MilvusRepository.VectorMeta> actual = milvusRepository.listByKb(kbId);
        Set<String> actualIds = new HashSet<>();
        List<String> orphans = new ArrayList<>();
        for (MilvusRepository.VectorMeta meta : actual) {
            actualIds.add(meta.vectorId());
            if (!chunkByVectorId.containsKey(meta.vectorId())) {
                orphans.add(meta.vectorId());
            }
        }
        if (!orphans.isEmpty()) {
            milvusRepository.deleteByVectorIds(orphans);
        }

        // 缺失补齐：MySQL 有而 Milvus 无
        List<KbChunk> missing = new ArrayList<>();
        for (Map.Entry<String, KbChunk> entry : chunkByVectorId.entrySet()) {
            if (!actualIds.contains(entry.getKey())) {
                missing.add(entry.getValue());
            }
        }
        int repaired = 0;
        if (!missing.isEmpty()) {
            List<MilvusRepository.VectorRow> rows = buildVectorRows(missing);
            // upsert 而非 insert：对账快照过期或并发写入时 vector_id 已存在，
            // insert 会造成同主键多行、检索重复命中；upsert 按主键覆盖幂等
            milvusRepository.upsert(rows);
            repaired = rows.size();
        }
        if (!orphans.isEmpty() || repaired > 0) {
            log.warn("[对账] Milvus 不一致 kbId={}: 孤儿向量 {} 条已删, 缺失向量 {} 条已补",
                    kbId, orphans.size(), repaired);
        }
        return new int[]{orphans.size(), repaired};
    }

    /** 为缺失向量组行：优先内容 hash 缓存取向量，未命中的批量外呼 Embedding 后回填缓存 */
    private List<MilvusRepository.VectorRow> buildVectorRows(List<KbChunk> missing) {
        // 存量切片 hash 可能为 NULL（W8 前入库），现场补算保证缓存可用
        List<String> hashes = missing.stream()
                .map(c -> c.getContentHash() != null ? c.getContentHash()
                        : EmbeddingCacheService.sha256Hex(c.getContent()))
                .toList();
        List<float[]> cached = embeddingCacheService.getCached(hashes);
        List<Integer> missIdx = new ArrayList<>();
        for (int i = 0; i < cached.size(); i++) {
            if (cached.get(i) == null) {
                missIdx.add(i);
            }
        }
        if (!missIdx.isEmpty()) {
            List<float[]> fresh = embeddingService.embedAll(missIdx.stream()
                    .map(i -> missing.get(i).getContent()).toList());
            for (int j = 0; j < missIdx.size(); j++) {
                cached.set(missIdx.get(j), fresh.get(j));
            }
            embeddingCacheService.putAll(hashes, cached);
        }
        List<MilvusRepository.VectorRow> rows = new ArrayList<>(missing.size());
        for (int i = 0; i < missing.size(); i++) {
            KbChunk chunk = missing.get(i);
            rows.add(new MilvusRepository.VectorRow(chunk.getVectorId(), chunk.getId(),
                    chunk.getDocId(), chunk.getVersion() == null ? 1L : chunk.getVersion().longValue(),
                    chunk.getKbId(), chunk.getTenantId(), cached.get(i)));
        }
        return rows;
    }

    /**
     * ES 侧对账：expected = kb_chunk.id（_id 一一对应），actual = 索引内现有 _id。
     *
     * @return [删除的孤儿文档数, 补齐的缺失文档数]
     */
    private int[] reconcileEs(Long kbId, Map<Long, KbChunk> chunkById) {
        List<Long> actual = esRepository.listChunkIdsByKb(kbId);
        Set<Long> actualIds = new HashSet<>(actual);
        List<Long> orphans = new ArrayList<>();
        for (Long id : actual) {
            if (!chunkById.containsKey(id)) {
                orphans.add(id);
            }
        }
        if (!orphans.isEmpty()) {
            esRepository.deleteByIds(orphans);
        }

        List<KbChunk> missing = new ArrayList<>();
        for (Map.Entry<Long, KbChunk> entry : chunkById.entrySet()) {
            if (!actualIds.contains(entry.getKey())) {
                missing.add(entry.getValue());
            }
        }
        int repaired = 0;
        if (!missing.isEmpty()) {
            List<EsRepository.EsChunkDoc> docs = missing.stream()
                    .map(c -> new EsRepository.EsChunkDoc(c.getId(), c.getDocId(),
                            c.getKbId(), c.getTenantId(), c.getSeq(), c.getContent()))
                    .toList();
            esRepository.bulkIndex(docs);
            repaired = docs.size();
        }
        if (!orphans.isEmpty() || repaired > 0) {
            log.warn("[对账] ES 不一致 kbId={}: 孤儿文档 {} 条已删, 缺失文档 {} 条已补",
                    kbId, orphans.size(), repaired);
        }
        return new int[]{orphans.size(), repaired};
    }

    /**
     * MinIO 侧巡检：派生对象孤儿直接删；原文孤儿仅告警（删除原文不可逆，防误删，人工确认后处理）。
     *
     * @param tenantId 为空时扫描全桶（系统定时任务）；否则只扫描该租户对象前缀
     * @return [删除的孤儿派生对象数, 原文孤儿对象数]
     */
    private int[] reconcileMinio(Long tenantId) {
        Set<String> known = new HashSet<>();
        List<KbDocument> documents = tenantId == null
                ? documentMapper.selectList(Wrappers.emptyWrapper())
                : documentMapper.selectList(Wrappers.<KbDocument>lambdaQuery()
                        .eq(KbDocument::getTenantId, tenantId));
        for (KbDocument doc : documents) {
            known.add(doc.getObjectKey());
            known.add(DocumentProcessService.derivedKey(doc.getObjectKey()));
        }

        String prefix = tenantId == null ? "" : tenantId + "/";
        List<String> objects = storageService.listByPrefix(prefix);
        int derivedDeleted = 0, originalOrphan = 0;
        for (String key : objects) {
            if (known.contains(key)) {
                continue;
            }
            if (key.endsWith(DocumentProcessService.EXTRACTED_SUFFIX)) {
                // 派生对象可由原文重新解析生成，删除无风险
                storageService.delete(key);
                derivedDeleted++;
            } else {
                log.warn("[对账] MinIO 原文孤儿（未删除，请人工确认）: {}", key);
                originalOrphan++;
            }
        }
        return new int[]{derivedDeleted, originalOrphan};
    }
}
