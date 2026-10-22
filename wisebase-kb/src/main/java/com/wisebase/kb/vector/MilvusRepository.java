package com.wisebase.kb.vector;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.wisebase.kb.config.EmbeddingProperties;
import com.wisebase.kb.config.MilvusProperties;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.DataType;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.AddFieldReq;
import io.milvus.v2.service.collection.request.CreateCollectionReq;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import io.milvus.v2.service.vector.request.DeleteReq;
import io.milvus.v2.service.vector.request.InsertReq;
import io.milvus.v2.service.vector.request.SearchReq;
import io.milvus.v2.service.vector.request.data.FloatVec;
import io.milvus.v2.service.vector.response.SearchResp;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Milvus 向量库访问层（原生 SDK V2 API，不用 Spring AI VectorStore 封装）。
 *
 * <p>集合 schema（与设计文档 4.2 一致）：
 * <pre>
 * vector_id  VARCHAR(64) 主键   = kb_chunk.vector_id（切片时生成的雪花 ID）
 * chunk_id   INT64             回表定位 kb_chunk.id
 * kb_id      INT64 partition_key  按知识库自动分区（检索隔离 + 分区裁剪）
 * tenant_id  INT64             租户行级过滤
 * embedding  FLOAT_VECTOR(1024) BGE-M3 稠密向量（已 L2 归一化）
 * 索引：HNSW(M=16, efConstruction=200) metric=IP（向量已归一化，IP 等价余弦）
 * </pre>
 *
 * <p>注意集合中没有 doc_id/version 字段：按文档清理走「先查 MySQL 拿 vector_id 列表再删除」，
 * 版本切换语义（防检索空窗）属第 5 周 MQ 管道范畴，W3 同步管道先清后写即可。
 */
@Slf4j
@Repository
public class MilvusRepository {

    private final MilvusClientV2 client;
    private final MilvusProperties properties;
    private final EmbeddingProperties embeddingProperties;

    /** 进程内集合就绪标记，避免每次写入都做 hasCollection RPC */
    private volatile boolean collectionReady;

    public MilvusRepository(MilvusClientV2 client, MilvusProperties properties, EmbeddingProperties embeddingProperties) {
        this.client = client;
        this.properties = properties;
        this.embeddingProperties = embeddingProperties;
    }

    /** 向量行（写入用） */
    public record VectorRow(String vectorId, Long chunkId, Long kbId, Long tenantId, float[] embedding) {
    }

    /** 向量命中（检索用）：score 为 IP 相似度，越大越相似 */
    public record VectorHit(String vectorId, Long chunkId, float score) {
    }

    /** 集合就绪检查：不存在则创建（幂等） */
    public synchronized void ensureCollection() {
        if (collectionReady) {
            return;
        }
        Boolean exists = client.hasCollection(HasCollectionReq.builder()
                .collectionName(properties.getCollection()).build());
        if (Boolean.TRUE.equals(exists)) {
            collectionReady = true;
            log.info("[WiseBase] Milvus 集合已就绪: {}", properties.getCollection());
            return;
        }

        CreateCollectionReq.CollectionSchema schema = client.createSchema();
        schema.addField(AddFieldReq.builder()
                .fieldName("vector_id").dataType(DataType.VarChar).maxLength(64).isPrimaryKey(true).build());
        schema.addField(AddFieldReq.builder()
                .fieldName("chunk_id").dataType(DataType.Int64).build());
        schema.addField(AddFieldReq.builder()
                .fieldName("kb_id").dataType(DataType.Int64).isPartitionKey(true).build());
        schema.addField(AddFieldReq.builder()
                .fieldName("tenant_id").dataType(DataType.Int64).build());
        schema.addField(AddFieldReq.builder()
                .fieldName("embedding").dataType(DataType.FloatVector)
                .dimension(embeddingProperties.getDimensions()).build());

        Map<String, Object> hnswParams = new HashMap<>();
        hnswParams.put("M", 16);
        hnswParams.put("efConstruction", 200);
        IndexParam indexParam = IndexParam.builder()
                .fieldName("embedding")
                .indexType(IndexParam.IndexType.HNSW)
                .metricType(IndexParam.MetricType.IP)
                .extraParams(hnswParams)
                .build();

        client.createCollection(CreateCollectionReq.builder()
                .collectionName(properties.getCollection())
                .collectionSchema(schema)
                .indexParams(List.of(indexParam))
                .build());
        collectionReady = true;
        log.info("[WiseBase] Milvus 集合已创建: {} (HNSW/IP, dim={})",
                properties.getCollection(), embeddingProperties.getDimensions());
    }

    /** 批量写入向量 */
    public void insert(List<VectorRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        ensureCollection();
        List<JsonObject> data = new ArrayList<>(rows.size());
        for (VectorRow row : rows) {
            JsonObject obj = new JsonObject();
            obj.addProperty("vector_id", row.vectorId());
            obj.addProperty("chunk_id", row.chunkId());
            obj.addProperty("kb_id", row.kbId());
            obj.addProperty("tenant_id", row.tenantId());
            JsonArray vec = new JsonArray(row.embedding().length);
            for (float v : row.embedding()) {
                vec.add(v);
            }
            obj.add("embedding", vec);
            data.add(obj);
        }
        client.insert(InsertReq.builder()
                .collectionName(properties.getCollection())
                .data(data)
                .build());
        log.info("[WiseBase] Milvus 写入 {} 条向量", rows.size());
    }

    /**
     * 向量检索：kb_id + tenant_id 双重过滤（partition_key 裁剪 + 行级隔离）。
     * HNSW 检索参数 ef=128，扩大候选提升召回（与设计文档一致）。
     */
    public List<VectorHit> search(Long kbId, Long tenantId, float[] queryVector, int topK) {
        Map<String, Object> searchParams = new HashMap<>();
        searchParams.put("ef", 128);
        SearchResp resp = client.search(SearchReq.builder()
                .collectionName(properties.getCollection())
                .data(List.of(new FloatVec(queryVector)))
                .topK(topK)
                .filter("kb_id == " + kbId + " and tenant_id == " + tenantId)
                .outputFields(List.of("chunk_id"))
                .searchParams(searchParams)
                .build());

        List<VectorHit> hits = new ArrayList<>();
        for (SearchResp.SearchResult r : resp.getSearchResults().get(0)) {
            Object chunkId = r.getEntity().get("chunk_id");
            hits.add(new VectorHit(
                    String.valueOf(r.getId()),
                    chunkId == null ? null : ((Number) chunkId).longValue(),
                    r.getScore()));
        }
        return hits;
    }

    /** 按向量主键批量删除（文档重跑/删除前的三端清理用） */
    public void deleteByVectorIds(List<String> vectorIds) {
        if (vectorIds == null || vectorIds.isEmpty()) {
            return;
        }
        String in = vectorIds.stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(","));
        client.delete(DeleteReq.builder()
                .collectionName(properties.getCollection())
                .filter("vector_id in [" + in + "]")
                .build());
    }
}
