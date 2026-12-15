# WiseBase — 企业级 AI 知识库智能问答平台

> 基于 Spring Boot 3 + Spring AI + Milvus 的 RAG 知识中台：支持多租户、多知识库、混合检索、引用溯源的流式智能问答。

## 项目简介

上传文档（PDF/Word/Markdown/网页）→ 自动解析、切片、向量化入库 → 基于 RAG 的流式问答，答案可溯源到原始切片。
面向企业内部知识管理场景，解决「文档散落检索难、通用大模型不懂私有知识、答案无法溯源」三大问题。

## 当前进度

| 阶段 | 内容 | 状态 |
|---|---|---|
| **M1-W1** | 脚手架、公共基建、注册登录、Docker 中间件、建表 SQL | ✅ 已完成 |
| **M1-W2** | 知识库/文档 CRUD、MinIO 上传、Tika 解析、切片落库 | ✅ 已完成 |
| **M1-W3** | 向量化入库（Milvus）、BM25 索引（ES）、混合检索（RRF） | ✅ 已完成 |
| **M1-W4** | RAG 问答链路、SSE 流式、会话管理、引用溯源 | ✅ 已完成 |
| **M2-W5** | RabbitMQ 三段式异步管道、幂等消费、延迟重试、死信、手动重试 | ✅ 已完成 |
| **M2-W6** | 检索调优：50 条评测集、BGE-Rerank 精排、语义切片、Query 改写、阈值兜底 | ✅ 已完成 |
| **M2-W7** | SSE 前端可视化（Vite+Vue3+Element Plus）、文档状态轮询 | ✅ 已完成 |
| **M2-W8** | 多租户加固：owner 隔离、RBAC/配额拦截、JWT secret 启动校验、Milvus doc_id/version + Embedding hash 缓存 + 三端对账 | ✅ 已完成（越权测试待跑） |
| M3 | Function Calling、MCP Server、定时简报、上线部署、压测与容量基线 | ✅ 已完成 |

> 完整设计与迭代计划见上级目录 `WiseBase项目设计文档.md`

## 技术栈

**后端**：Spring Boot 3.4.5 / JDK 17 / MyBatis-Plus 3.5.12 / MySQL 8 / Redis 7 / RabbitMQ 3.13
**AI 层**：Spring AI 1.0.0（OpenAI 兼容协议接 SiliconFlow）/ BGE-M3（Embedding，1024 维）/ DeepSeek-V3（对话，W4 接入）
**检索**：Milvus 2.4.5（向量）/ Elasticsearch 8.13.4（BM25 全文，ik 中文分词）
**其他**：RustFS（对象存储，S3 兼容）/ XXL-JOB（定时任务）/ Docker / Nginx

## 模块结构

```
WiseBase/
├── pom.xml                     # 父 POM，统一依赖版本管理 + 编译插件配置
├── wisebase-common/            # 公共模块：统一返回体/全局异常/错误码/日志traceId/JWT/用户上下文/MP自动装配
├── wisebase-auth/              # 用户中心（:8081）：注册登录/JWT/租户/配额
├── wisebase-kb/                # 知识库服务（:8082）：文档/切片/对象存储/解析/向量化/检索
│   ├── controller/  service/  mapper/  entity/  dto/  enums/
│   ├── storage/                # MinIO 对象存储封装
│   ├── parser/                 # Tika 文档解析
│   ├── slice/                  # 切片策略（接口 + 递归/定长实现 + 工厂）
│   ├── embedding/              # BGE-M3 向量化（Spring AI，分批 + L2 归一化）
│   ├── vector/                 # MilvusRepository / EsRepository / VectorCleaner 三端清理
│   └── mq/                     # 文档管道（W5）：三段式消费者/延迟重试/死信/消息发送器
├── wisebase-chat/              # 对话服务（:8083）：会话/RAG/SSE/溯源
├── wisebase-agent/             # Agent 服务（:8084）：FunctionCall/简报/MCP
├── docker/docker-compose.yml   # 中间件一键编排
└── wisebase-auth/src/main/resources/db/migration  # Flyway 建表/迁移脚本（V1 基线 + 后续版本）
```

## 快速开始

### 1. 环境要求
- JDK 17、Maven 3.6+
- 中间件二选一：本机安装 MySQL（当前环境）/ Docker Desktop（推荐，M1 第 3 周起 Milvus 等必需）

### 2. 启动中间件

**方式 A：本机已装 MySQL + Docker 跑其余中间件（当前采用）**
本机 MySQL 8.0 已运行（端口 3306，root/123456），直接复用：
```bash
# 只需保证库存在；表结构由 wisebase-auth 启动时通过 Flyway 自动迁移
mysql -uroot -p123456 -e "CREATE DATABASE IF NOT EXISTS wisebase DEFAULT CHARACTER SET utf8mb4"
```
> `sql/01_schema.sql` 已保留为**本地全量重置脚本**（含 DROP TABLE，会清空数据），
> 不要对存量库执行；存量库首次接入 Flyway 时会自动 baseline，无需手工迁移。
> **启动顺序**：先启动 `wisebase-auth`（执行 Flyway 迁移），再启动 kb/chat/agent/teach；
> 空库环境下其他服务若先启动会因缺表而报错。
其余中间件由 Docker 提供（本机 3306 被占用，故不启动 compose 中的 mysql 服务）：
```bash
# 首次需先构建带 ik 中文分词插件的 ES 镜像（见 docker/es/Dockerfile）
docker build -t wisebase-es:8.13.4 docker/es

# 启动全部中间件
docker compose -f docker/docker-compose.yml up -d redis rabbitmq rustfs milvus-etcd milvus elasticsearch
```

**关于 ES 镜像**：官方 `elasticsearch` 镜像不含任何分词插件，ES 默认分词器对中文是逐字切分
（"混合检索" → `混/合/检/索`），BM25 召回质量极差，因此自建了 `wisebase-es:8.13.4`。
ik 插件从 INFINI Labs 国内镜像源下载（medcl 的 GitHub Release 在国内不可达），
插件描述中 `elasticsearch.version=8.13.4` 与本镜像严格匹配。

```bash
# 校验插件已装入
docker run --rm --entrypoint bin/elasticsearch-plugin wisebase-es:8.13.4 list
# 校验分词效果
curl -X POST "http://localhost:9200/_analyze" -H "Content-Type: application/json" \
  -d '{"analyzer":"ik_max_word","text":"向量库按知识库分区"}'
```

**PowerShell 用户注意**：上面 curl 是 bash 语法，在 PowerShell 中 `\` 不是续行符、且 `curl` 是 `Invoke-WebRequest` 的别名（不认 `-H`/`-d`），直接粘贴会报错。请用：
```powershell
docker run --rm --entrypoint bin/elasticsearch-plugin wisebase-es:8.13.4 list
$body = [System.Text.Encoding]::UTF8.GetBytes('{"analyzer":"ik_max_word","text":"向量库按知识库分区"}')
$resp = Invoke-WebRequest -Method Post -Uri "http://localhost:9200/_analyze" -ContentType "application/json" -Body $body -UseBasicParsing
([System.Text.Encoding]::UTF8.GetString($resp.RawContentStream.ToArray()) | ConvertFrom-Json).tokens.token -join ' / '
```
> 预期输出：`向量 / 库 / 按 / 知识库 / 知识 / 库 / 分区`
> 必须用 `RawContentStream` 手动按 UTF-8 解码——ES 响应头不带 charset，
> `Invoke-RestMethod` 会按 ISO-8859-1 解码导致中文乱码（不影响 ES 实际存储，仅显示问题）。
> 索引阶段用 `ik_max_word`（细粒度、最大化召回），查询阶段用 `ik_smart`（粗粒度、更贴近语义）。

**方式 B：全部走 Docker Compose**
```bash
# 需先停掉本机 MySQL：Stop-Service MySQL80（管理员）
docker compose -f docker/docker-compose.yml up -d
```
建表与增量迁移由 `wisebase-auth` 启动时通过 Flyway 自动执行（`db/migration`），
MySQL 容器不再挂载 `sql/` 目录，避免初始化阶段重复执行增量脚本。

#### 国内镜像加速（已配置）
Docker Hub 直连不通，已在 `C:\Users\<用户名>\.docker\daemon.json` 配置镜像源：
```json
"registry-mirrors": [
  "https://docker.m.daocloud.io",
  "https://docker.1ms.run",
  "https://hub.rat.dev",
  "https://docker.1panel.live"
]
```
> 注意：部分免费镜像源对**大镜像**会返回损坏数据（报 `magic number mismatch`），
> 遇到时换另一个源单独拉取即可。大镜像建议**串行拉取**，并行会互相抢带宽。

#### 中间件访问信息
| 服务 | 地址 | 账号 |
|---|---|---|
| MySQL | localhost:3306 | root / 123456 |
| Redis | localhost:6379 | 无密码 |
| RabbitMQ | localhost:5672 / 管理台 http://localhost:15672 | admin / admin |
| RustFS | localhost:9000 / 控制台 http://localhost:9001 | minioadmin / minioadmin |
| Milvus | localhost:19530（gRPC）/ 健康检查 http://localhost:9091/healthz | 无 |
| Elasticsearch | localhost:9200 | 已关闭安全 |


### 3. 编译并启动服务
```bash
# 根目录编译全部模块
mvn clean install -DskipTests

# 方式一：直接运行可执行 jar（推荐，避免 -am 触发父工程插件）
java -jar wisebase-auth/target/wisebase-auth-1.0.0-SNAPSHOT.jar

# 方式二：Maven 插件运行（必须先 install 依赖模块，且不要加 -am）
mvn -pl wisebase-auth spring-boot:run
```
> 注意：`spring-boot-maven-plugin` 已在父 POM 显式绑定 `repackage`，
> 因为本项目未继承 `spring-boot-starter-parent`，否则产出的 jar 不可执行。


### 4. 验证接口

**健康检查（免登录，标准 actuator 端点）**
```bash
curl http://localhost:8081/actuator/health
curl http://localhost:8082/actuator/health
```
返回 `status: UP` 以及各依赖组件明细，便于快速定位是哪个下游出问题：
```json
{"status":"UP","components":{
  "db":{"status":"UP","details":{"database":"MySQL"}},
  "redis":{"status":"UP","details":{"version":"7.4.11"}},
  "diskSpace":{"status":"UP"},
  "ping":{"status":"UP"}}}
```

**kb 服务连通性（业务接口，验证应用自身可用）**
```bash
curl http://localhost:8082/api/kb/ping
```

**服务管理脚本**
```powershell
# 一键冷启动（Docker 引擎 → 中间件 → 应用服务，重启电脑后用这个）
powershell -ExecutionPolicy Bypass -File scripts\start-all.ps1
# 只启动应用服务（中间件已在运行时用这个，更快）
powershell -ExecutionPolicy Bypass -File scripts\start-services.ps1
# 停止（仅停本项目 java 进程，中间件容器不受影响）
powershell -ExecutionPolicy Bypass -File scripts\stop-services.ps1
```
> 排查服务是否存活，先看端口：`Test-NetConnection 127.0.0.1 -Port 8082 -InformationLevel Quiet`
> 返回 `True` 说明进程在监听；返回 `False` 说明服务未启动，此时去看 `logs\{模块名}.out.log`。

**注册**
```bash
curl -X POST http://localhost:8081/api/auth/register \
  -H "Content-Type: application/json" \
  -d '{"username":"demo","password":"123456","nickname":"演示账号"}'
```
返回的 `data.token` 即为后续请求所需的 JWT。

**登录**
```bash
curl -X POST http://localhost:8081/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"demo","password":"123456"}'
```

**携带 Token 访问受保护接口**
```bash
curl http://localhost:8081/api/auth/me \
  -H "Authorization: Bearer <上一步返回的 token>"
```

### 5. 中间件管理台
| 服务 | 地址 | 账号 |
|---|---|---|
| RabbitMQ 管理台 | http://localhost:15672 | admin / admin |
| RustFS 控制台 | http://localhost:9001 | minioadmin / minioadmin |
| Elasticsearch | http://localhost:9200 | 无（已关闭安全） |

## 公共基建说明

`wisebase-common` 通过 Spring Boot 自动装配（`META-INF/spring/...AutoConfiguration.imports`）生效，业务模块只需依赖即可获得：

| 组件 | 作用 |
|---|---|
| `Result<T>` / `PageResult<T>` | 统一返回体，自动填充 traceId、timestamp |
| `ErrorCode` | 分段错误码：A0xxx 通用 / B1xxx 用户 / C1xxx 知识库 / C2xxx 检索 / D1xxx 模型 |
| `BusinessException` + `GlobalExceptionHandler` | 业务异常快捷抛出，全局统一转返回体 |
| `TraceIdFilter` | 每请求生成 traceId 写入 MDC，日志与响应体透出，支持上游透传 |
| `JwtUtil` + `AuthInterceptor` + `UserContext` | JWT 签发解析、鉴权拦截、ThreadLocal 用户上下文 |
| `IdGenerator` | 雪花 ID，用于 Milvus 向量主键（切片时即生成，第 3 周直接复用） |
| `TokenEstimator` | Token 数估算（中文 1 字≈1 token，英文 4 字符≈1 token），第 3 周接入真实模型后校准 |
| `PageQuery` | 分页查询基类，内置 pageSize ≤ 200 上限保护 |
| `MybatisPlusAutoConfiguration` | 分页插件 + create_time/update_time 自动填充，各业务模块无需重复配置 |
| `logback-spring.xml` | 控制台 + 滚动文件日志，pattern 含 traceId |

### 配置项（各服务 `application.yml`）
```yaml
wisebase:
  auth:
    enabled: true            # 是否启用鉴权拦截器
    secret: <32字节以上密钥>   # 生产用环境变量 WISEBASE_AUTH_SECRET 覆盖
    expire-minutes: 720      # Token 有效期
    exclude-paths:           # 免鉴权路径
      - /api/auth/login
      - /api/auth/register
```

## 知识库服务接口（M1-W2）

统一前缀 `http://localhost:8082`，除 `/api/kb/ping` 外均需 `Authorization: Bearer <token>`。
业务错误统一返回 HTTP 200 + 响应体 `code` 字段（见 `ErrorCode`）。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/kb` | 创建知识库 |
| GET | `/api/kb?pageNum=&pageSize=&keyword=&visibility=` | 知识库分页列表 |
| GET | `/api/kb/{id}` | 知识库详情 |
| PUT | `/api/kb/{id}` | 更新知识库 |
| DELETE | `/api/kb/{id}` | 删除知识库（级联清理其下文档的 Milvus/ES 索引、切片、MinIO 对象后软删） |
| POST | `/api/kb/{kbId}/documents` | 上传文档（multipart，字段名 `file`），同步完成解析切片 |
| GET | `/api/kb/{kbId}/documents?status=&keyword=` | 文档分页列表 |
| GET | `/api/documents/{id}/chunks` | 查看切片明细（调优/验收用） |
| POST | `/api/documents/{id}/retry` | 重试处理失败的文档 |
| DELETE | `/api/documents/{id}` | 删除文档（软删记录 + 物理删切片 + 删 MinIO 对象） |

**上传示例**
```bash
curl -X POST http://localhost:8082/api/kb/1/documents \
  -H "Authorization: Bearer <token>" \
  -F "file=@/path/to/doc.pdf"
```

**文档处理状态机（同步管道，五阶段）**
```
UPLOADED → PARSING → SLICING → EMBEDDING → INDEXING → COMPLETED
                                                    ↘ FAILED（记录 fail_reason，可调重试接口）
```
> 第 5 周会替换为 RabbitMQ 异步管道（parse / slice / embed 三段队列），状态机不变。

**切片策略**：`RECURSIVE`（默认，递归降级 + 相邻合并 + 重叠）/ `FIXED`（定长滑窗）。
`SEMANTIC` 为第 6 周计划项，当前调用会返回明确的"暂不支持"提示而非静默降级。

**对象存储 Key 约定**：`{tenantId}/{kbId}/{雪花ID}_{原文件名}`，便于按前缀排查与批量清理。

## 向量化与混合检索（M1-W3）

**配置**：向量能力依赖 SiliconFlow（OpenAI 兼容协议）。启动 kb 服务前设置环境变量：
```powershell
$env:SILICONFLOW_API_KEY = "sk-xxxx"   # 未设置时管道会在 EMBEDDING 阶段以 1203 失败
```
其他可覆盖项：`AI_BASE_URL`（默认 https://api.siliconflow.cn）、`AI_EMBEDDING_MODEL`（默认 BAAI/bge-m3）、
`MILVUS_HOST`、`ES_URIS`（默认 http://localhost:9200）。

**入库管道**（`DocumentProcessService`，同步执行）：
1. **重跑清理**：处理前先清该文档在 Milvus/ES 的旧索引（`VectorCleaner`，必须在删 MySQL 切片前调用——vector_id/chunk_id 的映射以 kb_chunk 为唯一来源）
2. **解析 → 切片落库**（切片时即生成 vector_id 雪花主键）
3. **EMBEDDING**：切片内容分批（16 条/批）调 BGE-M3，返回后 L2 归一化（归一化后 IP 内积等价余弦）
4. **INDEXING**：双写 Milvus（HNSW/IP，kb_id 作 partition_key 自动分区）与 ES（`kb_chunk_bm25`，_id = chunk_id，ik_max_word 索引 / ik_smart 查询）

**三端一致性**：删除/重跑文档时顺序为「清 Milvus+ES → 删 kb_chunk → 删 MinIO 对象 → 软删记录」，
任一索引端清理失败即终止，避免新旧切片并存导致检索重复命中。

**混合检索**（`POST /api/search`）：
- 双路召回并行：Milvus ANN（ef=128，含查询向量化）与 ES BM25（match 走 ik_smart）互不依赖，走独立命名线程池并行执行（单路等待上限 8s）
- 容错降级：单路失败/超时降级为另一路并 `warn` 告警（检索仍可用），两路都失败才整体失败（错误码 1211）
- RRF 融合：`score = Σ 1/(60 + rank)`，只依赖排名不依赖原始分数量纲，双路同时命中的切片自然靠前
- 回表补全：按 chunk_id 批量查 MySQL 组装内容与文档名；索引已删的切片跳过（清理竞态兜底）

```bash
curl -X POST http://localhost:8082/api/search \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -d '{"kbId":4,"query":"混合检索是什么","topK":5}'
```

**存量文档补索引**：W3 之前入库的文档没有索引数据，检索不到。重新上传（或删除后重传）即可走完整管道；
已有 COMPLETED 文档的「原地重建索引」能力待第 5 周 MQ 管道一并实现。

## RAG 问答链路（M1-W4）

**架构**：chat 服务（:8083）独立部署，通过 HTTP 调用 kb 服务的检索接口并透传用户 JWT
（两服务共用同一 JWT secret，kb 验签后即可获得用户上下文）。M2 引入网关后该机制不变。

**接口**（统一前缀 `http://localhost:8083`，均需登录）：

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/chat/sessions` | 创建会话（`{"kbId":6}`，跨服务校验 KB 归属） |
| GET | `/api/chat/sessions` | 我的会话列表（标题为首条消息前 20 字，自动生成） |
| GET | `/api/chat/sessions/{id}/messages` | 消息历史（ASSISTANT 消息含解析后的 refs 数组） |
| DELETE | `/api/chat/sessions/{id}` | 删除会话（软删，消息物理保留） |
| POST | `/api/chat/sessions/{id}/messages` | **提问（SSE 流式）** |
| POST | `/api/chat/messages/{id}/feedback` | 消息反馈：`{"feedback":1}` 赞 / `-1` 踩（仅 ASSISTANT 消息） |

**SSE 事件协议**（`POST /sessions/{id}/messages`，Content-Type: text/event-stream）：
```
event: start   data: {"userMessageId":...}     检索完成，开始生成
event: refs    data: [{chunkId,docId,docName,seq,content,score}...]   引用列表（生成前推送）
event: delta   data: {"text":"增量文本"}        逐 Token（前端打字机渲染）
event: done    data: {"messageId","model","inputTokens","outputTokens","latencyMs","firstTokenMs"}
event: error   data: {"message"}               任何阶段失败
```

**单次问答链路**：归属校验 → 最近 3 轮历史 + 问题落库 → HTTP 调 kb 混合检索 Top5 →
组装 Prompt（防幻觉指令 + 编号资料 [1][2] + 历史）→ DeepSeek-V3 流式生成 →
SSE 推送 → 流结束异步落库（refs JSON + Token 估算 + 首 Token/总延迟）→ 会话计数 +2。

**防幻觉**：Prompt 明确要求「资料不足时回答'知识库中暂无相关内容'，禁止编造」，
已验证知识库外问题（如问年假制度）得到准确拒答。

**W4 刻意简化**（后续迭代补齐）：Query 指代消解靠历史直接拼入 Prompt（W6 改写）、
Rerank 重排（W6）、模型主备降级（W7）、Token 真实计量（流式为估算值，W7 接 Redis 计量）、
SSE 心跳保活（本机开发无需，部署 Nginx 后补）。

## MQ 异步文档管道（M2-W5）

上传接口不再同步处理文档：落 MinIO + 建库记录后向 RabbitMQ 投递消息**立即返回**（实测 3.9MB 文件 354ms 返回，状态 `UPLOADED`），
解析/切片/索引由消费者异步完成，前端轮询文档状态即可。大文件上传不再阻塞 HTTP 线程。

```
上传/手动重试 ──doc.parse──▶ kb.doc.parse   ──▶ PARSING：MinIO 下载 + Tika 抽取（纯文本存派生对象）
                ──doc.slice──▶ kb.doc.slice  ──▶ SLICING：清旧向量/旧切片 + 切片批量落库
                ──doc.index──▶ kb.doc.index  ──▶ EMBEDDING → INDEXING → COMPLETED

消费失败 ──▶ kb.doc.{stage}.retry（TTL 30s）──到期──▶ 死信交换机按固定 DLK 回业务队列（最多 3 次）
重试耗尽 ──▶ kb.doc.dlx ──▶ kb.doc.dlq ──▶ 统一落 FAILED + failReason（"重试 3 次后失败[doc.index]：..."）
```

**消费幂等（无去重表）**：Mapper 提供 CAS 状态流转 `UPDATE ... WHERE status IN (阶段入口态, 本阶段运行态)`，
返回 0 行即重复投递/非法流转，消费者直接 ACK 丢弃。「运行态也在白名单」是重试链路的关键——
失败后文档停留在本阶段状态，30s 后重试消息必须能再次进入。

**消息只带 docId**：消费者从 DB 反查文档，天然容忍消息在途期间文档被删除（已验证：上传后立即删除，消息被优雅丢弃、队列无残留）。

**失败链路实测**：无效 API Key 注入 → EMBEDDING 停留 92s（3 次重试 × 30s）→ 死信落 FAILED，
failReason 完整记录阶段与原因；恢复 Key 后手动重试 `POST /api/documents/{id}/retry` → 4.3s 回到 COMPLETED。

**投递可靠性与并发**（W7 补强）：
- **Publisher Confirm**：`publisher-confirm-type: correlated` + `mandatory`，每次投递带 docId（消息头 + CorrelationData）。
  Broker 未确认或消息不可路由时回调补偿，把仍处非终态的文档落 FAILED（已完成的文档不覆盖），
  避免"消息没进队列 → 无人推进 → 文档静默停在 UPLOADED/PARSING"；`publisher-returns` 同时捕获不可路由消息。
- **并发可配**：消费者并发数与 prefetch 由 `wisebase.mq.concurrent-consumers` / `prefetch-count` 控制，默认 1（串行削峰）。
- **解析超时**：Tika 2.9 标准解析器不消费 ParseContext 超时设置，故在解析外层用「固定线程池 + 有界等待（120s）」保护，
  畸形文件不会长期阻塞消费者线程（局限：阻塞中的解析线程无法真正中断，池大小固定为 4）。

**W5 刻意简化**（后续迭代补齐）：重试间隔固定 30s（可做指数退避）、
非确定性/确定性错误分类重试（当前统一重试 3 次）。

## 开发约定

- **包结构**：`controller` / `service` / `service.impl` / `mapper` / `entity` / `dto` / `enums` / `config` / `storage` / `parser` / `slice`
- **返回**：Controller 统一返回 `Result<T>`；分页直接返回 `PageResult<T>`（其已继承 `Result`，不要再套一层）
- **HTTP 状态码约定**：
  - 业务错误 → HTTP 200 + 响应体 `code`（如 1101 知识库不存在），便于前端统一处理
  - 未登录 → 401；路径不存在 → 404；方法不支持 → 405；系统异常 → 500
  - 不要给业务异常加 `@ResponseStatus`，否则会破坏上述前端契约
- **异常**：可预期错误抛 `BusinessException`，不捕获后吞掉
- **多租户**：所有业务查询必须带 `tenant_id` 条件，从 `UserContext.getTenantId()` 获取；
  越权访问一律按"资源不存在"返回，避免泄露他人数据的存在性
- **日志**：关键链路用 `log.info("[业务动作] ...")` 格式，便于按 traceId 串联
- **构建**：改完代码务必用 `mvn clean install`（带 `clean`）。
  项目未继承 `spring-boot-starter-parent`，增量构建偶发不重新编译，
  会残留缺少方法参数名的 class，导致 Spring 抛
  `Name for argument of type [...] not specified`
- **分支**：`main` 主干 / `feat-xxx` 功能分支，按周合并

## 检索调优与量化评测（M2-W6）

**评测方法**：50 条评测集（`wisebase-kb/src/test/resources/eval/eval-set.json`），4 类 query——
15 条精确词命中（考察 BM25/RRF）、15 条语义改述（考察向量召回）、10 条多轮指代（raw/resolved 双跑，量化 Query 改写收益）、
10 条超范围问题（统计误答率，考察阈值兜底）。标注用 `docName + mustInclude 关键词`，不绑定切片序号，切片策略变更后依然可复测。

```bash
# 需先启动 auth/kb 服务并保证评测语料已入库；报告输出 docs/eval/report-{tag}.json
mvn test -pl wisebase-kb -Dtest=SearchEvalRunner -Deval=true -Deval.tag=baseline
```

**三轮实测对比**（同一 19 片语料库，TopK=5）：

| 指标 | 基线 RRF | +Rerank 精排 | +语义切片 |
|---|---|---|---|
| Recall@5（精确词） | 100% | 100% | 100% |
| MRR（语义改述） | 0.878 | **0.967** | 0.956 |
| Recall@5（指代问题·未改写） | 80% | 90% | **100%** |
| MRR（指代问题·改写后） | 0.850 | **1.000** | 1.000 |
| 超范围误答率（返回非空） | 100% | 100% | 100% |

> 误答率 100% 正是阈值兜底要解决的问题：RRF 分数是排名倒数之和、无绝对含义，
> 而 Rerank 的 relevance_score（0~1）有绝对含义——实测库内命中 Top1 最低 0.0224、超范围最高 0.0085，
> 阈值取 0.015 后超范围问题在问答链路直接回复「未找到相关内容」，不再调用 LLM（实测零 token 消耗）。

**W6 落地的四项优化**：
1. **BGE-Rerank 精排**：召回量扩大到 20 条整体送排，超时/失败自动降级 RRF 顺序（`RerankService`）
2. **语义切片**：相邻句向量相似度低于 mean-std 处判定话题边界，Embedding 失败降级递归切片（`SemanticSliceStrategy`）
3. **Query 改写**：结合最近 3 轮对话消解指代（「进水了还保吗」→「星尘 XD-200 便携咖啡机进水了还能保修吗」），失败回退原问题（`QueryRewriteService`）
4. **阈值兜底**：Top1 相关度 < 0.015 时不调 LLM 直接回复，SSE 事件协议不变（`RagChatService`）

**检索调试页**（前端 `/debug`）现展示 RRF 分数与精排相关度双指标，低于阈值的命中标红；
聊天页在 Query 改写生效时于回答下方展示「检索改写: ...」提示。

## W8 多租户加固（已完成）

1. **owner 维度隔离 + visibility 分级**：`requireReadable`（PRIVATE 仅创建者可见、TENANT 租户内可读）/
   `requireManageable`（创建者或 ADMIN 可写删）贯穿知识库、文档、检索、问答链路，越权按 KB_NOT_FOUND 返回不泄露存在性
2. **RBAC 接口级鉴权**：common 模块 `@RequireRole` 注解 + AuthInterceptor 统一校验（取 JWT claim 中的 role），
   管理接口 `POST /api/kb/reconcile/run` 仅 ADMIN
3. **配额拦截**：上传校验租户存储余量（`SUM(file_size) > quota_storage` 拒绝）；问答前校验 Token 余量、
   流结束原子累加 `tenant.used_token`（阈值兜底路径未调 LLM 不计）
4. **JWT secret 启动校验**：`wisebase.auth.strict-secret=true` 时 secret 命中已知默认值清单拒绝启动，
   开发环境默认仅告警；生产通过环境变量 `WISEBASE_AUTH_SECRET` + `WISEBASE_AUTH_STRICT=true` 启用
5. **索引侧补强**：
   - Milvus schema 增 `doc_id`/`version` 字段，按文档删除走 `deleteByDocId`（分区裁剪直删，无需回表反查）
   - Embedding 内容 hash 缓存（Redis，key 带模型隔离、TTL 30 天），重跑/重试相同切片零外呼
   - 三端一致性对账任务：每日凌晨 3 点（可配可关）+ 手动触发，Milvus/ES 多则删缺则补（Milvus 补齐走缓存）、
     MinIO 派生对象孤儿清理、原文孤儿告警

> 注意：Milvus 集合 schema 变更（新增 doc_id 字段），服务启动时会自动检测旧 schema 并 drop 重建，
> **存量向量会丢失**，需重新上传文档或执行对账任务按 MySQL/缓存补齐（推荐直接重传）。

## 容器化部署（全栈一键启动）

目标机器只需 Docker（含 Compose v2），无需 JDK / Maven / Node。

```bash
# 1. 准备密钥（首次）
cp docker/.env.example docker/.env
# 编辑 docker/.env：至少修改 MYSQL_ROOT_PASSWORD / WISEBASE_AUTH_SECRET /
# WISEBASE_INTERNAL_TOKEN / ADMIN_API_KEY_SECRET / SILICONFLOW_API_KEY

# 2. 构建并启动（首次构建需下载 Maven/npm 依赖，耗时较长）
docker compose -f docker/compose-app.yml --env-file docker/.env up -d --build

# 3. 查看状态（等待全部 healthy）
docker compose -f docker/compose-app.yml ps

# 4. 访问
#    前端入口      http://localhost
#    网关/接口      http://localhost:8080/api/**
#    Nacos 控制台   http://localhost:8848/nacos
#    RabbitMQ       http://localhost:15672
#    RustFS 控制台  http://localhost:9001
```

**对外端口**：仅 `web:80` 与 `gateway:8080`；其余服务只在 `wisebase-net` 内部可达。
**MySQL**：容器内监听 3306，宿主机映射 `3307`（避免与本机 3306 冲突），首次启动由 auth 的 Flyway 自动建表。
**前端入口**：Nginx 托管 `dist`，`/api` 统一反代到网关，浏览器不再直连各微服务。

> 注意：
> 1. 本文件与 `docker/docker-compose.yml`（仅中间件、开发用）**不要同时运行**，端口会冲突；
> 2. 首次启动按 mysql/redis/rabbitmq/nacos → auth（建表）→ kb/chat/agent/teach/admin → gateway → web 的顺序等待健康检查；
> 3. 从旧版本升级时，RabbitMQ 重试队列 TTL 已变更，需先删除存量 `kb.doc.{parse,slice,index}.retry` 队列再启动；
> 4. `.env` 含密钥，禁止提交仓库；生产环境请使用真实的随机密钥。

**CI**：`.github/workflows/ci.yml` 在 push / PR 时执行后端 `mvn verify`（单测 + Testcontainers 集成测试 + 打包）、
前端 typecheck + build，并用 Buildx 验证 `gateway` / `kb` 镜像与前端镜像可构建（全量镜像构建留给发布流水线）。

## 运维：告警通知与备份恢复

**告警链路**：Prometheus 规则（9 条：可用性 / 5xx / P95 / LLM 失败率 / 文档管道 / JVM / 连接池）→ Alertmanager（`docker/alertmanager/start.sh` 从环境变量生成运行时配置，密钥不落仓库）→ 通知渠道。

```bash
# 通知渠道在 docker/.env 配置（全部留空则只进 Alertmanager UI 不外发）：
#   邮件：ALERT_SMTP_SMARTHOST / ALERT_SMTP_FROM / ALERT_SMTP_USER /
#         ALERT_SMTP_PASSWORD / ALERT_SMTP_TO（SMTP 587 + STARTTLS）
#   通用 Webhook：ALERT_WEBHOOK_URL（AM 原生 JSON，对接飞书/钉钉机器人需格式适配器）
# UI（仅绑本机回环）：http://127.0.0.1:9093
# 验证：docker compose -f docker/compose-app.yml exec alertmanager amtool check-config /tmp/am/alertmanager.yml
```

critical 级告警 2 小时重发、warning 4 小时，按 `alertname + job` 分组聚合。

**备份与恢复**：有状态源头只有 **MySQL**（用户/知识库/文档元数据/计量）与 **RustFS**（文档派生对象、teach 快照）；
Milvus/ES 属可再生数据（重新 ingest + 重建索引即可），不纳入备份。

```bash
./scripts/backup.sh    # MySQL 全库快照 + RustFS 数据卷打包，各保留最近 7 份
# 定时（crontab）：0 3 * * * /opt/wisebase/scripts/backup.sh >> /var/log/wisebase-backup.log 2>&1

./scripts/restore.sh backups/mysql-<ts>.sql.gz backups/rustfs-<ts>.tar.gz
# 恢复演练（建议每月一次）：在测试目录起一套空栈 -> restore.sh -> 核对
#   1) show databases 与文档/会话条数；2) 任一文档详情可打开、teach 快照可下载；
#   3) 重新上传一个文档，验证 ingest 管道与混合检索正常
```

## 压测与容量基线

压测脚本在 `scripts/loadtest/`（k6），全部经网关访问，同时覆盖 Sentinel、Nacos 路由与下游服务。
结果摘要写入 `docs/perf/*.json`，可直接对比不同版本。

```powershell
# 前置：全栈已启动（docker compose -f docker/compose-app.yml up -d，或本地 7 个服务）
powershell -ExecutionPolicy Bypass -File scripts\loadtest\run-loadtest.ps1                 # 全部场景
powershell -ExecutionPolicy Bypass -File scripts\loadtest\run-loadtest.ps1 -Scenario read -Vus 50 -Hold 60s
```

| 场景 | 内容 | 指标 |
|---|---|---|
| `k6-read.js` | 知识库列表/详情、文档列表、混合检索 | `kb_list` / `kb_detail` / `doc_list` / `search` 耗时、RPS、错误率 |
| `k6-ingest.js` | 上传 → MQ 解析/切片/向量化/索引 → 终态 | `upload_ms`（同步段）、`ingest_pipeline_ms`（端到端） |
| `k6-chat.js` | RAG SSE 问答 | `chat_stream` 整条流耗时（含 LLM） |

**实测基线**（2026-12-09，单机：7 个服务 JVM + Docker 中间件，压测客户端与网关同机，同一出口 IP）：

| 场景 | 并发 | 吞吐 | P95 | 错误率 |
|---|---|---|---|---|
| 读链路 | 20 VU | 46.8 req/s | 整体 315ms / 检索 384ms | 0% |
| 读链路 | 50 VU | 99.0 req/s | 整体 455ms / 检索 629ms | 0% |
| 读链路 | 100 VU | 157.6 req/s | 整体 707ms / 检索 869ms | 0% |
| 上传管道 | 2 VU × 3 | 6 篇 | 上传同步 265ms / 端到端 2.06s | 0% |
| RAG 问答 | 2 VU | 0.36 次/s | 整条流 7.7s（p50 4.8s） | 0% |

**结论**：

1. 读链路在 100 并发、158 req/s 下仍零错误、P95 707ms，瓶颈在检索侧（向量+BM25+精排），网关与鉴权开销可忽略；
2. 问答吞吐由 LLM 时延决定（单次 5s 量级），扩缩容应按「并发流数 × 配额」而非 CPU 估算；
3. 网关默认按 IP 限流 50 QPS，20 VU 压测时即出现 30% 429——这是护栏按预期生效，
   因此把阈值改为可配置（`GATEWAY_BIZ_IP_QPS` / `GATEWAY_AUTH_IP_QPS`），压测与容量评估时抬高护栏、生产按需收紧；
4. 上传同步段稳定在 300ms 内，小文档端到端约 2s，主要成本是 Embedding 外呼。

> 注意：问答场景会真实调用大模型并消耗 Token，默认 2 VU；做更大并发前先确认配额与预算。

## 每日简报（M3）

agent 服务每天定时把 RSS/Atom 源的资讯整理成一份中文简报：采集 → 素材入租户研究库（复用 teach 的
`/api/internal/research/**` 管道，按 URL 幂等）→ LLM 汇总 → 落 `daily_digest`（Flyway V1 已建表，
唯一键 `(kb_id, digest_date)` 保证一天一份）。

```yaml
# agent 服务 wisebase.digest.*（容器部署在 docker/.env 中配置 DIGEST_* 变量）
wisebase:
  digest:
    enabled: true                 # 默认 false：定时任务不启用，避免无配置时外呼/耗 Token
    cron: "0 0 8 * * ?"           # 每天 8:00
    feeds:                        # RSS 2.0 / Atom 均可
      - https://www.ruanyifeng.com/blog/atom.xml
    max-items: 20                 # 单次参与生成的素材上限
    tenant-id: 1                  # 素材入库与 Token 计量的租户/用户身份
    user-id: 1
```

- **接口**：`GET /api/agent/digests/latest`（最新一份）、`GET /api/agent/digests?date=2026-12-10`（指定日期）、
  `POST /api/agent/digests/run?force=true`（仅 ADMIN 手动生成/覆盖）
- **前端**：导航「每日简报」（`/digest`），按日回看，Markdown 渲染正文与来源列表
- **可靠性**：Redis 分布式锁防多实例重复生成（锁降级可用）、当天已生成则幂等跳过（force 才覆盖）、
  Token 先原子预留后按 usage 校准（与问答计量一致）、单源失败跳过不阻塞

## 前端 E2E（Playwright）

覆盖四条主链路冒烟：登录（auth）、知识库与上传（kb）、SSE 流式问答（chat）、教学目标澄清（teach，依赖 LLM 默认跳过）。
设计原则：**后端栈未启动自动整体 skip（不误报）；chat 用例走空库阈值兜底路径，零 Token 成本验证完整 SSE 协议**。

```powershell
cd wisebase-web
npm run e2e        # 需后端栈已启动（本地 jar 直跑形态，auth 默认探测 8081）
npm run e2e:ui     # 调试模式
# 容器化全栈形态（compose 只暴露 80/8080）：
#   $env:E2E_BASE_URL="http://localhost"; $env:E2E_AUTH_URL="http://localhost:8080"; npm run e2e
# 启用教学 LLM 链路：$env:E2E_LLM="1"
```

CI 接入：`.github/workflows/e2e.yml`（手动 dispatch + 每日北京时间 02:00 定时）——
拉起 compose 全栈真实部署形态，未配 `SILICONFLOW_API_KEY` secret 时占位符降级、auth/kb/chat 三链路照常执行；
失败自动归档 Playwright 报告（trace/截图）与各服务日志。

## 下一步
1. 检索质量迭代：评测集扩容（50 → 100+）、低分命中与超范围问题的误答率复盘
2. E2E 用例加厚：大纲确认→分章生成→阅读器全链路（LLM 真实环境）、上传 UI 交互、告警通知（Alertmanager）与备份恢复演练
3. ~~前端 E2E 骨架与 CI~~（✅ 已完成：`wisebase-web/e2e` + `.github/workflows/e2e.yml`）
