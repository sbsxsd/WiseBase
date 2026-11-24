# ============================================================
# W9 MCP Server 自测脚本（② 知识库封装 MCP Server + ③ MCP 客户端联调）
# 用法: powershell -File scripts\w9-mcp-test.ps1 -McpToken <JWT> [-KbId 19]  (需 UTF-8 BOM, PS 5.1+)
# 前置: auth(8081) / kb(8082) / agent(8084) 已启动,
#       agent 启动注入 --wisebase.agent.mcp.client-token=<令牌> --wisebase.agent.mcp.kb-token=<JWT>
#       （或旧版共用 --wisebase.agent.mcp.token=<JWT>，SEC-06 分离后兼容回退）,
#       Node/npx 可用（MCP Inspector 经 npx 拉起）
# 说明: MCP 端点入站鉴权（S4 加固 + SEC-06 凭据分离）：/sse 与 /mcp/message 须携带
#       Authorization: Bearer <client-token> 头; 出站访问 kb 由 agent 服务端用 kb-token
#       完成，与入站令牌分离（客户端令牌无法直连 kb）。
#       -KbId 传 kb-token 所属用户可访问的知识库 ID 时额外验证检索命中
# ============================================================
param(
    [string]$McpToken = '',
    [long]$KbId = 0
)
$ErrorActionPreference = 'Continue'
$Agent = 'http://localhost:8084'
$pass  = 0; $fail = 0

if (-not $McpToken) {
    Write-Host "[错误] 缺少 -McpToken 参数（与 agent 启动注入的 --wisebase.agent.mcp.client-token 一致）" -ForegroundColor Red
    exit 1
}

function Check($name, $actual, $expect) {
    if ($actual -eq $expect) { $script:pass++; Write-Host "  [PASS] $name" }
    else { $script:fail++; Write-Host "  [FAIL] $name (期望 $expect, 实际 $actual)" -ForegroundColor Red }
}

# MCP Inspector CLI：经 SSE 传输与 agent 内嵌 MCP Server 通信（stderr 丢弃避免 npx 下载进度污染）
function Mcp($method, $toolName, $toolArgs) {
    $cli = @('-y', '@modelcontextprotocol/inspector', '--cli', "$Agent/sse",
        '--transport', 'sse', '--method', $method,
        '--header', "Authorization: Bearer $McpToken")
    if ($toolName) { $cli += @('--tool-name', $toolName) }
    foreach ($a in $toolArgs) { $cli += @('--tool-arg', $a) }
    $out = & npx @cli 2>$null
    return (($out -join "`n") | ConvertFrom-Json)
}

Write-Host "===== W9 MCP Server 自测 ====="

# ---- T-1 MCP 入站鉴权（S4 加固回归）：无令牌/错令牌一律 401 ----
Write-Host "[T-1] MCP 入站鉴权"
$noToken = (& curl.exe -s -o NUL -w '%{http_code}' -m 3 "$Agent/sse")
$badToken = (& curl.exe -s -o NUL -w '%{http_code}' -m 3 -H 'Authorization: Bearer wrong-token' "$Agent/sse")
$noParamToken = (& curl.exe -s -o NUL -w '%{http_code}' -m 3 "$Agent/sse?token=$McpToken")
Check "T-1 无令牌访问 /sse (401)"        $noToken 401
Check "T-1 错误令牌访问 /sse (401)"      $badToken 401
Check "T-1 ?token= URL 参数不再放行 (401)" $noParamToken 401

# ---- T0 健康检查 ----
Write-Host "[T0] agent 服务健康"
try { $ping = Invoke-RestMethod -Uri "$Agent/api/agent/ping" -TimeoutSec 5; $pingOk = ($ping.code -eq 200) } catch { $pingOk = $false }
Check "T0 ping 可达(200)" $pingOk $true

# ---- T1 MCP initialize 握手 ----
Write-Host "[T1] MCP initialize"
$init = Mcp 'initialize' $null $null
Check "T1 服务器名" $init.serverInfo.name 'wisebase-kb-mcp'
Check "T1 instructions 非空" ([bool]$init.instructions) $true

# ---- T2 tools/list 双工具 ----
Write-Host "[T2] tools/list"
$tools = Mcp 'tools/list' $null $null
$names = @($tools.tools | ForEach-Object { $_.name })
Check "T2 包含 kb_list"   ($names -contains 'kb_list')   $true
Check "T2 包含 kb_search" ($names -contains 'kb_search') $true

# ---- T3 kb_list 调用 ----
Write-Host "[T3] tools/call kb_list"
$list = Mcp 'tools/call' 'kb_list' @()
Check "T3 isError=false" $list.isError $false
Check "T3 返回知识库列表文本" ([bool]$list.content[0].text) $true

# ---- T4 kb_search 非法 kbId：业务错误文本透传（isError=false, 符合 MCP 工具错误惯例）----
Write-Host "[T4] kb_search 非法 kbId=999999"
$bad = Mcp 'tools/call' 'kb_search' @('kbId=999999', 'query=test')
Check "T4 isError=false" $bad.isError $false
$badText = $bad.content[0].text
Check "T4 返回知识库不存在" ($badText -like '*1101*' -or $badText -like '*不存在*') $true

# ---- T5 kb_search 真实检索（需 -KbId）----
if ($KbId -gt 0) {
    Write-Host "[T5] kb_search kbId=$KbId"
    $sr = Mcp 'tools/call' 'kb_search' @("kbId=$KbId", 'query=WiseBase 切片测试文档 混合检索')
    Check "T5 isError=false" $sr.isError $false
    Check "T5 命中切片" ($sr.content[0].text -like '*检索到*') $true
} else {
    Write-Host "[T5] 跳过（未传 -KbId，可传服务 token 用户的知识库 ID 验证真实检索）"
}

Write-Host "===== 结果: $pass 通过, $fail 失败 ====="
if ($fail -gt 0) { exit 1 }
