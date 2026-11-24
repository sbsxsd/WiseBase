# WiseBase — 企业级 AI 知识库智能问答平台 · 项目设计文档

> 版本：v1.0 | 日期：2026-10-14 | 作者：徐兵
> 定位：个人毕业求职项目，目标"已上线、可演示、开源、有量化数据"

---

## 1. 项目概述

### 1.1 一句话定位
企业级 RAG 知识中台 + Agent 应用底座：用户上传文档（PDF/Word/Markdown/网页），系统自动解析、切片、向量化入库，支持多租户、多知识库、混合检索、引用溯源的流式智能问答，并可通过 MCP 协议对外暴露知识库能力。

### 1.2 要解决的问题
- 个人/企业文档散落，检索靠文件名搜索，无法基于内容提问
- 通用大模型不了解私有知识，且无法溯源答案依据
- 现有开源方案（Dify 等）对多租户隔离、Token 计量、检索调优的可控性不足

### 1.3 项目目标（简历视角）
| 目标 | 衡量标准 |
|---|---|
| 已上线 | 云服务器 + 域名 + HTTPS，简历附可访问链接 |
| 有深度 | 混合检索优化有前后对比数据（如 Top5 命中率 62% → 85%） |
| 有并发故事 | JMeter 压测报告：文档入库吞吐、问答 P99 延迟 |
| 前沿性 | SpringAI + Milvus + Rerank + MCP Server + LLM 可观测性 |
| 开源 | GitHub 仓库：架构图、设计文档、README、压测报告 |

---

## 2. 技术栈清单

### 2.1 后端
| 技术 | 版本建议 | 用途 | 备注/学习成本 |
|---|---|---|---|
| JDK | 17 | 运行时 | 已掌握 |
| Spring Boot | 3.2.x | 基础框架 | 已掌握 |
| Spring Cloud / Alibaba | 2023.x / 2022.x | 微服务（M2 拆分时引入） | 已掌握 |
| Spring Cloud Gateway | 同上 | 网关：鉴权、限流、路由 | 已掌握 |
| Spring AI | 1.0.x | LLM/Embedding/Rerank 统一抽象、ChatClient 流式、Function Calling | 已有基础，补实战 |
| MyBatis-Plus | 3.5.x | 持久层 | 已掌握 |
| Milvus Java SDK / Spring AI Milvus Store | 2.4.x | 向量存储与检索 | ★新学，2~3 天 |
| Elasticsearch | 8.x | BM25 关键词召回、全文检索（ik 分词） | 已掌握 |
| Redis | 7.x | 会话缓存、限流（Lua 滑动窗口）、幂等、分布式锁 | 已掌握 |
| RabbitMQ | 3.13.x | 文档解析异步管道、死信重试 | 已掌握 |
| MySQL | 8.0 | 业务数据 | 已掌握 |
| MinIO | 最新 | 原始文档对象存储 | ★新学，半天 |
| XXL-JOB | 2.4.x | 定时简报、索引重建 | 已掌握 |
| Apache Tika | 2.9.x | PDF/Word/HTML 统一文本解析 | ★新学，1 天 |
| MCP Java SDK | 0.10.x | 知识库封装为 MCP Server | ★新学，2 天 |
| Langfuse（可选） | 自托管 | LLM 可观测：Trace/成本/召回质量 | ★新学，1 天 |
| EasyExcel | 3.x | 知识库批量导入导出 | 已掌握 |

### 2.2 AI 模型层（全部走 API，无需 GPU）
| 用途 | 推荐模型 | 获取方式 |
|---|---|---|
| Chat 主模型 | DeepSeek-V3 | SiliconFlow / 官方 API（免费额度） |
| Chat 备用模型 | GLM-4-Flash / Qwen-Plus | 智谱/阿里灵积（免费额度） |
| Embedding | BGE-M3（1024 维，支持稠密+稀疏） | SiliconFlow API |
| Rerank | BGE-Reranker-v2-M3 | SiliconFlow / 灵积 API |
| Query 改写 | GLM-4-Flash（小模型即可） | 同上 |

### 2.3 前端
| 技术 | 用途 |
|---|---|
| Vue3 组合式 API + TypeScript | 页面开发（已掌握） |
| Pinia / Vue Router | 状态与路由（已掌握） |
| Element Plus | 组件库 |
| fetch-event-source / SSE | 流式渲染对话 |
| Markdown 渲染（markdown-it + highlight.js） | 回答渲染与代码高亮 |

### 2.4 基础设施
Docker + Docker Compose（一键起 8 个中间件）、Nginx（HTTPS/静态资源）、阿里云 ECS 学生机（2C4G 起步）、JMeter（压测）、Git/GitHub。

---

## 3. 系统架构

### 3.1 架构图
```
┌─────────────────────────────────────────────────────────────────┐
│  接入层: Nginx(SSL) + Vue3 前端                                   │
└──────────────────────────────┬──────────────────────────────────┘
                               │ HTTP / SSE
┌──────────────────────────────▼──────────────────────────────────┐
│  网关层: Spring Cloud Gateway — JWT鉴权 / Token级限流 / traceId    │
└──────┬──────────────┬──────────────┬───────────────┬───────────┘
┌──────▼─────┐ ┌──────▼─────┐ ┌──────▼─────┐ ┌──────▼──────────┐
│ auth-user  │ │ kb-service │ │chat-service│ │ agent-service   │
│ 用户/租户/   │ │ 文档/切片/   │ │ 会话/RAG/   │ │ FunctionCall/    │
│ RBAC/配额   │ │ 向量化/检索   │ │ SSE/溯源    │ │ 定时简报/MCP     │
└──────┬─────┘ └──────┬─────┘ └──────┬─────┘ └──────┬──────────┘
┌──────▼──────────────▼──────────────▼───────────────▼───────────┐
│ MySQL │ Milvus │ Elasticsearch │ Redis │ RabbitMQ │ MinIO │ XXL-JOB │
└──────────────────────────────┬──────────────────────────────────┘
┌──────────────────────────────▼──────────────────────────────────┐
│ AI 模型层: DeepSeek/GLM(主备降级) + BGE-M3 + BGE-Reranker          │
│ 统一封装 ModelClient: 超时/重试/降级/成本统计                       │
└─────────────────────────────────────────────────────────────────┘
```

> **演进策略**：M1 阶段为单体（Maven 多模块分包，模块边界即未来服务边界），M2 按边界拆微服务。简历可写"单体演进至微服务"的架构决策过程。

### 3.2 核心链路一：文档处理管道（异步）
```
上传 → MinIO落盘 → 发送 doc.parse 消息
 → [消费者] Tika解析 → 状态PARSING → 发送 doc.slice
 → [消费者] 切片(策略可配) → 批量落库 kb_chunk → 发送 doc.embed
 → [消费者] Embedding批量(16条/批) → 写Milvus + 写ES → 状态COMPLETED
失败: retry_count+1 重新入队; 超3次 → 死信队列 + 状态FAILED(可手动重试)
幂等: 消息幂等键 = docId + version；实际落地为「DB 状态 CAS 流转」（返回 0 行即重复投递/非法流转，直接 ACK 丢弃），
      不额外引入 Redis 去重表，避免双写不一致（原规划的 Redis setnx 方案已废弃）
状态机: UPLOADED→PARSING→SLICING→EMBEDDING→INDEXING→COMPLETED/FAILED
```

### 3.3 核心链路二：RAG 问答
```
提问 → Query改写(结合最近3轮对话消解指代)
 → 混合召回: Milvus向量Top20 + ES BM25 Top20
 → RRF融合(score=Σ1/(60+rank)) → BGE-Rerank → Top5
 → 组装Prompt(带[1][2]引用标号) → LLM SSE流式生成
 → 流式推送Token → 结束推送引用列表
 → 异步落库消息 + Token计量(Redis计数器) + Langfuse埋点
```

### 3.4 核心链路三：模型降级
```
请求 → 主模型(DeepSeek) → 成功返回
   └→ 超时5s/限流429/连接失败 → 熔断计数(Redis) → 自动切换备用(GLM-4-Flash)
   └→ 全部失败 → 友好兜底话术 + 告警日志
```

---

## 4. 数据设计

### 4.1 MySQL（业务库，8 张核心表）

```sql
-- ============ 租户与用户 ============
CREATE TABLE tenant (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    name          VARCHAR(64)  NOT NULL COMMENT '租户名称',
    quota_storage BIGINT       NOT NULL DEFAULT 1073741824 COMMENT '存储配额(字节)',
    quota_token   BIGINT       NOT NULL DEFAULT 1000000 COMMENT '月Token配额',
    used_token    BIGINT       NOT NULL DEFAULT 0 COMMENT '本月已用Token',
    status        TINYINT      NOT NULL DEFAULT 1 COMMENT '1启用 0禁用',
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted       TINYINT      NOT NULL DEFAULT 0
) COMMENT '租户表';

CREATE TABLE `user` (
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id    BIGINT       NOT NULL,
    username     VARCHAR(32)  NOT NULL,
    password     VARCHAR(100) NOT NULL COMMENT 'BCrypt加密',
    nickname     VARCHAR(64),
    role         VARCHAR(20)  NOT NULL DEFAULT 'USER' COMMENT 'ADMIN/USER',
    create_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted      TINYINT      NOT NULL DEFAULT 0,
    UNIQUE KEY uk_tenant_username (tenant_id, username)
) COMMENT '用户表';

-- ============ 知识库与文档 ============
CREATE TABLE knowledge_base (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id       BIGINT      NOT NULL,
    name            VARCHAR(64) NOT NULL,
    description     VARCHAR(512),
    embedding_model VARCHAR(64) NOT NULL DEFAULT 'BAAI/bge-m3',
    slice_strategy  VARCHAR(20) NOT NULL DEFAULT 'RECURSIVE' COMMENT 'RECURSIVE/SEMANTIC/FIXED',
    slice_size      INT         NOT NULL DEFAULT 512,
    slice_overlap   INT         NOT NULL DEFAULT 64,
    visibility      VARCHAR(20) NOT NULL DEFAULT 'PRIVATE' COMMENT 'PRIVATE/TENANT/PUBLIC',
    doc_count       INT         NOT NULL DEFAULT 0,
    create_time     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         TINYINT     NOT NULL DEFAULT 0,
    KEY idx_tenant (tenant_id)
) COMMENT '知识库表';

CREATE TABLE kb_document (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    kb_id       BIGINT       NOT NULL,
    tenant_id   BIGINT       NOT NULL,
    doc_name    VARCHAR(255) NOT NULL,
    doc_type    VARCHAR(16)  NOT NULL COMMENT 'PDF/DOCX/MD/TXT/HTML/URL',
    object_key  VARCHAR(255) NOT NULL COMMENT 'MinIO对象key',
    file_size   BIGINT       NOT NULL,
    status      VARCHAR(20)  NOT NULL DEFAULT 'UPLOADED'
                COMMENT 'UPLOADED/PARSING/SLICING/EMBEDDING/INDEXING/COMPLETED/FAILED',
    fail_reason VARCHAR(512),
    chunk_count INT          NOT NULL DEFAULT 0,
    retry_count INT          NOT NULL DEFAULT 0,
    version     INT          NOT NULL DEFAULT 1 COMMENT '重建索引自增版本',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted     TINYINT      NOT NULL DEFAULT 0,
    KEY idx_kb (kb_id),
    KEY idx_status (status)
) COMMENT '文档表';

CREATE TABLE kb_chunk (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    doc_id      BIGINT      NOT NULL,
    kb_id       BIGINT      NOT NULL,
    tenant_id   BIGINT      NOT NULL,
    seq         INT         NOT NULL COMMENT '切片序号',
    content     TEXT        NOT NULL,
    token_count INT         NOT NULL,
    vector_id   VARCHAR(64) NOT NULL COMMENT 'Milvus主键',
    version     INT         NOT NULL DEFAULT 1,
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_doc_seq (doc_id, seq),
    KEY idx_kb_tenant (kb_id, tenant_id)
) COMMENT '切片表(命中后回表取原文)';

-- ============ 对话 ============
CREATE TABLE chat_session (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id       BIGINT       NOT NULL,
    kb_id         BIGINT       NOT NULL,
    title         VARCHAR(128) COMMENT '首条消息自动摘要',
    message_count INT          NOT NULL DEFAULT 0,
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted       TINYINT      NOT NULL DEFAULT 0,
    KEY idx_user (user_id, update_time)
) COMMENT '会话表';

CREATE TABLE chat_message (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    session_id    BIGINT      NOT NULL,
    role          VARCHAR(16) NOT NULL COMMENT 'USER/ASSISTANT/SYSTEM',
    content       MEDIUMTEXT  NOT NULL,
    refs          JSON        COMMENT '[{chunkId,docName,seq,score}]',
    model         VARCHAR(64),
    input_tokens  INT DEFAULT 0,
    output_tokens INT DEFAULT 0,
    latency_ms    INT COMMENT '总延迟ms',
    first_token_ms INT COMMENT '首Token延迟',
    feedback      TINYINT COMMENT '1赞 -1踩 NULL未评价',
    create_time   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_session (session_id, create_time)
) COMMENT '消息表';

-- ============ 模型与任务 ============
CREATE TABLE model_config (
    id         BIGINT PRIMARY KEY AUTO_INCREMENT,
    model_name VARCHAR(64)  NOT NULL,
    provider   VARCHAR(32)  NOT NULL COMMENT 'DEEPSEEK/GLM/QWEN',
    priority   INT          NOT NULL COMMENT '降级顺序,越小越优先',
    base_url   VARCHAR(255) NOT NULL,
    api_key    VARCHAR(255) NOT NULL COMMENT 'AES加密存储',
    max_tokens INT          NOT NULL DEFAULT 4096,
    status     TINYINT      NOT NULL DEFAULT 1,
    UNIQUE KEY uk_provider_priority (provider, priority)
) COMMENT '模型配置表(主备降级)';

CREATE TABLE daily_digest (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id   BIGINT      NOT NULL,
    kb_id       BIGINT      NOT NULL,
    digest_date DATE        NOT NULL,
    source_urls TEXT        COMMENT '抓取来源',
    content     MEDIUMTEXT  COMMENT 'AI生成的简报',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_kb_date (kb_id, digest_date)
) COMMENT '每日AI简报表(M3)';
```

### 4.2 Milvus Collection
```
Collection: kb_chunk_vector
  id          VARCHAR(64)  PrimaryKey        -- = kb_chunk.vector_id
  chunk_id    BIGINT                         -- 回表定位
  kb_id       BIGINT       partition_key     -- ★ 按知识库自动分区
  tenant_id   BIGINT                         -- 租户过滤(行级隔离)
  embedding   FLOAT_VECTOR(1024)             -- BGE-M3 稠密向量
索引: HNSW(M=16, efConstruction=200, metric=IP)
检索: expr="kb_id in [...] and tenant_id == X", limit=20, HNSW ef=128
```
> **待补字段（技术债 P1-12，✅ W8 已落地）**：已增补 `doc_id BIGINT`、`version INT64` 并在写入时携带，
> 「按文档精确删除」（`deleteByDocId`，kb_id 命中分区裁剪）「三端对账」（`listByKb` 全量比对）已可在向量库侧完成；
> 旧 schema 集合在服务启动时自动检测并 drop 重建，存量向量由对账任务按内容 hash 缓存补齐。

### 4.3 ES 索引
```json
{
  "kb_chunk_bm25": {
    "mappings": {
      "properties": {
        "chunk_id":  { "type": "keyword" },
        "kb_id":     { "type": "keyword" },
        "tenant_id": { "type": "keyword" },
        "seq":       { "type": "integer" },
        "content":   { "type": "text", "analyzer": "ik_max_word", "search_analyzer": "ik_smart" }
      }
    }
  }
}
```

### 4.4 Redis Key 设计
| Key | 类型 | 用途 | TTL |
|---|---|---|---|
| `idempotent:doc:{docId}:{version}` | String | 管道消息幂等 | 24h |
| `rate:token:{tenantId}` | String(Lua窗口) | Token 级限流 | 1h |
| `rate:ip:{ip}` | String(Lua窗口) | IP 限流 | 1min |
| `chat:memory:{sessionId}` | List | 最近3轮对话(短期记忆) | 2h |
| `model:breaker:{provider}` | String | 模型熔断计数 | 5min |
| `tenant:token:used:{tenantId}:{yyyyMM}` | String(INCR) | 月度Token计量 | 40d |

---

## 5. 核心模块说明

### 5.1 模块总览（Maven 多模块）
```
wisebase/
├── wisebase-gateway/          # 网关(M2引入)
├── wisebase-common/           # 公共: 统一返回体/异常/错误码/工具
├── wisebase-auth/             # 用户中心: 登录/JWT/RBAC/租户/配额
├── wisebase-kb/               # 知识库: 文档/切片/向量化/检索
│   ├── controller  kb, document, search
│   ├── service     DocumentPipelineService, SliceService,
│   │               EmbeddingService, HybridSearchService, RerankService
│   ├── mq          ParseConsumer, SliceConsumer, EmbeddingConsumer, DlxHandler
│   └── vector      MilvusRepository, EsRepository
├── wisebase-chat/             # 对话: 会话/RAG链路/SSE/溯源
├── wisebase-agent/            # Agent: FunctionCall/简报/MCP Server
└── docker/                    # docker-compose.yml + 中间件配置
```

### 5.2 公共基建（wisebase-common）
| 组件 | 说明 |
|---|---|
| `Result<T>` / `PageResult<T>` | 统一返回体 |
| `BusinessException` + `ErrorCode` 枚举 + `GlobalExceptionHandler` | 全局异常体系 |
| `traceId` MDC 过滤器 + logback pattern | 全链路日志 |
| `JwtUtil` / `UserContext`(ThreadLocal) | 登录态透传 |
| 雪花 ID 生成器 | chunk vector_id 等 |

错误码分段约定：A0xxx 通用、B1xxx 用户、C1xxx 知识库、C2xxx 检索、D1xxx 模型调用。

### 5.3 kb-service 详细职责
| 功能 | 关键实现点 |
|---|---|
| 文档上传 | 大小/类型校验 → MinIO 分片上传 → 落库 UPLOADED → 发 MQ；配额校验(租户存储余量) |
| 解析 | Tika 提取纯文本；URL 文档由 XXL-JOB 抓取后走同一管道 |
| 切片 | 策略模式：RECURSIVE(按分隔符递归)/FIXED(滑窗)/SEMANTIC(句向量相似度断句，M2实现)；overlap 可配 |
| 向量化 | 批量 16 条/次调 BGE-M3；写 Milvus + ES 双写；失败重试 |
| 混合检索 | Milvus Top20 + ES BM25 Top20 → RRF 融合 → Rerank Top5 |
| 重建索引 | 文档重新解析时 version+1，新旧向量按 version 过滤切换，避免检索空窗 |
| 回收站 | 软删除 → 定时清理时同步删除 Milvus/ES/MinIO 数据（三端一致性） |

**REST API 清单（节选）：**
```
POST   /api/kb                    创建知识库
GET    /api/kb/{id}               知识库详情
DELETE /api/kb/{id}               删除(软删)
POST   /api/kb/{id}/documents     上传文档(multipart)
GET    /api/kb/{id}/documents     文档列表(状态分页)
POST   /api/documents/{id}/retry  失败重试
DELETE /api/documents/{id}        删除文档(联动清理三端)
POST   /api/search                检索调试接口(返回召回切片+分数,用于调优)
```

### 5.4 chat-service 详细职责
| 功能 | 关键实现点 |
|---|---|
| RAG 问答 | 检索 Top5 → Prompt 模板(带引用标号+防幻觉指令) → ChatClient 流式 |
| SSE | WebFlux/SseEmitter；心跳防超时；异常中断处理 |
| 多轮记忆 | Redis 保存最近 3 轮 → Query 改写消解指代（"它是什么意思?"→补全主语） |
| 溯源 | 回答结束推送 refs JSON；前端点击引用高亮对应切片原文 |
| Token 计量 | usage 字段 → Redis INCR 月度计数 → 超配额拒绝并提示 |
| 反馈闭环 | 赞/踩落库，为后续检索调优提供 badcase 数据 |

### 5.5 agent-service 详细职责
- **Function Calling**：注册 `web_search`、`kb_search`、`date_time`、`kb_stats` 四个工具，ReAct 式编排
- **每日简报**：XXL-JOB 每日 8:00 → 抓取配置的 RSS/网页 → 切片入库指定知识库 → LLM 生成当日简报 → 存 `daily_digest`
- **MCP Server**：将 `kb_search` 能力以 MCP Tool 暴露，供 Claude/其他 Agent 客户端调用（简历加分大项）

### 5.6 前端页面清单
| 页面 | 要点 |
|---|---|
| 登录/注册 | JWT 存储、路由守卫 |
| 知识库列表/详情 | 文档上传拖拽区、解析状态轮询（状态机可视化） |
| 对话页 | SSE 流式打字机效果、Markdown 渲染、引用折叠面板、点赞点踩 |
| 检索调试页 | 输入 query 展示各阶段分数（向量分/BM25分/融合分/Rerank分）——**面试演示杀手锏** |
| 管理后台 | 租户配额、模型配置、Token 用量报表 |

### 5.7 前端实施方案（W6 前半周执行，还清 W4/W5 欠账）

**工程**：独立目录 `wisebase-web/`，Vite + Vue3 + TS + Element Plus；仅消费 auth(:8081) / kb(:8082) / chat(:8083) 的 REST/SSE 接口，Vite dev server 配代理避免本地跨域。

```
wisebase-web/src/
├── api/          # request.ts(axios 实例: baseURL/Bearer头/401拦截) + auth.ts / kb.ts / chat.ts
├── stores/       # auth.ts(token+用户信息+登录登出) / kb.ts(当前库+文档列表+轮询启停) / chat.ts(会话+消息流)
├── router/       # /login /kbs /kbs/:id /chat /debug + 全局前置守卫(无token→/login)
├── views/        # LoginView / KbListView / KbDetailView / ChatView / DebugView
└── components/   # DocUploader(拖拽) / StatusTag(状态机Tag) / RefPanel(引用溯源) / MsgBubble(打字机) / FeedbackBar
```

**关键实现点：**

1. **SSE POST 对接（核心技术点）**：问答接口是 `POST /sessions/{id}/messages` + SSE，
   浏览器原生 EventSource 只支持 GET 且不能带 Authorization 头 → 用 `@microsoft/fetch-event-source`
   （fetch 实现，支持 POST/自定义头/手动重连）。事件协议与后端一一对应：
   `start`(记 userMessageId) → `refs`(先渲染引用面板骨架) → `delta*`(追加文本+流式 markdown-it 渲染)
   → `done`(展示模型名/首token/总耗时，启用点赞点踩) → `error`(ElMessage 提示)
2. **状态轮询（W5 状态可视化）**：文档列表仅当存在非终态文档（UPLOADED/PARSING/SLICING/EMBEDDING/INDEXING）时
   每 2s 轮询一次，全部终态自动停止；状态用 Tag 颜色区分，FAILED 显示 failReason tooltip + 重试按钮
3. **引用溯源交互**：ASSISTANT 消息下方折叠面板（el-collapse）列出 refs（文档名/段号/分数/切片原文），
   回答文本中的 `[1]` 渲染为可点击标号 → 滚动定位到对应条目并高亮
4. **上传交互**：el-upload 拖拽 + 多文件；上传成功即入列表（UPLOADED），由轮询接管后续状态
5. **Markdown 安全**：markdown-it 默认转义 + highlight.js 代码高亮；流式渲染时按 done 节流重绘

**实施节奏（5 天，插在 W6 前半周）：**
| Day | 内容 | 验收 |
|---|---|---|
| 1 | 工程脚手架 + axios/token 封装 + 登录注册页 + 路由守卫 | 登录后进入知识库列表 |
| 2 | 知识库列表/详情 + 拖拽上传 + 状态轮询可视化 + 重试按钮 | 上传→状态流转→COMPLETED 全程可视化 |
| 3 | 对话页：会话列表 + SSE 打字机 + Markdown 渲染 | 流式问答可交互 |
| 4 | 引用溯源面板 + 引用标号定位 + 点赞点踩 + 指标展示 | 完整对标 W4 验收，脱离 Apipost 演示 |
| 5 | 检索调试页（对接 /api/search 分数展示）+ 整体走查打磨 | W6 后端调优时直接在此页看优化前后分数 |

---

## 6. 开发计划（12 周迭代）

### M1（第 1~4 周）：单体跑通核心 RAG 链路
| 周 | 任务清单 | 验收 |
|---|---|---|
| 1 | ① 脚手架: Maven 多模块 + common 基建(返回体/异常/错误码/日志traceId) ② docker-compose 一键起 MySQL/Redis/RabbitMQ/Milvus/ES/MinIO ③ 建表 SQL ④ 注册登录 + JWT + UserContext | 登录后可调通一个受保护的 demo 接口 |
| 2 | ① 知识库/文档 CRUD ② MinIO 上传下载封装 ③ Tika 解析 PDF/Word/MD ④ 递归切片器 + kb_chunk 批量落库 | 上传 PDF 后能看到切片明细 |
| 3 | ① SiliconFlow API 接入 BGE-M3（批量向量化）② Milvus Collection 创建 + 写入 + 检索 ③ ES ik 索引 + BM25 检索 ④ 基础向量检索接口 + 回表溯源 | /api/search 返回带分数的切片 |
| 4 | ① RAG 链路: 检索→Prompt→DeepSeek 流式 ② SSE 推送 + 前端对话页 ③ 会话/消息管理 ④ 引用溯源展示 | **⭐里程碑：上传文档→溯源问答全链路可演示** |

### M2（第 5~8 周）：异步管道 + 检索调优 + 微服务化
| 周 | 任务清单 | 验收 |
|---|---|---|
| 5 | ① MQ 三段式解析管道(削峰) ② 幂等消费 + 重试 + 死信 + 手动重试接口 ③ 文档状态机 + 前端状态可视化 | ✅ 已完成（后端全通过；状态可视化前端挪至前端节奏统一开发，见 5.7） |
| 6 | ① 语义切片策略 ② RRF 融合 + BGE-Rerank ③ Query 改写(多轮指代消解) ④ **自建 50 条评测集，出检索优化前后对比数据** ⑤ 相关性阈值兜底(融合分/Top1 低于阈值时直接回"未找到相关内容"，不调 LLM) | ✅ 已完成：评测集 50 条 4 类（精确词/语义/指代/超范围），三轮实测 MRR 语义改述 0.878→0.967、指代问题 Recall 80%→100%、阈值兜底拦截超范围问题零 LLM 消耗；报告见 `docs/eval/report-*.json`，量化结论见 README |
| 7 | ① 拆微服务 + Nacos + Gateway ② Token 级限流(Redis Lua) ③ 多模型配置 + 熔断降级 ④ IP 限流 ⑤ Publisher Confirm 发布确认 | 杀掉主模型自动切备用 |
| 8 | ① 多租户三层隔离验证(Milvus expr/ES filter/SQL 条件) ② 知识库 owner 维度 + visibility 三级语义落地 ③ RBAC + 配额(存储/Token 月度计量) ④ 越权测试 ⑤ 管道增强项收尾 ⑥ 健壮性补强 P1（切片上限/检索单路降级/Prompt 裁剪/Embedding 缓存/解析超时/并发计数，见「技术债与健壮性补强清单」） | **⭐里程碑：多租户版本，越权访问被拦截** ✅ ②③⑥ 已完成（owner 隔离 + PRIVATE/TENANT 分级贯穿 KB/文档/检索链路，PUBLIC 留待跨租户阶段；@RequireRole 接口鉴权；存储/Token 配额拦截；JWT secret 启动校验；Milvus doc_id/version + Embedding hash 缓存 + 三端对账任务），①④ 越权测试待跑 |

**W5 管道增强项（W7/W8 收尾，源于 W5 实施复盘）：**
1. **Publisher Confirm 发布确认**（✅ 已完成，M2-W6 收尾）：已开启 correlated confirm + mandatory，
   投递带 docId（消息头 + CorrelationData），Broker 未确认/消息不可路由时回调补偿把非终态文档落 FAILED；
   另补 `publisher-returns` 捕获不可路由消息
2. **确定性错误短路**（W8）：KB_NOT_FOUND、文档无文本等不可恢复错误直接进死信，不再浪费 3×30s 重试
3. **指数退避重试**（W8 可选）：固定 30s 改 30s/60s/120s（多条 TTL 队列或 delayed-message-exchange 插件）
4. **COMPLETED 文档重建索引入口**（W8）：切片参数变更后重跑存量文档，复用现有管道（重置状态 + 重投 parse 消息即可）
5. **三端一致性对账任务**（✅ 已完成，W8）：`ReconcileService` 每日凌晨 3 点巡检（`wisebase.reconcile.cron` 可调、
   `enabled` 可关）+ 手动接口 `POST /api/kb/reconcile/run`（ADMIN）：
   ① Milvus 按 kb_id 拉全量 vector_id 与 `kb_chunk` 比对，多则删、缺则补（优先内容 hash 缓存取向量，未命中才外呼）
   ② ES 按 kb_id 比对 _id，多则删、缺则按 MySQL 内容补写
   ③ MinIO 扫 bucket 全量对象，无 kb_document 记录的派生对象（.extracted.txt）直接删，原文孤儿仅告警（防误删，人工确认）

**知识库可见性缺口（W8 ②，✅ 已完成落地）：**
~~当前隔离粒度只有租户：`knowledge_base` 无 `owner_id`，`requireOwned` 仅校验 tenant_id，而所有注册用户默认进租户 1
——同租户用户互相可见、可改删他人知识库；`visibility`（PRIVATE/TENANT/PUBLIC）字段自 W1 建表起预留未生效。~~
落地情况：① `owner_id` 列已加（DDL `DEFAULT 0` = 历史数据归 ADMIN 管理）② 校验入口分级收敛为
`requireReadable`（读：PRIVATE 仅创建者，TENANT 租户内）/ `requireManageable`（写：创建者或 ADMIN），
贯穿知识库增删改查、文档上传/删除/重试/切片查看、混合检索链路 ③ 列表按「我创建的 + TENANT 共享」过滤，
越权一律按 KB_NOT_FOUND 返回（不泄露存在性）④ chat 服务跨服务检索经 kb 侧 `requireReadable` 兜底。
PUBLIC 语义留待跨租户共享阶段启用（当前单租户下与 TENANT 等价，DDL 已注释说明）。

### M3（第 9~12 周）：Agent + 上线 + 简历材料
| 周 | 任务清单 | 验收 |
|---|---|---|
| 8.5（W8 收尾，插入 M2/M3 之间） | 安全与一致性专项 S1+S2（见「专项评审补录」）：① 修 Token 计量失效(#21) ② 封注册入租户越权(#22) ③ JWT 严格模式(#23) ④ 跑越权测试(#24) ⑤ 删除链路去长事务(#25) ⑥ index 重试去重复向量(#26) ⑦ 非终态卡死看门狗(#27) ⑧ 召回超时 cancel(#28) | ✅ 已完成：越权测试 30/30 通过，补出存量库迁移脚本 `sql/02_migration_w8.sql`；**可安全演示版本冻结** |
| 9 | ① Function Calling 四工具（✅ 已完成：`date_time`/`kb_stats`/`kb_search`/`web_search` ReAct 编排——Spring AI `.tools()` + DeepSeek tool_calls 内置循环；SSE 协议新增 `tool` 轨迹事件实现 ReAct 过程可视化；kb 工具走请求线程捕获 authHeader 的每请求工具实例解决 Reactor 线程无鉴权上下文问题；web_search 接 Tavily，未配 `TAVILY_API_KEY` 时优雅降级；自测 18/18 见 `scripts/w9-agent-test.ps1`，无状态设计不落库） ② 知识库封装 MCP Server（✅ 已完成：agent 服务内嵌 `spring-ai-starter-mcp-server-webmvc` SSE 端点（`/sse` + `/mcp/message`），`McpKbTools` 暴露 `kb_list`/`kb_search` 双工具，`MethodToolCallbackProvider` 注册自动同步为 MCP tools） ③ MCP 客户端联调（✅ 已完成：MCP Inspector CLI 全链路验证 11/11 见 `scripts/w9-mcp-test.ps1`——initialize/tools/list/tools/call/非法 kbId 业务错误透传/真实检索命中；鉴权采用 agent 启动注入静态 token（`--wisebase.agent.mcp.token`），符合 MCP 生态惯例且满足用户隔离；Claude 桌面端经 mcp-remote 桥接，配置说明见 `docs/claude-mcp-setup.md`） ④ 并行推进 SSE 语义与并发正确性 S3（✅ 已完成，见「专项评审补录」#29~37） | Claude 桌面端可通过 MCP 查询知识库 |
| 10 | ① XXL-JOB 每日简报(RSS抓取→入库→LLM摘要) ② 简报订阅推送 ③ Langfuse 接入(问答 Trace/成本面板) ④ 并行推进纵深防御与生产化 S4（✅ #39~44 已完成：移除 `?token=` 回退、tenant 二次校验、prod profile、前端容错与错误码细分、用户状态与会话分页，见「专项评审补录」；#38 跨服务认证待网关化） | 每天自动生成一份行业简报 |
| 11 | ① 阿里云部署(域名/HTTPS/Nginx) ② JMeter 压测: 检索 QPS、问答并发 P99、管道吞吐 ③ 性能问题修复(慢SQL/缓存) | **压测报告产出** |
| 12 | ① GitHub 整理: README/架构图/设计文档/压测报告 ② 演示视频 ③ 简历项目描述定稿 ④ 代码 review 自查 ⑤ 交付物补齐：英文 README、OpenAPI/Apipost 导出、业务 Dockerfile 与 CI（见「技术债与健壮性补强清单」P2） | **⭐全部交付物就绪** |

> 说明：W8 收尾专项（S1/S2，第 21~28 项）为最高优先级，**先于 M3 任何新功能**——它是 M2「多租户/配额」里程碑的真实闭环；
> S3/S4（第 29~44 项）挂在 W9/W10 与新功能并行，不额外占用主线周。

### 里程碑总览
- **第 4 周末**：全链路本地可演示（最关键节点，务必达成）
- **第 8 周末**：微服务 + 多租户 + 检索优化数据
- **W8 收尾（第 9 周前）**：安全与一致性专项 S1+S2，冻结「可安全演示」版本
- **第 12 周末**：公网上线 + 开源 + 简历材料

### 技术债与健壮性补强清单（整体评审新增）

> 来源：设计文档 + 5 个后端模块 + 前端 + 部署资产的整体对照评审。每条都挂到具体周执行，
> 避免变成"没人认领的清单"。P0 四项已在 M2-W6 复盘时修复。

**P0 · 阻断级（已修复，M2-W6 复盘）**

| # | 问题 | 修复 |
|---|---|---|
| 1 | 索引阶段状态机卡死：`indexStage` 先置 INDEXING，但入口 CAS 白名单只有 {SLICING, EMBEDDING}，双写 Milvus/ES 失败后重试消息 CAS 不命中被当"重复投递"丢弃，文档永久卡 INDEXING（且 Milvus 已写、ES 缺失） | CAS 白名单参数化为状态列表，索引阶段补入 INDEXING |
| 2 | 删除知识库不清理三端：只有两句软删 SQL，其下文档的 Milvus 向量 / ES 文档 / MinIO 对象全部成为孤儿 | 级联执行「清向量索引 → 删 kb_chunk → 删原文与 `.extracted.txt` 派生对象 → 软删记录」 |
| 3 | chat 调 kb 检索无超时：kb 挂起会把 chat 的请求线程逐个拖死 | 改用 JdkClientHttpRequestFactory，连接 2s / 读取 10s（可配），超时映射为友好业务错误 |
| 4 | SSE 客户端断开漏落库：`onCompletion` 只 dispose 不落库，与注释"已生成内容照常落库"矛盾 | onCompletion 兜底落库（`streamFailed` 区分 LLM 报错，`persisted` CAS 防重复） |

**P1 · 高（W7/W8 内完成）**

| # | 问题 | 落地方式 | 验收 |
|---|---|---|---|
| 5 | 无单文档切片数量上限：解析上限 500 万字符可产出约 5 万切片 → 数千次 Embedding 外呼，打爆 Milvus/ES 与 API 配额 | 切片后按上限（建议单文档 ≤ 2000 片）截断并告警，落日志指标 | 上传超大文档不会打爆下游，告警可查 |
| 6 | 并发下 `chat_session.message_count` 丢失更新、标题竞态（读-改-写，无原子 SQL/乐观锁） | 计数改原子 `UPDATE ... SET message_count = message_count + 2`；标题改条件更新 `WHERE title IS NULL OR title = ''` | 同会话并发提问计数准确 |
| 7 | 检索双路串行且任一失败即整体失败：ES/Milvus 单点抖动导致检索整体不可用，与「Rerank 可降级」的容错策略不一致 | 两路改并行（CompletableFuture），单路成功即用、双路都失败才报错，降级打日志告警 | 停掉 ES，向量单路仍能检索出结果 |
| 8 | Tika 无解析超时/内存上限：畸形或压缩炸弹 PDF 长时间占用消费者线程（prefetch=1 会阻塞整条队列） | 设置 ParsingTimeout，失败按不可恢复错误进死信（与"确定性错误短路"配套） | 畸形文件快速失败，队列不被阻塞 |
| 9 | Prompt 无 token 预算：6 条历史 + 5 个切片无截断，问题可达 1000 字，有超模型上下文窗口风险 | `buildPrompt` 按字符/token 预算裁剪（从切片正文与历史两端截断） | 超长多轮问答不再因上下文超限失败 |
| 10 | 无 Embedding 缓存：重跑文档重复外呼、重复计费 | 按内容 hash 缓存向量（Redis/MySQL），命中直接复用 | 同文档重跑 Embedding 调用次数显著下降 |
| 11 | MQ 消费者并发=1、prefetch=1：吞吐受限，单文件慢解析阻塞整队列 | 并发数与 prefetch 改为可配，按压测结果调优 | 压测吞吐数据可复现 |
| 12 | Milvus schema 无 `doc_id`/`version`：导致「按文档精确删除」「按 version 过滤避免检索空窗」不可实现，只能回 MySQL 反查 vector_id | Collection 增 `doc_id`/`version` 字段并在写入时带上；删除/重建/对账按 doc_id 过滤（与"三端一致性对账任务"配套） | 可按文档直接清理与对账 |

> 已完成：第 7 项（检索双路并行 + 单路降级）已在 M2-W6 收尾后落地——两路走独立命名线程池并行，
> 单路失败/超时（上限 8s）降级为另一路并告警，两路都失败才整体失败。
> 已完成：第 8 项（解析超时，Tika 2.9 标准解析器不消费 ParseContext 超时，改为外层固定线程池 + 120s 有界等待）、
> 第 11 项（消费者并发数与 prefetch 可配，默认仍为 1 串行削峰）。
> 已完成：第 10 项（Embedding 内容 hash 缓存，Redis + SHA-256，key 带模型隔离 TTL 30 天，
> `kb_chunk.content_hash` 落库、索引阶段与对账补齐共用）、
> 第 12 项（Milvus schema 增 `doc_id`/`version`，写入携带；`deleteByDocId` 按分区裁剪直删；
> 旧 schema 集合启动时自动检测并 drop 重建，存量向量由对账任务按缓存补齐）。

**P2 · 中（W9~W12 或按需）**

| # | 问题 | 落地方式 |
|---|---|---|
| 13 | JWT 不可撤销 + secret 存在弱默认值（4 个服务 yml 都有 `${WISEBASE_AUTH_SECRET:wisebase-dev-...}`） | secret 强制环境变量并在启动时校验；加 `jti` + Redis 黑名单实现登出即失效 |
| 14 | 无登录失败限制/验证码；RBAC 的 role 只存不用（无 `@PreAuthorize`） | 登录失败计数（Redis）+ 锁定；role 落地为接口级鉴权 |
| 15 | 配额（存储/Token）有字段无校验；Token 为估算值且无月度聚合 | 上传校验存储余量、问答校验 Token 余量；接真实 usage + Redis 月度计量键 |
| 16 | `model_config` 表零代码引用、`api_key` 标注 AES 加密但未实现 | 模型配置由表驱动（与 W7 主备降级一体落地），api_key 加解密 |
| 17 | 无 CI/CD、业务服务无 Dockerfile、无代码质量插件 | 补各服务 Dockerfile + GitHub Actions（build/测试）；按需引入 spotless |
| 18 | 前端无 `.env`/baseURL（生产强依赖 Nginx 手写反代）、无全局错误边界、管理后台缺失 | 引入 `.env.development/.production` 与 `VITE_API_BASE_URL`；补 `app.config.errorHandler`；补管理后台（配额/模型/用量） |
| 19 | 测试极薄：全仓仅 1 个检索评测 Runner，核心逻辑无单测 | 补状态机流转、三端清理、并发计数、切片边界等单测 |
| 20 | 文档资产缺口：`README.en.md` 仍是 Gitee 空模板；README 引用的 `scripts/*.ps1` 在仓库中不存在；`docs/` 无 Apipost/OpenAPI 导出 | 二选一处理 README.en.md（补真英文版或删除并加语言切换）；补齐或删除 scripts；每服务导出 OpenAPI 存 `docs/` |

> 已完成（W8）：第 13 项前半（`wisebase.auth.strict-secret` 严格模式开关——secret 命中已知默认值清单时拒绝启动，
> 开发环境默认 false 仅告警；jti/黑名单仍待做）、
> 第 14 项后半（`@RequireRole` 注解 + AuthInterceptor 接口级鉴权，`POST /api/kb/reconcile/run` 首个应用点；
> 登录失败限制仍待做）、
> 第 15 项（kb 上传校验租户存储余量 `SUM(file_size) > quota_storage` 拒绝；chat 问答前校验 Token 余量、
> 流结束原子累加 `tenant.used_token`（阈值兜底路径不计）；Token 仍为估算值，真实 usage 接入待做）。
> 共库直查 tenant 表为过渡方案，M2 网关化后应改为 auth 服务接口。

### 专项评审补录（W8 收尾专项：安全与一致性）

> 来源：W8 完成后对 auth/chat/kb/web 四个模块的逐行对照评审。以下为既有清单（P0~P2）**未覆盖或覆盖不完整**的项，
> 已按优先级挂到具体周执行。编号续接上表（21 起），避免与 P1/P2 编号冲突。
>
> **S1 + S2（#21~28）已于 W8 收尾完成**，越权测试 30/30 通过（脚本 `testdata/w8-security-test.ps1`），
> 并补出存量库迁移脚本 `sql/02_migration_w8.sql`（owner_id / content_hash 等 W8 新增列）。

**S1 · 阻断/高（✅ 已完成，W8 收尾）**

| # | 问题 | 位置 | 落地方式 | 验收 |
|---|---|---|---|---|
| 21 | Token 计量实际失效（配额形同虚设） | `RagChatService`、`AuthInterceptor` | 同步段捕获 `tenantId` 透传至 `persistAssistant`/`accumulateTokenUsage`/`checkTokenQuota` | ✅ 计量恢复，配额真实生效 |
| 22 | 注册可凭租户名加入任意已有租户 | `AuthService.resolveTenantId` | 已存在租户名一律拒绝（新增 `TENANT_JOIN_FORBIDDEN=1014`） | ✅ 注册入他人租户被拒 |
| 23 | JWT 弱默认密钥 + strict-secret 默认 false | `WebAuthAutoConfiguration`、`AuthProperties` | 命中默认密钥时，`strict-secret=true` 或 **prod profile** 拒绝启动 | ✅ 生产默认密钥下拒绝启动 |
| 24 | 越权测试用例未跑 | 全链路 | 新增 `testdata/w8-security-test.ps1`：同租户 owner 隔离、TENANT 可读不可改删、文档/检索越权、RBAC、配额、跨租户、注册入租户 | ✅ 30/30 通过 |

**S2 · 高（✅ 已完成，W8 收尾）**

| # | 问题 | 位置 | 落地方式 | 验收 |
|---|---|---|---|---|
| 25 | 删除链路用 `@Transactional` 包跨系统 IO | `DocumentServiceImpl.delete`、`KnowledgeBaseServiceImpl.delete` | 去外层事务，改「先清外部 → `TransactionTemplate` 短事务删 DB」 | ✅ 无长事务、外部残留交对账兜底 |
| 26 | index 阶段重试不清理 Milvus → 重复向量 | `DocumentProcessService.indexStage` | 写入前 `vectorCleaner.cleanByDoc(docId)`（首次为空操作） | ✅ 重试后向量不重复 |
| 27 | 无非终态「卡死看门狗」 | 新增 `DocumentWatchdog` + Mapper 查询 | 每 5 分钟扫描 `update_time` 超阈值非终态文档，重投或落 FAILED | ✅ 卡死文档可自动收敛 |
| 28 | 检索召回超时不 cancel → 线程池可被拖垮 | `HybridSearchService.await` | 超时/中断时 `future.cancel(true)` | ✅ 慢任务不再占满线程池 |

**S3 · 中（✅ 已完成，W9 初批量修复；SSE 语义与并发正确性）**

| # | 问题 | 位置 | 落地方式 |
|---|---|---|---|
| 29 | SSE 同步段异常被吞成 HTTP 200 + error 事件，鉴权/配额错误无法触发前端跳登录 | `RagChatService.java:107-114`；前端 `chat.ts` onopen | ✅ 同步段异常上抛交全局异常处理器返回标准错误体；SSE `onopen` 检测 401 调 `gotoLogin`（从 request.ts 导出复用），catch 展示真实错误原因 |
| 30 | `full` 为 `StringBuilder`，在 Reactor 线程写、onCompletion 线程读 → 断开并发时内容错乱/越界 | `RagChatService.java:132,142,171` | ✅ 改 `StringBuffer` |
| 31 | 落库（insert + 2×update）同步跑在 Netty 事件循环线程 | `RagChatService.persistAssistant` | ✅ 新增 `persistExecutor` 有界池（2~4 线程 + CallerRunsPolicy），完成回调内落库移出 Netty 线程 |
| 32 | 流式异常路径 USER 已落库但 `message_count` 只 +2 在成功路径 → 计数漂移 | `RagChatService.java:145-153,283` | ✅ 改为逐条计数：USER 落库即 +1，ASSISTANT 落库再 +1，所有路径计数一致 |
| 33 | 阈值兜底取「RRF 第 1 名的 rerankScore」，未必是精排最高；refs 为空时反而直接调 LLM | `RagChatService.java:118` | ✅ 改用 `max(rerankScore)` 判阈；refs 为空直接走兜底话术 |
| 34 | `upload` 无事务：`insert` 与 `changeDocCount(+1)` 非原子 | `DocumentServiceImpl.upload` | ✅ 二者纳入 `TransactionTemplate` 同一短事务 |
| 35 | 切片超限（2000）静默截断，用户不可感知 | `DocumentProcessService.java:141-145,227` | ✅ `markCompleted` 增加 reason 参数，达上限时落库截断提示 |
| 36 | Embedding 缓存 key 不含模型版本/维度，同名模型换权重后返回过期向量 | `EmbeddingCacheService.java:100-102` | ✅ key 追加 `{cacheVersion}-d{dimensions}` 段，配置 `wisebase.embedding.cache-version` 升版切换键空间 |
| 37 | 死信消费者 `basicNack(requeue=true)` 无退避；死信 stage 存 routing key 可读性差 | `DeadLetterConsumer.java:37`、`DocMessageSender.java:53` | ✅ 重入队前退避 5s；stage 存业务阶段名（解析/切片/索引） |

**S4 · 中低（✅ #39~44 已完成；#38 待网关化，W10 收尾）**

| # | 问题 | 位置 | 落地方式 |
|---|---|---|---|
| 38 | 跨服务无服务间认证 + 四服务共用密钥，kb 无法区分 chat 代发起与用户直连；8082 直暴露 | `KbSearchClient.java:111-122`、各 yml | ⏳ 待做：随网关/部署阶段落地——服务身份（内网只放网关/服务网格 mTLS）；或内部接口签名 |
| 39 | `?token=` URL 传 JWT，易进日志/Referer/代理日志 | `AuthInterceptor.java:97` | ✅ 已完成：移除 `?token=` 回退，仅认 `Authorization` 头 |
| 40 | 检索回表 / 文档分页未二次校验 `tenant_id`（依赖召回侧过滤，纵深不足） | `HybridSearchService.java:147-153`、`DocumentServiceImpl.page` | ✅ 已完成：回表 SQL 带 `tenant_id + kb_id`；文档分页 SQL 带 `tenant_id` |
| 41 | 生产信息泄露：`show-details: always`、`log-impl: StdOutImpl`、debug 日志 | 各 `application.yml` | ✅ 已完成：auth/kb/chat/agent 新增 `application-prod.yml`，`show-details: never`、`NoLoggingImpl`、日志提为 INFO（启动加 `--spring.profiles.active=prod`） |
| 42 | 前端：token 存 localStorage（XSS 面）；`stores/auth.ts` `JSON.parse` 无 try-catch 可白屏；引用标号正则漏相邻 `[1][2]` 的 `[1]` | `request.ts`、`stores/auth.ts`、`utils/markdown.ts:41` | ✅ 部分完成：`JSON.parse` try-catch 容错（脏数据自动清理）、引用正则允许后跟 `[`；token localStorage 保留，HttpOnly Cookie 需后端 Cookie 鉴权 + CSRF 配套，延后到 W11 评估 |
| 43 | `KbSearchClient` 把 kb 的 401/403 误映射为 `PARAM_ERROR`；`latencyMs` 口径与注释不符 | `KbSearchClient.java:102-104`、`RagChatService` | ✅ 已完成：按 401/403/404/5xx 细分错误码；`latencyMs` 注释与实现统一为「LLM 生成段耗时，不含检索/落库」 |
| 44 | `User` 无 status 字段，`USER_DISABLED` 为死代码；会话列表无分页 | `entity/User.java`、`SessionService.list()` | ✅ 已完成：`user.status` 落库，登录与 `/me` 拒绝禁用账号；会话列表改 `PageQuery/PageResult` 分页并适配前端；存量库迁移见 `sql/03_migration_s4.sql` |

> 说明：第 21~24 项为 W8 的「真实收尾」，第 25~28 项为数据一致性硬伤，建议按 S1→S2→S3→S4 顺序推进；
> S1 完成即可支撑「可安全演示 + 面试可信」的版本冻结，S3/S4 可与 M3 主线并行。
> **S4 进展**：#39~44 已完成（后端 `mvn compile`、前端 `vue-tsc` 均通过）；#38 跨服务认证依赖网关/内网拓扑，留待 W7 网关化或 W11 部署阶段处理。

---

## 7. 部署方案

### 7.1 docker-compose 服务清单（开发/部署同一份）
| 服务 | 镜像 | 端口 |
|---|---|---|
| mysql | mysql:8.0 | 3306 |
| redis | redis:7 | 6379 |
| rabbitmq | rabbitmq:3.13-management | 5672/15672 |
| milvus(+etcd+minio依赖) | milvusdb/milvus:v2.4.x | 19530 |
| elasticsearch | elasticsearch:8.x(装ik插件) | 9200 |
| minio | minio/minio | 9000/9001 |
| xxl-job-admin | xuxueli/xxl-job-admin:2.4.x | 8080 |
| nacos(M2) | nacos/nacos-server | 8848 |
| auth/kb/chat/agent(业务服务) | 各模块自建 Dockerfile（W11 交付物） | 8081~8084 |

> 已落地：7 个中间件容器均有 healthcheck 与命名卷持久化，ES 为自建 `wisebase-es:8.13.4`（内置 ik 分词）。
> 待补：业务服务的 Dockerfile 与 compose 编排、`mem_limit` 资源限制（2C4G 学生机跑全套偏紧，见风险表）。

### 7.2 线上拓扑
```
阿里云ECS(2C4G学生机) ← 域名+HTTPS(Nginx: 443→前端静态/反代8080)
  业务服务: java -jar 各服务(Docker部署, 内存限制防止OOM)
  磁盘: 40G ESSD起步, 文档存储走MinIO
```
> 2C4G 跑全套中间件偏紧，可精简：Milvus 用 Standalone lite 模式或换 PGVector，压测前再优化。

---

## 8. 风险与应对
| 风险 | 应对 |
|---|---|
| API 免费额度用完 | SiliconFlow/灵积双通道；Embedding 结果持久化（内容 hash 缓存），重复解析不重复计费 |
| 学生机内存不足 | M1 在本地开发，M3 部署时中间件精简；压测数据可在本地 16G 机器跑完导出 |
| 进度滞后 | 优先保 M1 里程碑；语义切片/Langfuse/MCP 标记为"可选加分项"，砍掉不伤主线 |
| 检索效果不达预期 | 先做固定 50 条评测集再调优，避免"凭感觉调"；引用你的 Rerank 和 Query 改写两张牌 |
| 三端数据不一致（孤儿向量/ES 文档/MinIO 对象） | 删除与重跑严格「先清索引再删切片」；W8 加每日对账巡检；切片数量上限护栏，避免超长文档打爆下游 |
| 上线后成本失控 / 被刷 | 接真实 usage + 租户 Token 配额拦截；W7 限流（IP + Token 级）先于公网开放；Embedding 缓存降本 |
| 密钥与口令弱默认 | 生产必须用环境变量覆盖（JWT secret / DB / MinIO / API Key），W8 加启动校验；演示环境禁止对不可信人员开放注册 |
| 材料单薄、答辩被追问 | 交付物固定：架构图 + 设计文档 + 压测报告 + 英文 README + OpenAPI 导出；为检索调优、管道幂等、多租户隔离、降级各备 3 分钟讲述稿 |

---

## 9. 交付物清单（求职材料）
1. 上线链接 + 演示视频（3 分钟）
2. GitHub 仓库：代码 + README（架构图/快速开始/压测报告）+ 英文 README + 设计文档
3. 接口资产：`docs/` 下各服务 OpenAPI 3.0.3 导出（可直接导入 Apipost/Postman）
4. 工程资产：各服务 Dockerfile + compose 编排 + CI 配置（build/测试）
5. 数据集与报告：50 条评测集 + `docs/eval/report-*.json` 三轮对比 + JMeter 压测报告
6. 简历项目描述（5 行版，见设计讨论稿）+ 面试深挖问答准备（检索调优过程、管道幂等设计、多租户隔离、降级方案各准备 3 分钟讲述稿）

---

*本文档为实施蓝本，开发过程中以 M1~M3 周任务清单为主线推进，每周对照验收标准自查。*
