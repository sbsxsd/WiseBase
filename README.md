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
| M1-W3 | 向量化入库（Milvus）、BM25 索引（ES）、检索接口 | ⬜ 待开发 |
| M1-W4 | RAG 问答链路、SSE 流式、会话管理、引用溯源 | ⬜ 待开发 |
| M2 | MQ 异步管道、混合检索调优、微服务拆分、多租户隔离 | ⬜ 待开发 |
| M3 | Function Calling、MCP Server、定时简报、上线部署、压测 | ⬜ 待开发 |

> 完整设计与迭代计划见上级目录 `WiseBase项目设计文档.md`

## 技术栈

**后端**：Spring Boot 3.2.5 / JDK 17 / MyBatis-Plus 3.5.5 / MySQL 8 / Redis 7 / RabbitMQ 3.13
**AI 层**：Spring AI / BGE-M3（Embedding）/ BGE-Reranker（重排）/ DeepSeek & GLM（主备降级）
**检索**：Milvus 2.4（向量）/ Elasticsearch 8（BM25 全文）
**其他**：MinIO（对象存储）/ XXL-JOB（定时任务）/ Docker / Nginx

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
│   └── slice/                  # 切片策略（接口 + 递归/定长实现 + 工厂）
├── wisebase-chat/              # 对话服务（:8083）：会话/RAG/SSE/溯源
├── wisebase-agent/             # Agent 服务（:8084）：FunctionCall/简报/MCP
├── docker/docker-compose.yml   # 中间件一键编排
└── sql/01_schema.sql           # 建表脚本（首次启动自动执行）
```

## 快速开始

### 1. 环境要求
- JDK 17、Maven 3.6+
- 中间件二选一：本机安装 MySQL（当前环境）/ Docker Desktop（推荐，M1 第 3 周起 Milvus 等必需）

### 2. 启动中间件

**方式 A：本机已装 MySQL + Docker 跑其余中间件（当前采用）**
本机 MySQL 8.0 已运行（端口 3306，root/123456），库表已初始化，直接复用：
```bash
mysql -uroot -p123456 < sql/01_schema.sql
```
其余中间件由 Docker 提供（本机 3306 被占用，故不启动 compose 中的 mysql 服务）：
```bash
docker compose -f docker/docker-compose.yml up -d redis rabbitmq minio milvus-etcd milvus
```
> Elasticsearch 镜像较大（约 1.2G），国内拉取较慢，可单独拉取：
> `docker pull docker.1panel.live/library/elasticsearch:8.13.4`

**方式 B：全部走 Docker Compose**
```bash
# 需先停掉本机 MySQL：Stop-Service MySQL80（管理员）
docker compose -f docker/docker-compose.yml up -d
```
建表脚本会在 MySQL 容器**首次启动**时自动执行。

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
| MinIO | localhost:9000 / 控制台 http://localhost:9001 | minioadmin / minioadmin |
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

**健康检查（免登录，kb 服务在 8082）**
```bash
curl http://localhost:8082/api/kb/ping
```
> 用户中心自身可访问 `/actuator/health`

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
| MinIO 控制台 | http://localhost:9001 | minioadmin / minioadmin |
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
| DELETE | `/api/kb/{id}` | 删除知识库（软删，级联软删其下文档） |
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

**文档处理状态机（第 2 周为同步执行）**
```
UPLOADED → PARSING → SLICING → COMPLETED
                              ↘ FAILED（记录 fail_reason，可调重试接口）
```
> 第 5 周会替换为 RabbitMQ 异步管道（parse / slice / embed 三段队列），
> 并补上 EMBEDDING / INDEXING 两个状态。

**切片策略**：`RECURSIVE`（默认，递归降级 + 相邻合并 + 重叠）/ `FIXED`（定长滑窗）。
`SEMANTIC` 为第 6 周计划项，当前调用会返回明确的"暂不支持"提示而非静默降级。

**对象存储 Key 约定**：`{tenantId}/{kbId}/{雪花ID}_{原文件名}`，便于按前缀排查与批量清理。

## 开发约定

- **包结构**：`controller` / `service` / `service.impl` / `mapper` / `entity` / `dto` / `enums` / `config` / `storage` / `parser` / `slice`
- **返回**：Controller 统一返回 `Result<T>`；分页直接返回 `PageResult<T>`（其已继承 `Result`，不要再套一层）
- **异常**：可预期错误抛 `BusinessException`，不捕获后吞掉
- **多租户**：所有业务查询必须带 `tenant_id` 条件，从 `UserContext.getTenantId()` 获取；
  越权访问一律按"资源不存在"返回，避免泄露他人数据的存在性
- **日志**：关键链路用 `log.info("[业务动作] ...")` 格式，便于按 traceId 串联
- **构建**：改完代码务必用 `mvn clean install`（带 `clean`）。
  项目未继承 `spring-boot-starter-parent`，增量构建偶发不重新编译，
  会残留缺少方法参数名的 class，导致 Spring 抛
  `Name for argument of type [...] not specified`
- **分支**：`main` 主干 / `feat-xxx` 功能分支，按周合并

## 下一步（M1 第 3 周）
1. 接入 Embedding 模型（BGE-M3），切片批量向量化
2. Milvus Collection 创建与写入，向量检索接口
3. Elasticsearch `ik` 分词索引，BM25 关键词召回
4. RRF 融合 + Rerank 重排，`/api/search` 检索调试接口（返回各阶段分数）
