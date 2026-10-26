package com.wisebase.kb.vector;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.kb.entity.KbChunk;
import com.wisebase.kb.mapper.KbChunkMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * 三端一致性清理：文档重跑/删除前，按存量切片清理 Milvus 与 ES 索引。
 *
 * <p>必须在删除或重写 kb_chunk 之前调用——Milvus 的 vector_id、ES 的 chunk_id
 * 都以 MySQL 切片表为唯一映射来源，切片行一旦先删，旧索引数据将成为无法定位的孤儿。
 *
 * <p>失败策略：任一端清理失败直接抛异常（索引不可用属硬故障），
 * 由调用方决定终止操作（避免新旧切片并存导致检索重复命中）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VectorCleaner {

    private final KbChunkMapper chunkMapper;
    private final MilvusRepository milvusRepository;
    private final EsRepository esRepository;

    /**
     * 清理文档在 Milvus / ES 的索引数据（MySQL 切片行由调用方自行处理）
     *
     * <p>Milvus 双路径删除：优先按 doc_id 直删（W8 新 schema，kb_id 命中分区裁剪），
     * 再按 vector_id 反查删（兜底旧 schema 存量数据），一次冗余删除无害。
     *
     * @return 清理的切片条数（无存量切片时为 0）
     */
    public int cleanByDoc(Long docId) {
        List<KbChunk> chunks = chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, docId));
        if (chunks.isEmpty()) {
            return 0;
        }
        List<String> vectorIds = chunks.stream()
                .map(KbChunk::getVectorId).filter(Objects::nonNull).toList();
        List<Long> chunkIds = chunks.stream().map(KbChunk::getId).toList();
        milvusRepository.deleteByDocId(chunks.get(0).getKbId(), docId);
        milvusRepository.deleteByVectorIds(vectorIds);
        esRepository.deleteByIds(chunkIds);
        log.info("[索引清理] docId={} 清理 Milvus {} 条 / ES {} 条", docId, vectorIds.size(), chunkIds.size());
        return chunks.size();
    }
}
