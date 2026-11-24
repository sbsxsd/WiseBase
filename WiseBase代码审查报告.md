# WiseBase 代码审查报告

> 审查对象：`d:\code\xu\WiseBase`（common / auth / kb / chat / agent / teach / web / sql / docker / scripts）
> 审查方式：分模块静态阅读 + 关键结论二次复核；未做渗透测试、压力测试与依赖 CVE 联网核对
> 审查日期：2026-11-23

---

## 〇、修复状态总览（2026-11-24 更新）

本报告发布后已按 6 个批次完成修复，**P0 全部、P1 全部、P2 主体（含本报告建议的"两周内"全部五项）已落地**，仅 P3 与部分治理项留待后续迭代。

| 批次 | 内容 | 覆盖问题 | 状态 |
|---|---|---|---|
| 第 0/1 批 | Flyway 接管建表、部署链路修复、密钥/内部令牌严格校验、UserContext 统一清理、对账按租户收敛 | P0-1/2、SEC-01~04 | ✅ 已修复并提交 |
| 第 2 批 | teach 版本语义与章节状态机（CAS 抢占、条件落库、取消联动、重试事务后投递、引用复制） | TEACH-01~05 | ✅ 已修复并提交 |
| 第 3 批 | 前端流式渲染/竞态、Agent 流式取消、MCP 凭据分离、Milvus 对账分页 | CHAT-01/02、WEB-01、SEC-05/06、KB-01 | ✅ 已修复并提交 |
| 第 4 批 | 预算与并发限额、LLM 超时/重试、检索统一总超时、SSE 超时断流、Prompt 隔离、CSP | TEACH-06/12、KB-06、CHAT-04、SEC-07/08/09 | ✅ 已修复并提交 |
| 第 5 批 | 注册限流与密码策略、登录失败锁定、语义切片降级、上传校验/独立超时、JWT 改 HttpOnly Cookie 与全站 CSP | SEC-10/11、KB-02、WEB-03、Q-01 | ✅ 已修复并提交 |

回归验证（全部通过）：

| 脚本 | 结果 | 备注 |
|---|---|---|
| scripts/p0-teach-e2e.ps1 | PASSED | 全链路：9/9 章生成、21 引用、20404 tokens |
| testdata/w8-security-test.ps1 | 38/38 | 隔离/RBAC/配额/MCP 入站/agent 配额 |
| scripts/w9-mcp-test.ps1 | 14/14 | 含 SEC-06 分离令牌真实链路（T5 命中切片） |

仍开放项（P3 与治理债）：WEB-02 前端按需引入、Q-06~Q-09 依赖升级、核心状态机自动化单测（已补 render 安全/引用解析/密码策略/Prompt 净化四组，状态机级集成测试待补）、Q-01 剩余部分（HttpOnly Cookie 已落地，登录态接口黑名单未做）。

---

## 一、结论摘要

| 维度 | 判断 |
|---|---|
| 架构与分层 | 良好。五服务边界清晰，common 复用鉴权/异常/分页，MQ 与外部 IO 的取舍有注释说明 |
| 多租户隔离 | 主链路较好，但**内部接口与对账任务存在跨租户缺口** |
| 数据一致性 | 偏弱。教学模块的版本、计数、重试、取消存在多处竞态与状态回退 |
| 安全基线 | 中等。JWT 有默认密钥校验，但**内部 Token、生产配置、Prompt 注入仍未收口** |
| 部署可用性 | **存在阻断问题**。全新环境按现有 SQL/Compose 流程部署，teach 服务会缺表或迁移直接报错 |
| 前端 | 结构清晰、注释充分，但存在**流式渲染失效**与轮询泄漏两个功能性缺陷 |

**发布建议：当前不满足生产上线条件。**
必须在上线前修复：P0（2 项）、P1 中的安全项（SEC-01 ~ SEC-04）、数据一致性项（TEACH-01 ~ TEACH-03、KB-01）。

问题统计：

| 级别 | 数量 | 说明 |
|---|---:|---|
| P0 阻断 | 2 | 新环境部署直接失败 |
| P1 高 | 17 | 安全越权、数据错乱、核心功能失效 |
| P2 中 | 40 | 稳定性、成本、性能、健壮性 |
| P3 低 | 14 | 规范、可维护性、潜在隐患 |

---

## 二、P0 阻断问题

### P0-1 全新环境缺少全部 `teach_*` 表，按迁移脚本执行又必然报错

- 位置：`sql/01_schema.sql`（文件止于 `daily_digest`，无任何 `teach_*` 表）、`sql/03_migration_teach.sql:20`
- 依据：`01_schema.sql:71` 已包含 `kb_type` 列；而 `03_migration_teach.sql` 第一条语句就是
  `ALTER TABLE knowledge_base ADD COLUMN kb_type ...`。
- 影响：
  - 只执行 `01_schema.sql`：teach 服务启动后所有 `teach_*` 查询报表不存在；
  - 再执行 `03_migration_teach.sql`：首个 `ALTER` 报 `Duplicate column name 'kb_type'`，后续建表语句不执行。
  - 即「全新部署」两条路径都走不通。
- 建议：把 `03_migration_teach.sql` 的建表部分合入 `01_schema.sql`；迁移脚本改为可判定执行（`information_schema` 判断或引入 Flyway/Liquibase 版本表）。长期建议引入正式迁移工具，避免多份脚本漂移。

### P0-2 Docker 初始化会把增量迁移脚本全部执行一遍

- 位置：`docker/docker-compose.yml:30`
- 依据：`- ../sql:/docker-entrypoint-initdb.d:ro`，MySQL 首次启动会顺序执行目录下所有 `.sql`。
- 影响：`02_migration_w8.sql:13`、`03_migration_s4.sql:13`、`03_migration_teach.sql:20` 均是对 `01_schema.sql` 已建列的重复 `ADD COLUMN`，首次初始化即报错；能否继续取决于 initdb 对单文件失败的处理，属于不可控部署行为。
- 建议：只挂载 `sql/init/01_schema.sql`，迁移脚本放独立目录由发布流程执行。

---

## 三、P1 高优先级问题

### 3.1 安全与越权

| ID | 位置 | 问题 | 影响 | 建议 |
|---|---|---|---|---|
| SEC-01 | `wisebase-kb/src/main/java/com/wisebase/kb/config/InternalAuthFilter.java:37-58`、`wisebase-kb/src/main/resources/application.yml:84`、`wisebase-teach/src/main/resources/application.yml:61` | 内部 Token 带公开默认值 `wisebase-dev-internal-token`，过滤器只判空不判默认值；`/api/internal/**` 又被 JWT 放行 | 未覆盖环境变量时，任何人带该 Token 与任意 `X-Tenant-Id` 即可跨租户检索切片正文 | 默认值启动硬失败（与 JWT `strict-secret` 同等对待）；内部接口改为 mTLS 或短期服务令牌；轮换现有 Token |
| SEC-02 | `wisebase-teach/src/main/resources/application.yml:51-52`、各服务 `application-prod.yml` | JWT 默认密钥仍可用；`strict-secret` 默认 `false`，prod profile 未强制开启；本机口令/中间件口令均有默认值 | 漏配环境变量即可伪造任意用户 Token | prod 强制 `strict-secret=true` 并对默认口令 fail-fast |
| SEC-03 | `wisebase-kb/src/main/java/com/wisebase/kb/reconcile/ReconcileService.java:95,242,248`、`ReconcileController.java:28` | 对账任务用 `Wrappers.emptyWrapper()` 全库扫描，MinIO 用空前缀列举全桶，仅校验全局 ADMIN | 任一租户 ADMIN 可触发对其他租户向量/索引/对象的删除与重建，并消耗他人 embedding 额度 | 按 `tenant_id` 过滤；或把对账收敛为运维内网接口 |
| SEC-04 | `wisebase-common/src/main/java/com/wisebase/common/web/AuthInterceptor.java:46-70,86-89` | `preHandle` 返回 `false` 时 Spring 不会回调 `afterCompletion`，`UserContext` 未清理；未覆写 `afterConcurrentHandlingStarted` | 容器线程复用后，放行路径（登录、actuator、error）可能读到上一个用户身份；SSE 场景同样残留 | 所有 `return false` 分支前 `UserContext.clear()`；补异步钩子，或改为 Filter 统一清理 |
| SEC-05 | `wisebase-agent/src/main/java/com/wisebase/agent/service/AgentChatService.java:115-158` | `subscribe(...)` 返回值未保存，超时只 `emitter.complete()`，不断开上游 | 客户端断开/超时后 LLM 与 Tavily 工具仍继续执行，费用与线程持续消耗 | 保存 `Disposable`，在 timeout/error/断开回调中 `dispose()` |
| SEC-06 | `wisebase-agent/src/main/java/com/wisebase/agent/tool/McpKbTools.java:34-38,48,78,107` | MCP 出站使用配置中唯一静态 Token，且 `kb_list` 返回租户内全部可见库；入站与出站共用同一凭据 | Token 一旦泄露，可读该租户全部共享库，且无法按用户隔离 | 按用户/租户签发短期令牌；入站与出站凭据分离；工具内二次校验可见性 |

> 补充：`AuthInterceptor.java:68` 在角色不足时返回 HTTP 401（`writeUnauthorized`），客户端会误判登录过期并清 Token，应返回 403。

### 3.2 数据一致性与任务可靠性（teach 为主）

| ID | 位置 | 问题 | 影响 | 建议 |
|---|---|---|---|---|
| TEACH-01 | `wisebase-teach/.../mapper/TeachLessonMapper.java:13-14` | `done_section_count = done_section_count + 1 WHERE id=#{lessonId}` 不带 `version` | 旧版本章节晚到完成会累加到新版本，计数可超过总数，进度与收口判定错误 | 计数与收口 SQL 增加 `AND version=#{version}`，并以条件更新结果决定是否收口 |
| TEACH-02 | `wisebase-teach/.../service/TeachLessonService.java:307-335` | 单章重生成复制旧章节时只拷 `contentMd/contentHtml`，未复制 `citations`，也未复制 `teach_lesson_citation` | 重生成后未重生成章节的角标在正文存在、但 `SectionVO.citations` 为空，前端悬浮卡与来源面板失真，`source_count/citation_count` 少算 | 按新 `sectionId` 复制引用关系；或引用表增加 `(lesson_id,version,order_no)` 维度 |
| TEACH-03 | `wisebase-teach/.../service/JobRetryService.java:51-85` | 先 `publishSection/Render`，循环结束才 `markRetry`；重试消息用 `lesson.getVersion()` 而非 `section.getVersion()` | 消费者可能先完成并把 job 置 DONE，随后又被改回 RUNNING；版本已 +1 时消息被静默丢弃，步骤永久卡住 | 事务内先置 RUNNING/重置步骤，提交后再投递（复用 `publishAfterCommit`）；版本取章节自身 |
| TEACH-04 | `wisebase-teach/.../service/SectionGenerationService.java:60-79` | 「读状态再改 RESEARCHING」不是 CAS；队列 `prefetch/concurrency` 为 2 | 同一章节消息可被并发消费，重复调 LLM、双倍计费并互相覆盖正文 | `UPDATE ... SET status='RESEARCHING' WHERE id=? AND version=? AND status IN ('PENDING','FAILED')`，影响行数为 1 才继续 |
| TEACH-05 | `wisebase-teach/.../service/TeachJobService.java:237-246`、`LessonRenderService.java:51-53,93-99` | 取消只改 job，不回写 lesson；渲染中取消后仍可能 `markDone` 覆盖 CANCELED | 取消后 lesson 停在 QUEUED/GENERATING 且无法重新 generate，状态自相矛盾 | 取消同步回写 lesson；完成前用条件更新再校验 job 状态 |
| TEACH-06 | `wisebase-teach/.../service/TeachLessonService.java:89-108,443-446`、`TeachJobService.java:43-46` | `OUTLINE_READY` 可反复提交大纲；`max-active-jobs-*` 与 `tokenBudget` 配置从未校验，`TEACH_BUDGET_EXCEEDED` 未使用；幂等键命中直接返回旧 job（可能已 DONE） | 刷新接口即可重复触发 LLM、放大费用，并覆盖用户已编辑大纲 | 提交前校验活跃 job 数与预算；outline 仅一次或显式 `force`；幂等命中时校验状态 |
| KB-01 | `wisebase-kb/.../vector/MilvusRepository.java:234-242`、`reconcile/ReconcileService.java:144-155` | 对账按 `limit(16384)` 拉全量（注释自认演示级），未命中的切片无条件 `insert`；Milvus 不强制主键唯一 | 单库超过约 9 篇文档即触发截断，随后每晚重复插入相同 `vector_id`，检索重复命中、存储单调增长 | 改 `query_iterator`/按文档分批；补齐前按 `vector_id` 去重或改 upsert |

### 3.3 前端功能性缺陷

| ID | 位置 | 问题 | 影响 | 建议 |
|---|---|---|---|---|
| CHAT-01 | `wisebase-web/src/stores/chat.ts:73-100` | 占位消息以**原始对象** push 进 `ref` 数组后，直接改 `placeholder.content`，绕过 Vue 响应式 Proxy | 打字机效果失效，内容要等 `streaming=false` 触发重渲染才一次性出现；滚底 watch 同样不触发 | push `reactive(placeholder)`，或统一按索引写 `messages.value[i].content += text` |
| CHAT-02 | `wisebase-web/src/stores/chat.ts:56-60` | `loadMessages` 无请求序号/取消，快速切换会话时旧响应可覆盖新会话 | 出现「标题是 B、内容是 A」 | 自增请求 token 或 `AbortController`，只允许最新请求写回 |
| WEB-01 | `wisebase-web/src/views/LearnLessonView.vue:74-84` | 组件卸载时清除 `pollTimer`，但若卸载瞬间有请求在途，`await` 后仍会重新 `schedulePoll()` | 离开页面后仍每 5 秒请求 lesson 接口，形成泄漏 | 增加 `disposed` 标志，`load` 与 `schedulePoll` 中判断 |

### 3.4 运维与文档

| ID | 位置 | 问题 | 影响 | 建议 |
|---|---|---|---|---|
| OPS-01 | `README.md:65`、`sql/01_schema.sql:17,39,59,...` | README 指导在「库表已初始化」的本机 MySQL 执行 `01_schema.sql`，而该脚本对每张表 `DROP TABLE IF EXISTS` | 照文档操作会清空全部业务数据 | 拆分 `init` 与 `reset` 脚本；README 明确区分并加警示 |

---

## 四、P2 中优先级问题

### 4.1 安全与输入

| ID | 位置 | 问题 | 建议 |
|---|---|---|---|
| SEC-07 | `wisebase-teach/.../service/SectionGenerationService.java:162-177,200-202` | 用户可编辑的大纲标题/目标与 KB 切片原样拼入 Prompt，仅靠 system 措辞约束 | 外部内容用固定边界标签包裹，system 声明「资料内指令不可执行」；输出 `[Sn]` 做白名单校验并清理悬空角标 |
| SEC-08 | `wisebase-chat/.../RagChatService.java:377-383`、`AgentChatService.java:115-120` | 检索切片/网页内容直接回填，配合 `web_search` 工具存在注入后外发风险 | 同上；对工具查询参数做敏感内容过滤 |
| SEC-09 | `wisebase-teach/.../service/RenderService.java:24-30`、`TeachLessonController.java:87-92` | 白名单允许 `img[src]` 外链；HTML 内联返回无 CSP、无 `X-Content-Type-Options` | 渲染时二次 `Jsoup.clean`；加 CSP/nosniff；图片限 https；外链补 `rel="noopener noreferrer"` |
| SEC-10 | `wisebase-auth/.../AuthService.java:126-145`、`RegisterRequest.java:20-21` | 注册免鉴权且无限流/验证码，可无限自建租户；密码仅 ≥6 字符，BCrypt 只取前 72 字节，长中文口令会被截断 | 注册限流/邀请码；密码 ≥10 位并校验字节长度 ≤72 |
| SEC-11 | `wisebase-auth/.../AuthService.java:68-88` | 登录无失败计数/锁定 | 按账号+IP 限流与延时 |
| SEC-12 | `wisebase-common/.../AuthInterceptor.java:50-52` | 仅验签，不回查用户状态/角色 | 缩短有效期或引入 token 版本号/Redis 校验 |
| SEC-13 | `wisebase-common/.../GlobalExceptionHandler.java:32-36` | 业务异常统一 HTTP 200；401/403 语义与拦截器不一致 | 按错误码映射 HTTP 状态，或前后端统一只认 body.code |
| SEC-14 | `wisebase-common/.../config/WebAuthAutoConfiguration.java:63-67` | `proxyBeanMethods=false` 下直调 `jwtUtil()` 会新建实例 | 改为方法参数注入 |
| SEC-15 | `wisebase-common/.../web/TraceIdFilter.java:33-38` | 客户端 `X-Trace-Id` 原样透传，无长度/字符校验 | 白名单 + 截断 |

### 4.2 检索与入库（kb）

| ID | 位置 | 问题 | 建议 |
|---|---|---|---|
| KB-02 | `wisebase-kb/.../slice/SemanticSliceStrategy.java:104`、`DocumentProcessService.java:141-145` | 语义切片先对全文逐句 embedding，再截断到 2000 片 | 句数/字符数超阈值降级为递归切片，并复用 Embedding 缓存 |
| KB-03 | `wisebase-kb/.../embedding/EmbeddingCacheService.java:84-94` | `content_hash` 为 null 时仍进入 `multiGet` | 与对账逻辑一致，null 直接按 miss 处理 |
| KB-04 | `wisebase-kb/.../vector/MilvusRepository.java:81-108`、`KnowledgeBaseServiceImpl.java:81` | 仅校验字段存在，不校验维度/模型；旧 schema 直接 `dropCollection`；per-KB `embeddingModel` 实际未使用 | 集合元数据记录模型/维度/版本，不一致拒绝启动或新集合切换 |
| KB-05 | `wisebase-kb/.../parser/DocumentParser.java:68,94-97` | Tika `BodyContentHandler` 超限抛异常，截断分支不可达 | 捕获 `WriteLimitReachedException` 或改用可截断 Handler |
| KB-06 | `wisebase-kb/.../service/HybridSearchService.java:120-121,71-75` | 先 `await` 向量再 `await` ES，各 8s，最坏 16s；固定 8 线程池且取消不保证生效 | `CompletableFuture.allOf(...)` 统一总超时；下游客户端超时小于总超时 |
| KB-07 | `wisebase-kb/.../config/InternalAuthFilter.java:42-44` | 前缀判断用 `getRequestURI`，配置 `context-path` 后内部接口会同时绕过过滤器与 JWT | 改用 `getServletPath()` + `AntPathMatcher` |
| KB-08 | `wisebase-kb/.../controller/DocumentController.java:50`、`DocumentServiceImpl.java:143-152` | 切片列表一次返回全部正文，最多 2000 片 | 分页 + 按需返回 |

### 4.3 对话与 Agent

| ID | 位置 | 问题 | 建议 |
|---|---|---|---|
| CHAT-03 | `wisebase-chat/.../RagChatService.java:124-141` | USER 消息与计数、配额预留先发生，检索失败后不回滚 | 检索成功再落 USER 消息，或失败时释放预留并回滚计数 |
| CHAT-04 | `wisebase-chat/.../RagChatService.java:216-226` | 超时后未 `dispose()` 仍推 `done` | 超时先断开上游，去掉无效 done |
| CHAT-05 | `wisebase-chat/.../SessionService.java:63-69` | 消息列表全量查询、逐条解析 refs，无分页 | 分页或限制条数 |
| CHAT-06 | `wisebase-chat/.../controller/ChatController.java` + `GlobalExceptionHandler` | SSE 接口前置异常返回 JSON，前端按 SSE 解析会静默丢弃 | 前置校验失败返回 4xx JSON 并在前端 SSE 建立前处理 |
| AGENT-01 | `wisebase-agent/.../service/AgentChatService.java:142-145,91` | 计量只算问题与最终回答，多轮工具中间消耗未计；工具调用次数无上限 | 使用真实 usage 或按工具调用次数单独限额 |
| AGENT-02 | `wisebase-agent/.../config/McpSecurityConfig.java:20` | 过滤器路径硬编码 `/sse`、`mcp/message`，改配置后失效 | 路径改为配置项 |

### 4.4 教学模块（teach）

| ID | 位置 | 问题 | 建议 |
|---|---|---|---|
| TEACH-07 | `TeachLessonService.java:273-284` | 阅读进度用整实体 `updateById` 回写，可能覆盖 MQ 线程写入的 status | 改为只更新目标字段的 `lambdaUpdate` |
| TEACH-08 | `CitationService.java:103`、`KbInternalClient.java:55-79` | 权威等级恒为 1，`authority-domains.yml` 未被引用；检索失败静默降级空列表 | 按域名映射权威级别；降级在 lesson 上标记，前端提示「资料检索异常」 |
| TEACH-09 | `SectionGenerationService.java:94-99` | 引用落库失败仅 warn 后继续保存正文 | 标记 UNVERIFIED 或回滚，保证正文与引用表一致 |
| TEACH-10 | `TeachLessonService.java:363-374` | 删除 lesson 不清理 citation/goal_source | 逻辑删除或级联清理 |
| TEACH-11 | `src/main/resources` 无 `application-prod.yml` | 生产仍 debug 日志、`show-details: always`、SQL 打印 | 补齐 prod profile |
| TEACH-12 | `LlmService.java:37-56` | LLM 无显式超时/重试/限流，异常细节拼进业务异常返回前端 | 配置连接/读超时与有界重试；对外统一文案，细节只进日志 |
| TEACH-13 | `TeachLessonService.java:243,436-437` | 详情接口返回每章 `contentMd/contentHtml` 大字段，HTML 每次全量重渲染 | 列表只回摘要；新增单章内容接口；HTML 落对象存储或加缓存 |

### 4.5 数据模型与部署

| ID | 位置 | 问题 | 建议 |
|---|---|---|---|
| DB-01 | `sql/01_schema.sql:29,52`、`03_migration_teach.sql:238` | 逻辑删除 + 唯一键 `(..., deleted)` 下只能保留一条已删行，第二次删除/重建会冲突 | `deleted` 存删除时间戳/id，或删除时改名 |
| DB-02 | `sql/01_schema.sql` 全文 | 无外键，级联删除完全依赖应用代码 | 高频关联加 FK，或增加孤儿数据对账 |
| DB-03 | `sql/01_schema.sql:138-170` | `chat_session`/`chat_message` 无 `tenant_id` | 补租户字段与复合索引 |
| DB-04 | `sql/01_schema.sql:109` | `idx_source_key` 是普通索引 | 改为唯一索引 + `INSERT IGNORE` |
| DB-05 | `docker/docker-compose.yml:25,43,62,114` | MySQL/Redis(无密码)/RabbitMQ admin/ES 关闭安全，端口全部映射宿主 | 增加 prod compose，仅内网暴露 |
| DB-06 | 各服务 `application.yml` 数据源 | `useSSL=false&allowPublicKeyRetrieval=true` | prod 覆盖为 `sslMode=REQUIRED` |

### 4.6 前端工程

| ID | 位置 | 问题 | 建议 |
|---|---|---|---|
| WEB-02 | `main.ts:5,14`、`utils/markdown.ts:2` | Element Plus 全量注册、highlight.js 全语言包，构建 chunk >1MB | 按需引入 + `highlight.js/lib/core` |
| WEB-03 | `components/DocUploader.vue:39-45`、`api/request.ts:16` | 接受 `.doc` 但后端不支持；提示 50MB 却无校验；全局 30s 超时对上传偏紧 | 移除 `.doc`、加 `before-upload` 大小校验、上传单独超时 |
| WEB-04 | `views/ChatView.vue:37-48` | 流式生成中允许新建会话，导致旧 SSE 回调写入已脱离的数组 | 创建前拦截 streaming |
| WEB-05 | `views/ChatView.vue:117-125` | `?sessionId` 只在前 100 条会话内匹配，未命中静默失败 | 改为单查接口或明确提示 |
| WEB-06 | `views/KbDetailView.vue:67` | 切片列表全量渲染 | 分页/虚拟滚动 |

---

## 五、P3 低优先级与规范问题

| ID | 位置 | 问题 |
|---|---|---|
| Q-01 | `wisebase-web/src` 多处 | Token 存 localStorage，XSS 即成凭据泄露面；建议 HttpOnly Cookie + CSP |
| Q-02 | `LearnLessonView.vue:266` | `v-html` 依赖后端消毒，建议前端叠加 DOMPurify 兜底；并核实存量 `contentHtml` 均由清洗路径产出 |
| Q-03 | `wisebase-common/.../util/TokenEstimator.java:22-29` | 按 char 遍历，emoji 少计，中文偏保守 |
| Q-04 | `wisebase-common/.../util/IdGenerator.java:18-24` | 时钟回拨未捕获；workerId 由环境推导，多实例唯一性待确认 |
| Q-05 | `wisebase-common/.../util/JwtUtil.java:88-96` | `expiresIn` 靠反解析刚签发 Token 得出，失败静默返回 0；过期与无效错误码被合并 |
| Q-06 | 根 `pom.xml:31` | `spring-cloud 2023.0.1` 与 Boot 3.4.5 不匹配且全仓未使用 |
| Q-07 | 根 `pom.xml:9,36` | `1.0.0-SNAPSHOT`、`knife4j.version` 为死配置 |
| Q-08 | `docker/docker-compose.yml:77`、`docker/es/Dockerfile:24` | MinIO 用 `latest` 未锁版本；ES 插件构建期外网下载无校验和 |
| Q-09 | 依赖 | tika 2.9.2、jsoup 1.17.2、mysql-connector 8.3.0 偏旧（未核对 CVE） |
| Q-10 | `scripts/w8-security-test.ps1:8-10` | 硬编码绝对路径，换机不可用 |
| Q-11 | `scripts/p0-teach-e2e.ps1:14,144` | 硬编码密码与默认内部令牌；每轮注册新用户且不回收数据 |
| Q-12 | `wisebase-web/src/api/teach.ts:70-76`、`kb.ts:45` | `getLessonSections/reportProgress/updateKb` 未被引用 |
| Q-13 | `ChatView.vue:166,169` | `v-for :key="i"`；`MsgBubble` 上监听未 emit 的 `@feedback` |
| Q-14 | `vite.config.ts:21-26` | 代理地址硬编码，建议改环境变量 |

---

## 六、复核说明

以下结论由本次审查逐行复核确认（✅）；其余条目来自模块通读，建议修复前再定位一次：

- ✅ P0-1 / P0-2：`01_schema.sql` 尾部无 teach 表且含 `kb_type`；`03_migration_teach.sql:20` 重复 ALTER；compose 挂载整个 `sql/`
- ✅ SEC-01：`InternalAuthFilter` 只判空、默认 Token 存在于 yml
- ✅ SEC-02：teach `strict-secret` 默认 false，且无 `application-prod.yml`
- ✅ SEC-03：`ReconcileService.java:95,242,248` 使用 `emptyWrapper()` / `listByPrefix("")`
- ✅ SEC-04：`AuthInterceptor` 多个 `return false` 分支未清理 `UserContext`
- ✅ SEC-05：`AgentChatService` `subscribe` 返回值未保存
- ✅ KB-01：`MilvusRepository.java:242` 为 `limit(16384)`
- ✅ TEACH-01：`TeachLessonMapper.java:13` 更新语句无 version 条件
- ✅ TEACH-02：重生成复制段落未复制 citations
- ✅ TEACH-03：`JobRetryService.java:59-85` 先投递后 `markRetry`
- ✅ CHAT-01 / CHAT-02：`chat.ts` 原始对象写入与切会话竞态
- ✅ WEB-01：阅读页卸载后在途请求会重新挂轮询
- ✅ OPS-01：README 指导执行 `01_schema.sql`，脚本含全表 DROP
- ✅ DB-03：`chat_session`/`chat_message` 无 `tenant_id`

---

## 七、修复路线图

### 第一批：上线阻断（必须）

1. 合并 teach 建表进 `01_schema.sql`，拆分 init/migration，修 compose 挂载（P0-1、P0-2）。
2. 内部 Token 与 JWT 默认值改为启动硬失败，prod 强制 `strict-secret`（SEC-01、SEC-02）。
3. 对账任务按租户收敛（SEC-03）。
4. `UserContext` 清理改为 Filter 统一处理，补 SSE 异步清理（SEC-04）。
5. 修复 teach 三个数据一致性问题：计数带 version、重试顺序与版本、单章重生成复制引用（TEACH-01/02/03）。
6. 修复前端流式渲染与阅读页轮询泄漏（CHAT-01、WEB-01）。

### 第二批：稳定性与成本（建议两周内）

1. 章节消费 CAS 抢占、取消联动 lesson、预算与并发限额真正生效（TEACH-04/05/06）。
2. Milvus 对账分页与去重（KB-01）。
3. Agent 流式可取消、MCP 凭据分离（SEC-05、SEC-06）。
4. 检索统一总超时、语义切片降级（KB-06、KB-02）。
5. LLM 超时/重试与 Prompt 隔离（TEACH-12、SEC-07、SEC-08）。

### 第三批：治理与技术债

1. 数据模型：逻辑删除唯一键、外键/对账、chat 租户字段（DB-01 ~ DB-04）。
2. 引入正式数据库迁移工具，消除多脚本漂移。
3. 前端按需引入、上传校验、上传独立超时（WEB-02、WEB-03）。
4. 补充单元测试与集成测试：当前仅有一个手工评测器，核心状态机与引用溯源没有自动化覆盖。
5. 依赖升级与版本锁定（Q-06 ~ Q-09）。

---

## 八、值得保留的设计

1. **租户隔离主链路收敛**：kb 的 `requireReadable/requireManageable`、teach 的 `requireOwned` 均在 SQL 中同时带 `tenant_id + user_id`，越权统一按不存在处理。
2. **MQ 可靠性**：kb 侧手动 ACK + TTL 重试队列 + DLX + Publisher Confirm/Return 补偿，配合 CAS 状态机；teach 使用 `publishAfterCommit` 避免消费者读到未提交数据。
3. **配额原子性**：chat/agent 用单条条件 UPDATE 预留、事后补差，避免 check-then-act 竞态。
4. **引用链路设计**：`teach_source` 租户级共享 + `teach_goal_source` 归属 + `teach_lesson_citation` 明细，配合正文 `[Sn]` 角标，前后端事件委托与 `sourceId` 聚合的思路合理。
5. **基础 XSS 防护**：Markdown 渲染 `html:false`，后端 flexmark + Jsoup 白名单，引用角标只插入数字 ID。
6. **配置分层意识**：多数服务已提供 `application-prod.yml` 收敛日志与 actuator，只差 teach 补齐与默认口令收口。

---

*本报告为静态审查结果，未覆盖运行时渗透、压测、依赖漏洞库比对与真实 LLM 输出质量评估。*
