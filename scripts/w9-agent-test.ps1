# ============================================================
# W9 agent 服务 Function Calling 四工具自测脚本
# 用法: powershell -File scripts\w9-agent-test.ps1   (需 UTF-8 BOM, PS 5.1)
# 前置: auth(8081) / kb(8082) / agent(8084) 已启动, 中间件已就绪
# ============================================================
$ErrorActionPreference = 'Continue'
$Agent = 'http://localhost:8084'
$KbBase = 'http://localhost:8082'   # 注意: PS 变量不区分大小写, 不能再用 $Kb/$kb 撞名
$Auth  = 'http://localhost:8081'
$pass  = 0; $fail = 0

function Check($name, $actual, $expect) {
    if ($actual -eq $expect) { $script:pass++; Write-Host "  [PASS] $name" }
    else { $script:fail++; Write-Host "  [FAIL] $name (期望 $expect, 实际 $actual)" -ForegroundColor Red }
}

function PostJson($url, $json, $token) {
    $b = [System.Text.Encoding]::UTF8.GetBytes($json)
    $h = @{}
    if ($token) { $h['Authorization'] = "Bearer $token" }
    try { Invoke-RestMethod -Uri $url -Method Post -ContentType "application/json; charset=utf-8" -Body $b -Headers $h }
    catch { Write-Host "  POST $url 异常: $($_.Exception.Message)" -ForegroundColor Yellow; $null }
}

function GetApi($url, $token) {
    $h = @{}
    if ($token) { $h['Authorization'] = "Bearer $token" }
    try { Invoke-RestMethod -Uri $url -Method Get -Headers $h }
    catch { $null }
}

# SSE 调用 agent 问答：请求体写 UTF-8 无 BOM 文件走 --data-binary（PS 5.1 中文 JSON 教训）
function Invoke-AgentSse($json, $token) {
    $p = Join-Path $env:TEMP 'w9-agent-body.json'
    [IO.File]::WriteAllText($p, $json, (New-Object Text.UTF8Encoding($false)))
    $out = curl.exe -s -N --max-time 150 -X POST "$Agent/api/agent/chat" `
        -H "Authorization: Bearer $token" -H "Content-Type: application/json" --data-binary "@$p"
    return ($out -join "`n")
}

# SSE 事件名序列 + tool 调用名集合
function EventNames($sse) { [regex]::Matches($sse, '(?m)^event:\s*(\w+)') | ForEach-Object { $_.Groups[1].Value } }
function ToolNames($sse)  { [regex]::Matches($sse, '"name":"(\w+)"')     | ForEach-Object { $_.Groups[1].Value } }

Write-Host "===== W9 agent Function Calling 自测 ====="

# ---- T0 健康 ----
Write-Host "[T0] 健康检查"
$ping = GetApi "$Agent/api/agent/ping" $null
Check "T0 ping 可达(200)" $ping.code 200

# ---- 准备: 注册用户 + 建库 + 上传文档等管道完成 ----
$ts = Get-Date -Format 'HHmmss'
$u  = "w9agent$ts"
$reg = PostJson "$Auth/api/auth/register" "{`"username`":`"$u`",`"password`":`"123456`",`"nickname`":`"W9自测`"}" $null
$token = $reg.data.token
Check "P0 注册并取得 token" ($null -ne $token) $true
if (-not $token) { Write-Host "无 token, 终止" -ForegroundColor Red; exit 1 }

$kbResp = PostJson "$KbBase/api/kb" "{`"name`":`"W9智能体测试库$ts`",`"description`":`"W9 Function Calling 自测`",`"visibility`":`"TENANT`"}" $token
$kbId = $kbResp.data.id
Check "P1 创建知识库" ($null -ne $kbId) $true

# 中文文件名过 curl -F 会编码失败（PS 5.1 GBK 控制台），先复制为 ASCII 名
Copy-Item 'd:\code\xu\testdata\切片测试.md' 'd:\code\xu\testdata\w9-test-doc.md' -Force
$up = curl.exe -s -X POST "$KbBase/api/kb/$kbId/documents" -H "Authorization: Bearer $token" -F 'file=@d:\code\xu\testdata\w9-test-doc.md' | ConvertFrom-Json
$docId = $up.data.id
Check "P2 上传测试文档" ($null -ne $docId) $true

$done = $false
for ($i = 0; $i -lt 24; $i++) {
    Start-Sleep -Seconds 5
    $docs = GetApi "$KbBase/api/kb/$kbId/documents?pageNum=1&pageSize=10" $token
    $d = $docs.data | Where-Object { $_.id -eq $docId } | Select-Object -First 1
    if ($d -and $d.status -eq 'COMPLETED') { $done = $true; break }
    if ($d -and $d.status -eq 'FAILED') { break }
}
Check "P3 文档管道完成(COMPLETED)" $done $true
if (-not $done) { Write-Host "管道未完成, T4 检索用例将失败" -ForegroundColor Yellow }

# ---- T1 纯聊天: 不应调工具 ----
Write-Host "[T1] 纯聊天（期望零工具调用）"
$sse = Invoke-AgentSse '{"question":"你好！请用一句话介绍你自己。"}' $token
$ev = EventNames $sse
Check "T1 start 事件存在" ($ev -contains 'start') $true
Check "T1 delta 事件存在" ($ev -contains 'delta') $true
Check "T1 done 事件存在"  ($ev -contains 'done')  $true
Check "T1 无 tool 事件"   ($ev -notcontains 'tool') $true

# ---- T2 date_time ----
Write-Host "[T2] date_time 工具"
$sse = Invoke-AgentSse '{"question":"现在几点了？今天是星期几？"}' $token
$ev = EventNames $sse; $tn = ToolNames $sse
Check "T2 调用了 date_time" ($tn -contains 'date_time') $true
Check "T2 done 事件存在"   ($ev -contains 'done') $true

# ---- T3 kb_stats: 模型自主列库 ----
Write-Host "[T3] kb_stats 工具（自主决策列库）"
$sse = Invoke-AgentSse '{"question":"我有哪几个知识库？分别有多少文档？"}' $token
$ev = EventNames $sse; $tn = ToolNames $sse
Check "T3 调用了 kb_stats" ($tn -contains 'kb_stats') $true
Check "T3 done 事件存在"   ($ev -contains 'done') $true

# ---- T4 kb_search: 指定 kbId 检索知识库内容 ----
Write-Host "[T4] kb_search 工具（指定 kbId 检索）"
$body = '{"question":"这个知识库里讲了什么内容？请概述。","kbId":' + $kbId + '}'
$sse = Invoke-AgentSse $body $token
$ev = EventNames $sse; $tn = ToolNames $sse
Check "T4 调用了 kb_search" ($tn -contains 'kb_search') $true
Check "T4 done 事件存在"    ($ev -contains 'done') $true

# ---- T5 web_search 降级: 未配 TAVILY_API_KEY 应优雅降级 ----
Write-Host "[T5] web_search 工具（未配 Key 应降级说明）"
$sse = Invoke-AgentSse '{"question":"帮我联网搜索一下最近的人工智能新闻。"}' $token
$ev = EventNames $sse; $tn = ToolNames $sse
Check "T5 调用了 web_search" ($tn -contains 'web_search') $true
Check "T5 done 事件存在"     ($ev -contains 'done') $true

# ---- T6 鉴权: 无 token 应 401 ----
Write-Host "[T6] 鉴权拦截（无 token）"
[IO.File]::WriteAllText((Join-Path $env:TEMP 'w9-agent-body.json'), '{"question":"hi"}', (New-Object Text.UTF8Encoding($false)))
$code = curl.exe -s -o NUL -w "%{http_code}" --max-time 20 -X POST "$Agent/api/agent/chat" -H "Content-Type: application/json" --data-binary "@$(Join-Path $env:TEMP 'w9-agent-body.json')"
Check "T6 无 token 返回 401" $code "401"

Write-Host "===== 结果: PASS=$pass FAIL=$fail ====="
if ($fail -eq 0) { exit 0 } else { exit 1 }

