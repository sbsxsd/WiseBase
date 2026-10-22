package com.wisebase.kb.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.toolkit.Db;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.util.IdGenerator;
import com.wisebase.kb.embedding.EmbeddingService;
import com.wisebase.kb.entity.KbChunk;
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.entity.KnowledgeBase;
import com.wisebase.kb.enums.DocStatus;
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

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 文档处理流水线：下载 → 解析 → 切片 → 落库。
 *
 * <p>第 2 周为同步执行（Controller 上传后直接调用）。
 * 第 5 周会替换为 RabbitMQ 异步三段式管道（parse / slice / embed 队列），
 * 届时本类的三个阶段方法将被消息消费者调用，业务逻辑本身不变 —— 这是刻意留出的接缝。
 *
 * <p>本方法不抛异常：失败信息落库为 FAILED 状态 + fail_reason，由前端展示、用户手动重试。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentProcessService {

    /** 批量插入切片的分批大小 */
    private static final int BATCH_SIZE = 500;

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final MinioStorageService storageService;
    private final DocumentParser documentParser;
    private final SliceStrategyFactory sliceStrategyFactory;
    private final VectorCleaner vectorCleaner;
    private final EmbeddingService embeddingService;
    private final MilvusRepository milvusRepository;
    private final EsRepository esRepository;

    /**
     * 处理单个文档，全程更新状态机，异常统一转为 FAILED
     */
    public void process(Long docId) {
        long start = System.currentTimeMillis();
        KbDocument document = documentMapper.selectById(docId);
        if (document == null) {
            log.warn("[文档处理] 文档不存在，跳过 docId={}", docId);
            return;
        }
        try {
            // 重跑场景：先清旧的三端索引数据（Milvus/ES），避免新旧切片并存导致检索重复命中
            vectorCleaner.cleanByDoc(docId);
            String text = parse(document);
            sliceAndSave(document, text);
            int chunkCount = embedAndIndex(document);
            documentMapper.markCompleted(docId, chunkCount);
            log.info("[文档处理] 完成 docId={}, 切片数={}, 耗时={}ms",
                    docId, chunkCount, System.currentTimeMillis() - start);
        } catch (Exception e) {
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            documentMapper.markFailed(docId, truncate(reason));
            log.error("[文档处理] 失败 docId={}, 原因={}", docId, reason, e);
        }
    }

    /** 阶段一：从对象存储取回原文并抽取纯文本 */
    private String parse(KbDocument document) {
        documentMapper.updateStatus(document.getId(), DocStatus.PARSING.getValue());
        String text;
        try (InputStream in = storageService.download(document.getObjectKey())) {
            text = documentParser.parse(in);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "读取文档失败：" + e.getMessage());
        }
        if (text == null || text.isBlank()) {
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "未从文档中解析出任何文本内容");
        }
        return text;
    }

    /** 阶段二：按知识库配置切片并批量落库，返回切片数量 */
    private int sliceAndSave(KbDocument document, String text) {
        documentMapper.updateStatus(document.getId(), DocStatus.SLICING.getValue());

        KnowledgeBase kb = knowledgeBaseMapper.selectById(document.getKbId());
        if (kb == null) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }

        List<TextChunk> chunks = sliceStrategyFactory.get(kb.getSliceStrategy())
                .slice(text, kb.getSliceSize(), kb.getSliceOverlap());
        if (chunks.isEmpty()) {
            throw new BusinessException(ErrorCode.DOC_SLICE_FAILED, "切片结果为空");
        }

        // 重试场景：先物理清掉该文档的旧切片，保证不产生重复数据
        chunkMapper.delete(Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getDocId, document.getId()));

        List<KbChunk> entities = new ArrayList<>(chunks.size());
        for (TextChunk chunk : chunks) {
            KbChunk entity = new KbChunk();
            entity.setDocId(document.getId());
            entity.setKbId(document.getKbId());
            entity.setTenantId(document.getTenantId());
            entity.setSeq(chunk.seq());
            entity.setContent(chunk.content());
            entity.setTokenCount(chunk.tokenCount());
            // 向量主键在切片时即确定，第 3 周写 Milvus 时直接复用，避免回表更新
            entity.setVectorId(IdGenerator.nextIdStr());
            entity.setVersion(document.getVersion());
            entities.add(entity);
        }
        Db.saveBatch(entities, BATCH_SIZE);
        return entities.size();
    }

    /** 阶段三：批量向量化 → 双写 Milvus 与 ES，返回切片数量 */
    private int embedAndIndex(KbDocument document) {
        documentMapper.updateStatus(document.getId(), DocStatus.EMBEDDING.getValue());
        List<KbChunk> chunks = chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, document.getId()).orderByAsc(KbChunk::getSeq));
        if (chunks.isEmpty()) {
            throw new BusinessException(ErrorCode.DOC_SLICE_FAILED, "切片数据缺失，无法向量化");
        }

        List<float[]> vectors = embeddingService.embedAll(
                chunks.stream().map(KbChunk::getContent).toList());

        documentMapper.updateStatus(document.getId(), DocStatus.INDEXING.getValue());
        List<MilvusRepository.VectorRow> rows = new ArrayList<>(chunks.size());
        List<EsRepository.EsChunkDoc> esDocs = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            KbChunk chunk = chunks.get(i);
            rows.add(new MilvusRepository.VectorRow(chunk.getVectorId(), chunk.getId(),
                    chunk.getKbId(), chunk.getTenantId(), vectors.get(i)));
            esDocs.add(new EsRepository.EsChunkDoc(chunk.getId(), chunk.getDocId(),
                    chunk.getKbId(), chunk.getTenantId(), chunk.getSeq(), chunk.getContent()));
        }
        milvusRepository.insert(rows);
        esRepository.bulkIndex(esDocs);
        return chunks.size();
    }

    /** fail_reason 字段长度 512 */
    private String truncate(String reason) {
        return reason.length() <= 500 ? reason : reason.substring(0, 500);
    }
}
