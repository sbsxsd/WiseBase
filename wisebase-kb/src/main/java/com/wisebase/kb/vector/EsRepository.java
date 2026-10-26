package com.wisebase.kb.vector;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.kb.config.EsProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Elasticsearch BM25 全文检索访问层。
 *
 * <p>索引 mapping（与设计文档 4.3 一致，额外补充 doc_id 便于按文档排查/清理）：
 * chunk_id / doc_id / kb_id / tenant_id 为 keyword，content 为 text，
 * 索引分词 ik_max_word（细粒度保召回）、查询分词 ik_smart（粗粒度贴语义）。
 *
 * <p>文档 _id = chunk_id（与 kb_chunk.id 一一对应），删除按 id 精确删除。
 * W3 用 refresh=true 保证写后立即可查（开发联调友好）；W5 MQ 化后可去掉换吞吐。
 */
@Slf4j
@Repository
public class EsRepository {

    private final ElasticsearchClient client;
    private final EsProperties properties;

    public EsRepository(ElasticsearchClient client, EsProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    /** ES 切片文档（_id = chunkId），snake_case 字段与 mapping 对齐 */
    public record EsChunkDoc(
            @JsonProperty("chunk_id") Long chunkId,
            @JsonProperty("doc_id") Long docId,
            @JsonProperty("kb_id") Long kbId,
            @JsonProperty("tenant_id") Long tenantId,
            @JsonProperty("seq") Integer seq,
            @JsonProperty("content") String content) {
    }

    /** 索引就绪检查：不存在则创建（幂等） */
    public synchronized void ensureIndex() {
        String index = properties.getIndexName();
        try {
            boolean exists = client.indices().exists(e -> e.index(index)).value();
            if (exists) {
                log.info("[WiseBase] ES 索引已就绪: {}", index);
                return;
            }
            client.indices().create(c -> c.index(index).mappings(m -> m
                    .properties("chunk_id", p -> p.keyword(k -> k))
                    .properties("doc_id", p -> p.keyword(k -> k))
                    .properties("kb_id", p -> p.keyword(k -> k))
                    .properties("tenant_id", p -> p.keyword(k -> k))
                    .properties("seq", p -> p.integer(k -> k))
                    .properties("content", p -> p.text(t -> t
                            .analyzer("ik_max_word")
                            .searchAnalyzer("ik_smart")))));
            log.info("[WiseBase] ES 索引已创建: {} (ik_max_word/ik_smart)", index);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VECTOR_STORE_ERROR, "ES 索引初始化失败：" + e.getMessage());
        }
    }

    /** 批量写入切片文档 */
    public void bulkIndex(List<EsChunkDoc> docs) {
        if (docs == null || docs.isEmpty()) {
            return;
        }
        ensureIndex();
        try {
            BulkRequest.Builder builder = new BulkRequest.Builder().index(properties.getIndexName());
            for (EsChunkDoc doc : docs) {
                builder.operations(op -> op.index(idx -> idx
                        .id(String.valueOf(doc.chunkId()))
                        .document(doc)));
            }
            BulkResponse resp = client.bulk(builder.refresh(Refresh.True).build());
            if (resp.errors()) {
                String detail = resp.items().stream()
                        .filter(i -> i.error() != null)
                        .findFirst()
                        .map(i -> "id=" + i.id() + ", " + i.error().reason())
                        .orElse("unknown");
                throw new BusinessException(ErrorCode.VECTOR_STORE_ERROR, "ES 批量写入失败：" + detail);
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VECTOR_STORE_ERROR, "ES 批量写入失败：" + e.getMessage());
        }
        log.info("[WiseBase] ES 写入 {} 条切片文档", docs.size());
    }

    /** 关键词命中（检索用）：score 为 BM25 相关性，越大越相关 */
    public record EsHit(Long chunkId, float score) {
    }

    /**
     * BM25 关键词检索：match 查询走索引的 ik_smart 查询分词，
     * kb_id / tenant_id 用 term 精确过滤（keyword 字段，写入时数字已转为字符串）。
     */
    public List<EsHit> search(Long kbId, Long tenantId, String query, int topK) {
        try {
            SearchResponse<EsChunkDoc> resp = client.search(s -> s
                            .index(properties.getIndexName())
                            .size(topK)
                            .query(q -> q.bool(b -> b
                                    .must(m -> m.match(mm -> mm.field("content").query(query)))
                                    .filter(f -> f.term(t -> t.field("kb_id").value(String.valueOf(kbId))))
                                    .filter(f -> f.term(t -> t.field("tenant_id").value(String.valueOf(tenantId)))))),
                    EsChunkDoc.class);
            List<EsHit> hits = new ArrayList<>();
            for (Hit<EsChunkDoc> hit : resp.hits().hits()) {
                if (hit.source() == null) {
                    continue;
                }
                hits.add(new EsHit(hit.source().chunkId(),
                        hit.score() == null ? 0f : hit.score().floatValue()));
            }
            return hits;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.SEARCH_FAILED, "ES 检索失败：" + e.getMessage());
        }
    }

    /** 按切片 id 批量删除（文档删除/重跑前三端清理用） */
    public void deleteByIds(List<Long> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        try {
            BulkRequest.Builder builder = new BulkRequest.Builder().index(properties.getIndexName());
            for (Long id : chunkIds) {
                builder.operations(op -> op.delete(d -> d.id(String.valueOf(id))));
            }
            client.bulk(builder.refresh(Refresh.True).build());
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VECTOR_STORE_ERROR, "ES 删除失败：" + e.getMessage());
        }
    }

    /**
     * 拉取某知识库下全量切片的 _id（= chunk_id，三端对账用）。
     * size 取 index.max_result_window 默认上限 10000，演示级数据量足够。
     */
    public List<Long> listChunkIdsByKb(Long kbId) {
        try {
            SearchResponse<EsChunkDoc> resp = client.search(s -> s
                            .index(properties.getIndexName())
                            .size(10000)
                            .query(q -> q.term(t -> t.field("kb_id").value(String.valueOf(kbId)))),
                    EsChunkDoc.class);
            return resp.hits().hits().stream()
                    .map(hit -> {
                        try {
                            return Long.parseLong(hit.id());
                        } catch (NumberFormatException e) {
                            return null;
                        }
                    })
                    .filter(java.util.Objects::nonNull)
                    .toList();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VECTOR_STORE_ERROR, "ES 对账查询失败：" + e.getMessage());
        }
    }
}
