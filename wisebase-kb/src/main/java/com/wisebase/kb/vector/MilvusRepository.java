package com.wisebase.kb.vector;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.wisebase.kb.config.EmbeddingProperties;
import com.wisebase.kb.config.MilvusProperties;
import io.milvus.orm.iterator.QueryIterator;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.DataType;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.AddFieldReq;
import io.milvus.v2.service.collection.request.CreateCollectionReq;
import io.milvus.v2.service.collection.request.DescribeCollectionReq;
import io.milvus.v2.service.collection.request.DropCollectionReq;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import io.milvus.v2.service.vector.request.DeleteReq;
import io.milvus.v2.service.vector.request.InsertReq;
import io.milvus.v2.service.vector.request.QueryIteratorReq;
import io.milvus.v2.service.vector.request.QueryReq;
import io.milvus.v2.service.vector.request.SearchReq;
import io.milvus.v2.service.vector.request.UpsertReq;
import io.milvus.v2.service.vector.request.data.FloatVec;
import io.milvus.v2.service.vector.response.QueryResp;
import io.milvus.v2.service.vector.response.SearchResp;
import io.milvus.response.QueryResultsWrapper;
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
 * <p>集合 schema（与设计文档 4.2 一致，W8 增补 doc_id/version 支撑按文档清理与对账）：
 * <pre>
 * vector_id  VARCHAR(64) 主键   = kb_chunk.vector_id（切片时生成的雪花 ID）
 * chunk_id   INT64             回表定位 kb_chunk.id
 * doc_id     INT64             所属文档（按文档精确删除/对账，无需回 MySQL 反查）
 * version    INT64             索引版本（重建索引时按 version 过滤，避免检索空窗）
 * kb_id      INT64 partition_key  按知识库自动分区（检索隔离 + 分区裁剪）
 * tenant_id  INT64             租户行级过滤
 * embedding  FLOAT_VECTOR(1024) BGE-M3 稠密向量（已 L2 归一化）
 * 索引：HNSW(M=16, efConstruction=200) metric=IP（向量已归一化，IP 等价余弦）
 * </pre>
 *
 * <p>schema 迁移说明：Milvus 2.4 不支持对已存在集合增删字段，检测到存量集合缺少
 * doc_id 字段时自动 drop 重建（开发环境数据可重新上传；生产环境应走离线重建流程）。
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
    public record VectorRow(String vectorId, Long chunkId, Long docId, Long version,
                            Long kbId, Long tenantId, float[] embedding) {
    }

    /** 向量命中（检索用）：score 为 IP 相似度，越大越相似 */
    public record VectorHit(String vectorId, Long chunkId, float score) {
    }

    /** 集合就绪检查：不存在则创建（幂等）；存在但缺 doc_id 字段（W8 前的旧 schema）则 drop 重建 */
    public synchronized void ensureCollection() {
        if (collectionReady) {
            return;
        }
        Boolean exists = client.hasCollection(HasCollectionReq.builder()
                .collectionName(properties.getCollection()).build());
        if (Boolean.TRUE.equals(exists)) {
            if (!schemaUpToDate()) {
                log.warn("[WiseBase] Milvus 集合 {} 为旧 schema（缺 doc_id 字段），自动 drop 重建，"
                        + "存量向量将丢失，请重新上传文档或等待对账任务按缓存补齐", properties.getCollection());
                client.dropCollection(DropCollectionReq.builder()
                        .collectionName(properties.getCollection()).build());
            } else {
                collectionReady = true;
                log.info("[WiseBase] Milvus 集合已就绪: {}", properties.getCollection());
                return;
            }
        }
        createCollection();
    }

    /** 存量集合 schema 是否已含 doc_id 字段（W8 增补） */
    private boolean schemaUpToDate() {
        try {
            CreateCollectionReq.CollectionSchema schema = client.describeCollection(DescribeCollectionReq.builder()
                    .collectionName(properties.getCollection()).build()).getCollectionSchema();
            return schema.getFieldSchemaList().stream()
                    .anyMatch(f -> "doc_id".equals(f.getName()));
        } catch (Exception e) {
            // describe 失败按旧 schema 处理会误删集合，保守起见视为已就绪并告警
            log.warn("[WiseBase] Milvus schema 检查失败，跳过重建: {}", e.getMessage());
            return true;
        }
    }

    private void createCollection() {
        CreateCollectionReq.CollectionSchema schema = client.createSchema();
        schema.addField(AddFieldReq.builder()
                .fieldName("vector_id").dataType(DataType.VarChar).maxLength(64).isPrimaryKey(true).build());
        schema.addField(AddFieldReq.builder()
                .fieldName("chunk_id").dataType(DataType.Int64).build());
        schema.addField(AddFieldReq.builder()
                .fieldName("doc_id").dataType(DataType.Int64).build());
        schema.addField(AddFieldReq.builder()
                .fieldName("version").dataType(DataType.Int64).build());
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
        client.insert(InsertReq.builder()
                .collectionName(properties.getCollection())
                .data(toMilvusRows(rows))
                .build());
        log.info("[WiseBase] Milvus 写入 {} 条向量", rows.size());
    }

    /**
     * 按主键覆盖写入（对账补齐专用）：vector_id 已存在时覆盖原行而不是追加。
     *
     * <p>Milvus 的 insert 允许主键重复，同一 vector_id 会落多行，检索时重复命中；
     * 对账窗口内若该向量已被并发写入（对账快照过期），upsert 保证幂等。
     */
    public void upsert(List<VectorRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        ensureCollection();
        client.upsert(UpsertReq.builder()
                .collectionName(properties.getCollection())
                .data(toMilvusRows(rows))
                .build());
        log.info("[WiseBase] Milvus upsert {} 条向量", rows.size());
    }

    private List<JsonObject> toMilvusRows(List<VectorRow> rows) {
        List<JsonObject> data = new ArrayList<>(rows.size());
        for (VectorRow row : rows) {
            JsonObject obj = new JsonObject();
            obj.addProperty("vector_id", row.vectorId());
            obj.addProperty("chunk_id", row.chunkId());
            obj.addProperty("doc_id", row.docId());
            obj.addProperty("version", row.version());
            obj.addProperty("kb_id", row.kbId());
            obj.addProperty("tenant_id", row.tenantId());
            JsonArray vec = new JsonArray(row.embedding().length);
            for (float v : row.embedding()) {
                vec.add(v);
            }
            obj.add("embedding", vec);
            data.add(obj);
        }
        return data;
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

    /** 按向量主键批量删除（存量兼容路径：新 schema 优先用 deleteByDocId 直删） */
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

    /**
     * 按文档删除（W8）：kb_id 命中分区 + doc_id 行级过滤，无需回 MySQL 反查 vector_id。
     * kb_id 写在 expr 里可触发 partition key 裁剪，避免全集合扫描。
     */
    public void deleteByDocId(Long kbId, Long docId) {
        client.delete(DeleteReq.builder()
                .collectionName(properties.getCollection())
                .filter("kb_id == " + kbId + " and doc_id == " + docId)
                .build());
    }

    /** 对账查询结果：vector_id + doc_id */
    public record VectorMeta(String vectorId, Long docId) {
    }

    /**
     * 拉取某知识库下全量向量的 vector_id/doc_id（三端对账用）。
     *
     * <p>QueryIterator 分批拉取（batchSize=1000），不受单次 query 16384 行上限约束——
     * 原 limit(16384) 在大知识库下会静默截断，被截掉的向量会被误判为"缺失"而重复补写。
     */
    public List<VectorMeta> listByKb(Long kbId) {
        ensureCollection();
        List<VectorMeta> metas = new ArrayList<>();
        QueryIterator iterator = client.queryIterator(QueryIteratorReq.builder()
                .collectionName(properties.getCollection())
                .expr("kb_id == " + kbId)
                .outputFields(List.of("vector_id", "doc_id"))
                .batchSize(1000L)
                .ignoreGrowing(true)
                .build());
        try {
            while (true) {
                List<QueryResultsWrapper.RowRecord> batch = iterator.next();
                if (batch == null || batch.isEmpty()) {
                    break;
                }
                for (QueryResultsWrapper.RowRecord record : batch) {
                    Object vid = record.get("vector_id");
                    Object did = record.get("doc_id");
                    if (vid != null) {
                        metas.add(new VectorMeta(String.valueOf(vid),
                                did == null ? null : ((Number) did).longValue()));
                    }
                }
            }
        } finally {
            iterator.close();
        }
        return metas;
    }
}
