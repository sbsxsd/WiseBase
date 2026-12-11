package com.wisebase.kb.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.toolkit.Db;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.util.IdGenerator;
import com.wisebase.kb.embedding.EmbeddingCacheService;
import com.wisebase.kb.embedding.EmbeddingService;
import com.wisebase.kb.entity.KbChunk;
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.entity.KnowledgeBase;
import com.wisebase.kb.enums.DocStatus;
import com.wisebase.kb.exception.NonRetryableException;
import com.wisebase.kb.mapper.KbChunkMapper;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.mapper.KnowledgeBaseMapper;
import com.wisebase.kb.parser.DocumentParser;
import com.wisebase.kb.slice.SliceStrategyFactory;
import com.wisebase.kb.slice.TextChunk;
import com.wisebase.kb.storage.MinioStorageService;
import com.wisebase.kb.vector.EsRepository;
import com.wisebase.kb.vector.MilvusRepository;
import com.wisebase.kb.vector.VectorCleaner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 文档处理流水线（W5 三段式）：下载解析 → 切片落库 → 向量化+索引。
 *
 * <p>三个 stage 方法由 MQ 消费者按序调用，段间通过消息衔接：
 * <pre>
 * parseStage  : CAS(UPLOADED|PARSING → PARSING)     下载原文 + Tika 抽取 + 纯文本存 MinIO 派生对象
 * sliceStage  : CAS(PARSING|SLICING → SLICING)      取纯文本 + 切片 + 清旧向量/旧切片 + 批量落库
 * indexStage  : CAS(SLICING|EMBEDDING|INDEXING → EMBEDDING)  向量化 + 双写 Milvus/ES + COMPLETED
 * </pre>
 *
 * <p>幂等说明：CAS 返回 0 行表示状态不符（重复投递/已推进/文档已删），stage 返回 false，
 * 消费者直接 ACK 丢弃——「运行态也在 CAS 白名单里」是重试场景的关键：
 * 失败后文档停留在本阶段状态，指数退避重试消息回来必须能再次进入。
 *
 * <p>stage 方法抛出的异常由消费者统一处理（确定性失败跳过重试，其余自动重试 → 死信落 FAILED），
 * 方法内部只负责推进状态机与业务数据。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentProcessService {

    /** 批量插入切片的分批大小 */
    private static final int BATCH_SIZE = 500;

    /**
     * 单文档切片数量上限护栏：解析结果上限 500 万字符，极端情况下可产出数万切片，
     * 会让 Embedding 外呼、Milvus/ES 写入量失控（打爆下游与 API 配额），故截断并告警。
     */
    private static final int MAX_CHUNKS_PER_DOC = 2000;

    /** 解析出的纯文本派生对象后缀（与原始文档对象同目录，删除文档时一并清理） */
    public static final String EXTRACTED_SUFFIX = ".extracted.txt";

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final MinioStorageService storageService;
    private final DocumentParser documentParser;
    private final SliceStrategyFactory sliceStrategyFactory;
    private final VectorCleaner vectorCleaner;
    private final EmbeddingService embeddingService;
    private final EmbeddingCacheService embeddingCacheService;
    private final MilvusRepository milvusRepository;
    private final EsRepository esRepository;

    /**
     * 阶段一：解析。CAS 通过后下载原文并 Tika 抽取纯文本，落 MinIO 派生对象供下一段使用。
     *
     * @return false = 幂等拒绝（文档不存在/已删除/状态不符），消费者应直接丢弃
     */
    public boolean parseStage(Long docId) {
        KbDocument document = requireDocument(docId);
        if (document == null) {
            return false;
        }
        if (documentMapper.casUpdateStatus(docId, DocStatus.PARSING.getValue(),
                List.of(DocStatus.UPLOADED.getValue(), DocStatus.PARSING.getValue())) == 0) {
            return false;
        }
        // 下载与解析分开捕获（P2）：下载失败 = MinIO 抖动等瞬态故障，交由自动重试；
        // 同一份字节流的 Tika 解析失败（损坏/加密/格式不支持）重跑必然同因，属确定性失败
        byte[] raw;
        try (InputStream in = storageService.download(document.getObjectKey())) {
            raw = in.readAllBytes();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "下载文档失败：" + e.getMessage());
        }
        String text;
        try {
            text = documentParser.parse(new ByteArrayInputStream(raw));
        } catch (NonRetryableException e) {
            throw e;
        } catch (Exception e) {
            throw new NonRetryableException("文档解析失败（可能格式不支持/文件损坏/已加密），自动重试无效："
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), e);
        }
        if (text == null || text.isBlank()) {
            // P2 确定性失败：扫描件无文字层等场景重跑必然同因失败，跳过自动重试
            throw new NonRetryableException("未从文档中解析出任何文本内容（可能是扫描件/纯图片，无文字层），自动重试无效");
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        storageService.upload(derivedKey(document.getObjectKey()),
                new ByteArrayInputStream(bytes), bytes.length, "text/plain");
        log.info("[管道] 解析完成 docId={}, 抽取 {} 字符", docId, text.length());
        return true;
    }

    /**
     * 阶段二：切片。取回纯文本，按知识库配置切片并批量落库。
     * 重跑场景先清旧的三端索引数据（Milvus/ES 依赖 chunk 映射，必须在删 chunk 之前）。
     */
    public boolean sliceStage(Long docId) {
        KbDocument document = requireDocument(docId);
        if (document == null) {
            return false;
        }
        if (documentMapper.casUpdateStatus(docId, DocStatus.SLICING.getValue(),
                List.of(DocStatus.PARSING.getValue(), DocStatus.SLICING.getValue())) == 0) {
            return false;
        }

        KnowledgeBase kb = knowledgeBaseMapper.selectById(document.getKbId());
        if (kb == null) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }

        // 重试场景：清掉上次可能残留的向量/索引与旧切片，保证不产生重复数据
        vectorCleaner.cleanByDoc(docId);
        chunkMapper.delete(Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getDocId, docId));

        String text = downloadExtracted(document.getObjectKey());
        List<TextChunk> chunks = sliceStrategyFactory.get(kb.getSliceStrategy())
                .slice(text, kb.getSliceSize(), kb.getSliceOverlap());
        if (chunks.isEmpty()) {
            // P2 确定性失败：同一文本切片结果恒为空，重跑无效
            throw new NonRetryableException("切片结果为空，自动重试无效");
        }
        if (chunks.size() > MAX_CHUNKS_PER_DOC) {
            log.warn("[管道] 切片数 {} 超过单文档上限 {}，已截断 docId={}（超出部分不参与向量化）",
                    chunks.size(), MAX_CHUNKS_PER_DOC, docId);
            chunks = new ArrayList<>(chunks.subList(0, MAX_CHUNKS_PER_DOC));
        }

        List<KbChunk> entities = new ArrayList<>(chunks.size());
        for (TextChunk chunk : chunks) {
            KbChunk entity = new KbChunk();
            entity.setDocId(document.getId());
            entity.setKbId(document.getKbId());
            entity.setTenantId(document.getTenantId());
            entity.setSeq(chunk.seq());
            entity.setContent(chunk.content());
            entity.setTokenCount(chunk.tokenCount());
            // 向量主键在切片时即确定，索引阶段写 Milvus 时直接复用，避免回表更新
            entity.setVectorId(IdGenerator.nextIdStr());
            entity.setVersion(document.getVersion());
            // 内容 hash（W8 Embedding 缓存键）：切片时算好落库，索引阶段与对账补齐共用
            entity.setContentHash(EmbeddingCacheService.sha256Hex(chunk.content()));
            entities.add(entity);
        }
        Db.saveBatch(entities, BATCH_SIZE);
        log.info("[管道] 切片完成 docId={}, 切片数={}", docId, entities.size());
        return true;
    }

    /**
     * 阶段三：索引。批量向量化 → 双写 Milvus 与 ES → COMPLETED。
     */
    public boolean indexStage(Long docId) {
        KbDocument document = requireDocument(docId);
        if (document == null) {
            return false;
        }
        // 索引阶段入口态：首次进入(SLICING)、向量化失败停留(EMBEDDING)、
        // 双写失败停留(INDEXING，见下方 updateStatus)——三者都必须在白名单内，
        // 否则索引阶段失败后重试消息会被当成重复投递丢弃，文档永久卡在 INDEXING。
        if (documentMapper.casUpdateStatus(docId, DocStatus.EMBEDDING.getValue(),
                List.of(DocStatus.SLICING.getValue(), DocStatus.EMBEDDING.getValue(),
                        DocStatus.INDEXING.getValue())) == 0) {
            return false;
        }

        List<KbChunk> chunks = chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, docId).orderByAsc(KbChunk::getSeq));
        if (chunks.isEmpty()) {
            throw new BusinessException(ErrorCode.DOC_SLICE_FAILED, "切片数据缺失，无法向量化");
        }

        List<String> hashes = chunks.stream().map(KbChunk::getContentHash).toList();
        // W8 Embedding 缓存：命中直接复用，仅对未命中的切片外呼（重跑/重试场景显著降本）
        List<float[]> cached = embeddingCacheService.getCached(hashes);
        List<Integer> missIdx = new ArrayList<>();
        for (int i = 0; i < cached.size(); i++) {
            if (cached.get(i) == null) {
                missIdx.add(i);
            }
        }
        if (!missIdx.isEmpty()) {
            List<float[]> fresh = embeddingService.embedAll(missIdx.stream()
                    .map(i -> chunks.get(i).getContent()).toList());
            for (int j = 0; j < missIdx.size(); j++) {
                cached.set(missIdx.get(j), fresh.get(j));
            }
            embeddingCacheService.putAll(hashes, cached);
            log.info("[管道] 向量化完成 docId={}, 共 {} 片, 缓存命中 {} 片, 外呼 {} 片",
                    docId, chunks.size(), chunks.size() - missIdx.size(), missIdx.size());
        } else {
            log.info("[管道] 向量化完成 docId={}, 共 {} 片, 全部缓存命中（零外呼）", docId, chunks.size());
        }
        List<float[]> vectors = cached;

        // 幂等重入保护（#26）：索引阶段失败后 30s 自动重试会从 EMBEDDING/INDEXING 重入，
        // 而 Milvus 为追加写（非 upsert），若不先清理会写入重复向量（同主键多条），
        // 导致检索时同一 chunk 多次命中、污染 RRF 与精排。首次进入时无存量索引，此调用为空操作。
        vectorCleaner.cleanByDoc(docId);

        documentMapper.updateStatus(docId, DocStatus.INDEXING.getValue());
        List<MilvusRepository.VectorRow> rows = new ArrayList<>(chunks.size());
        List<EsRepository.EsChunkDoc> esDocs = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            KbChunk chunk = chunks.get(i);
            rows.add(new MilvusRepository.VectorRow(chunk.getVectorId(), chunk.getId(),
                    chunk.getDocId(), chunk.getVersion() == null ? 1L : chunk.getVersion().longValue(),
                    chunk.getKbId(), chunk.getTenantId(), vectors.get(i)));
            esDocs.add(new EsRepository.EsChunkDoc(chunk.getId(), chunk.getDocId(),
                    chunk.getKbId(), chunk.getTenantId(), chunk.getSeq(), chunk.getContent()));
        }
        milvusRepository.insert(rows);
        esRepository.bulkIndex(esDocs);
        // S3#35：切片数达到上限即说明 sliceStage 发生过截断（正常恰好等于上限的场景极罕见且提示无害），
        // 落库提示让用户可感知「文档尾部内容未参与检索」，不再静默丢弃
        String note = chunks.size() >= MAX_CHUNKS_PER_DOC
                ? "切片数达到单文档上限 " + MAX_CHUNKS_PER_DOC + "，超出上限的内容已被截断（不参与向量化与检索）"
                : null;
        documentMapper.markCompleted(docId, chunks.size(), note);
        log.info("[管道] 索引完成 docId={}, 切片数={}", docId, chunks.size());
        return true;
    }

    /** 逻辑删除过滤由 MP 全局配置自动附加：查不到即已删除/不存在 */
    private KbDocument requireDocument(Long docId) {
        KbDocument document = documentMapper.selectById(docId);
        if (document == null) {
            log.info("[管道] 文档不存在或已删除，任务丢弃 docId={}", docId);
        }
        return document;
    }

    /** 取回解析阶段的纯文本派生对象 */
    private String downloadExtracted(String objectKey) {
        try (InputStream in = storageService.download(derivedKey(objectKey))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "读取解析文本失败：" + e.getMessage());
        }
    }

    /** 纯文本派生对象 Key：与原文对象同目录同前缀 */
    public static String derivedKey(String objectKey) {
        return objectKey + EXTRACTED_SUFFIX;
    }
}
