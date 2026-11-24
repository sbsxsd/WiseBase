# Claude 桌面端接入 WiseBase MCP Server 配置指南

> WiseBase 将知识库检索能力（kb_list / kb_search 两个 MCP Tool）以 MCP 协议暴露在 agent 服务（8084）上，
> Claude 桌面端经 mcp-remote 桥接即可用自然语言查询你的知识库。

## 1. 架构与鉴权

```
Claude Desktop ──(stdio)──> mcp-remote ──(SSE)──> agent:8084 /sse
                                    │                │ MbClient (HTTP + JWT)
                                    │                ▼
                                    └────────────> kb:8082 混合检索 + 精排
```

- MCP 端点：`http://localhost:8084/sse`（连接）+ `/mcp/message`（消息回传），传输为 SSE（WebMVC）
- 鉴权模型（S4 安全加固 + SEC-06 凭据分离后**入站/出站两把独立令牌**）：
  - **入站**：`/sse`、`/mcp/message` 由 `McpAuthFilter` 校验客户端请求头
    `Authorization: Bearer <client-token>`（`WISEBASE_MCP_CLIENT_TOKEN`，静态令牌）——
    mcp-remote 的 `--header` 会透传到两个端点，因此第 3 节配置天然满足；
    无令牌/错令牌一律 401，`?token=` URL 传参不放行；agent 启动未注入令牌时拒绝所有入站请求（fail closed）
  - **出站**：工具使用 agent 服务端注入的用户 JWT（`--wisebase.agent.mcp.kb-token=<JWT>`，
    即 `WISEBASE_MCP_KB_TOKEN`）访问 kb 服务，只能查询该 token 所属用户的知识库——
    kb-token 只保存在服务端、不下发给 MCP 客户端：客户端令牌只能连上 MCP，
    拿着它无法直连 kb 越权读取数据
  - **兼容回退**：只配置旧版 `WISEBASE_MCP_TOKEN` 时入站/出站共用同一把（旧行为）；
    新部署建议两把分离
- kb-token 即 WiseBase 平台登录凭证（auth 服务签发的 JWT，默认 12 小时有效）

## 2. 前置条件

1. Node.js ≥ 18（`npx` 可用，mcp-remote 经 npx 拉起）
2. WiseBase 服务已启动，且 **agent 启动时注入了入站令牌与出站 JWT**：

```powershell
# 先登录/注册拿到 JWT（以下示例从注册响应取 token）
java -jar wisebase-agent\target\wisebase-agent-1.0.0-SNAPSHOT.jar `
  --wisebase.agent.mcp.client-token=<给 MCP 客户端用的静态令牌，自定义字符串> `
  --wisebase.agent.mcp.kb-token=<你的JWT>
```

## 3. Claude Desktop 配置

编辑配置文件（不存在则创建）：
`%APPDATA%\Claude\claude_desktop_config.json`

```json
{
  "mcpServers": {
    "wisebase-kb": {
      "command": "npx",
      "args": [
        "-y",
        "mcp-remote",
        "http://localhost:8084/sse",
        "--header",
        "Authorization: Bearer <把这里替换为 agent 注入的 client-token>"
      ]
    }
  }
}
```

保存后完全退出并重启 Claude Desktop（系统托盘图标也要退出）。

## 4. 验证

1. 重启后输入框右下角出现 **锤子/工具图标**，点开能看到 `wisebase-kb` 下的 `kb_list`、`kb_search` 两个工具
2. 对话测试：

```text
我有哪几个知识库？
→ Claude 调用 kb_list，列出你的知识库（含 ID 与文档数）

在 MCP-Test-KB 知识库里，混合检索是怎么实现的？
→ Claude 先 kb_list 拿到 ID，再 kb_search 检索，引用切片原文作答
```

## 5. 常见问题

| 现象 | 处理 |
|---|---|
| 工具图标不出现 | `npx -y mcp-remote http://localhost:8084/sse --header "Authorization: Bearer <client-token>"` 单独跑一次看报错；确认 8084 在监听、请求头已带（S4 加固后无头直接 401） |
| 连接 /sse 返回 401 | 客户端缺 `Authorization: Bearer <client-token>` 头（`--header` 未配或令牌不一致）；注意 `?token=` URL 传参已不放行 |
| 调用返回「未配置入站访问令牌」 | agent 启动未注入 `--wisebase.agent.mcp.client-token`（此时所有入站请求都被 401 拒绝），重启 agent 带上该参数 |
| 调用返回「未配置 kb 访问令牌」 | agent 启动未注入 `--wisebase.agent.mcp.kb-token`（工具能列出 schema 但无法查 kb），重启 agent 带上该参数 |
| 调用返回「知识库不存在（code=1101）」 | kb-token 所属用户无该库（用户隔离生效），确认用同一用户登录平台操作 |
| 突然全部失败 | kb-token 过期（JWT 默认 12h），重新登录拿 token 并重启 agent + 更新配置文件 |
| 协议层想脱离 Claude 单测 | `npx @modelcontextprotocol/inspector --cli http://localhost:8084/sse --transport sse --header "Authorization: Bearer <client-token>" --method tools/list`，或跑 `scripts\w9-mcp-test.ps1 -McpToken <client-token>` |

## 6. 与 Function Calling 链路的关系

同一 agent 服务内两条独立链路，互不干扰：

| | Function Calling（W9①） | MCP Server（W9②③） |
|---|---|---|
| 工具集 | date_time / kb_stats / kb_search / web_search | kb_list / kb_search |
| 调用方 | WiseBase 自身问答（chat → agent SSE） | 外部 MCP 客户端（Claude 桌面端等） |
| 鉴权 | 用户 JWT 随请求透传（请求线程捕获） | agent 启动注入的静态 token |
| 工具实例 | 每请求 new（含 ToolNotifier 轨迹事件） | Spring 单例 |
