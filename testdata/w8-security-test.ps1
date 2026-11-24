# WiseBase W8 越权与安全专项测试（#24）
# 用法：powershell -ExecutionPolicy Bypass -File d:\code\xu\WiseBase\testdata\w8-security-test.ps1
# 说明：需先 mvn clean install -DskipTests 构建 jar；建议用 PowerShell 7 运行（中文输出更稳）。
# 覆盖：同租户 owner 隔离、visibility(TENANT)、检索/文档越权、RBAC、存储配额、跨租户、注册入租户越权(#22)、
#       S4 加固回归：MCP 端点入站鉴权、?token= URL 传参移除(#39)、agent Token 配额拦截。
$ErrorActionPreference = 'Continue'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$Root  = 'd:\code\xu\WiseBase'
$Data  = "$Root\testdata"
$Mysql = 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe'

$script:pass = 0
$script:fail = 0

function Check($name, $actual, $expected) {
    if ("$actual" -eq "$expected") { $script:pass++; Write-Host "  [OK]   $name -> $actual" }
    else { $script:fail++; Write-Host "  [FAIL] $name -> 实际=$actual 期望=$expected" }
}

function Stop-Services {
    Get-CimInstance Win32_Process -Filter "Name='java.exe'" |
        Where-Object { $_.CommandLine -like '*wisebase-*' } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
}

function PostJson($url, $json, $token) {
    $b = [System.Text.Encoding]::UTF8.GetBytes($json)
    $h = @{}
    if ($token) { $h['Authorization'] = "Bearer $token" }
    try { Invoke-RestMethod -Uri $url -Method Post -ContentType "application/json; charset=utf-8" -Body $b -Headers $h }
    catch { return @{ code = 'EXCEPTION'; message = $_.Exception.Message } }
}

function PutJson($url, $json, $token) {
    $b = [System.Text.Encoding]::UTF8.GetBytes($json)
    $h = @{}
    if ($token) { $h['Authorization'] = "Bearer $token" }
    try { Invoke-RestMethod -Uri $url -Method Put -ContentType "application/json; charset=utf-8" -Body $b -Headers $h }
    catch { return @{ code = 'EXCEPTION'; message = $_.Exception.Message } }
}

function GetApi($url, $token) {
    $h = @{}
    if ($token) { $h['Authorization'] = "Bearer $token" }
    try { Invoke-RestMethod -Uri $url -Method Get -Headers $h }
    catch { return @{ code = 'EXCEPTION'; message = $_.Exception.Message } }
}

function DelApi($url, $token) {
    $h = @{}
    if ($token) { $h['Authorization'] = "Bearer $token" }
    try { Invoke-RestMethod -Uri $url -Method Delete -Headers $h }
    catch { return @{ code = 'EXCEPTION'; message = $_.Exception.Message } }
}

function Upload($url, $file, $token) {
    $r = curl.exe -s -X POST $url -H "Authorization: Bearer $token" -F "file=@$file"
    return ($r | ConvertFrom-Json)
}

# 返回 HTTP 状态码（用于 401/403 这类既看 HTTP 又看业务码的场景）
function HttpCode($url, $method, $token) {
    $curlArgs = @('-s', '-o', 'NUL', '-w', '%{http_code}', '-X', $method, $url)
    if ($token) { $curlArgs += @('-H', "Authorization: Bearer $token") }
    return (& curl.exe @curlArgs)
}

Write-Host "`n=========== 准备环境 ===========" -ForegroundColor Cyan
Stop-Services
$stamp = Get-Date -Format 'HHmmss'
# 清理可能残留的测试账号
& $Mysql -uroot -p123456 -e "use wisebase; delete from user where username like 'w8a%' or username like 'w8b%' or username like 'w8c%'; delete from tenant where name like 'W8隔离租户%';" 2>$null

Start-Process java -ArgumentList '-jar', "$Root\wisebase-auth\target\wisebase-auth-1.0.0-SNAPSHOT.jar" `
    -RedirectStandardOutput "$Root\logs\auth.w8.log" -RedirectStandardError "$Root\logs\auth.w8.err" -WindowStyle Hidden
Start-Process java -ArgumentList '-jar', "$Root\wisebase-kb\target\wisebase-kb-1.0.0-SNAPSHOT.jar" `
    -RedirectStandardOutput "$Root\logs\kb.w8.log" -RedirectStandardError "$Root\logs\kb.w8.err" -WindowStyle Hidden

$ready = $false
for ($i = 1; $i -le 40; $i++) {
    Start-Sleep -Seconds 3
    $a = Test-NetConnection 127.0.0.1 -Port 8081 -InformationLevel Quiet -WarningAction SilentlyContinue
    $k = Test-NetConnection 127.0.0.1 -Port 8082 -InformationLevel Quiet -WarningAction SilentlyContinue
    if ($a -and $k) { Write-Host "  auth/kb 就绪（$($i * 3)s）"; $ready = $true; break }
}
if (-not $ready) { Write-Host "  服务启动失败" -ForegroundColor Red; Stop-Services; exit 1 }

Write-Host "`n=========== 一、同租户双账号（owner 隔离前置） ===========" -ForegroundColor Cyan
# 不传 tenantName -> 均进入默认租户 1，用于验证同租户内的 owner 维度隔离
$uA = "w8a$stamp"; $uB = "w8b$stamp"
$regA = PostJson "http://localhost:8081/api/auth/register" "{`"username`":`"$uA`",`"password`":`"W8Test2026Pass`",`"nickname`":`"W8用户A`"}" $null
$regB = PostJson "http://localhost:8081/api/auth/register" "{`"username`":`"$uB`",`"password`":`"W8Test2026Pass`",`"nickname`":`"W8用户B`"}" $null
Check "注册用户A" $regA.code 200
Check "注册用户B" $regB.code 200
$tokenA = $regA.data.token; $tokenB = $regB.data.token
Check "A/B 同租户" (@($regA.data.tenantId -eq $regB.data.tenantId)[0]) 'True'

Write-Host "`n=========== 二、PRIVATE 知识库 owner 隔离 ===========" -ForegroundColor Cyan
$kbA = PostJson "http://localhost:8082/api/kb" '{"name":"W8私有库A","description":"PRIVATE","visibility":"PRIVATE"}' $tokenA
Check "A 创建 PRIVATE 库" $kbA.code 200
$kbAId = $kbA.data.id
Check "  A 自己可见" (GetApi "http://localhost:8082/api/kb/$kbAId" $tokenA).code 200
Check "  B 读 A 私有库（应 1101）" (GetApi "http://localhost:8082/api/kb/$kbAId" $tokenB).code 1101
Check "  B 改 A 私有库（应 1101）" (PutJson "http://localhost:8082/api/kb/$kbAId" '{"name":"篡改"}' $tokenB).code 1101
Check "  B 删 A 私有库（应 1101）" (DelApi "http://localhost:8082/api/kb/$kbAId" $tokenB).code 1101
Check "  B 检索 A 私有库（应 1101）" (PostJson "http://localhost:8082/api/search" "{`"kbId`":$kbAId,`"query`":`"测试`"}" $tokenB).code 1101
$listB = GetApi "http://localhost:8082/api/kb?pageNum=1&pageSize=100" $tokenB
$bSeesPriv = @(@($listB.data) | Where-Object { $_.id -eq $kbAId }).Count
Check "  B 列表不含 A 私有库" $bSeesPriv 0

Write-Host "`n=========== 三、TENANT 共享库：可读不可改删 ===========" -ForegroundColor Cyan
$kbT = PostJson "http://localhost:8082/api/kb" '{"name":"W8共享库T","description":"TENANT","visibility":"TENANT"}' $tokenA
Check "A 创建 TENANT 库" $kbT.code 200
$kbTId = $kbT.data.id
Check "  B 可读（200）" (GetApi "http://localhost:8082/api/kb/$kbTId" $tokenB).code 200
Check "  B 改（应 1101，非 owner 非 ADMIN）" (PutJson "http://localhost:8082/api/kb/$kbTId" '{"name":"篡改T"}' $tokenB).code 1101
Check "  B 删（应 1101）" (DelApi "http://localhost:8082/api/kb/$kbTId" $tokenB).code 1101
$listB2 = GetApi "http://localhost:8082/api/kb?pageNum=1&pageSize=100" $tokenB
$bSeesShared = @(@($listB2.data) | Where-Object { $_.id -eq $kbTId }).Count
Check "  B 列表含 A 共享库" $bSeesShared 1

Write-Host "`n=========== 四、文档越权 ===========" -ForegroundColor Cyan
$dr = Upload "http://localhost:8082/api/kb/$kbAId/documents" "$Data\切片测试.md" $tokenA
Check "A 上传文档到私有库" $dr.code 200
$docId = $dr.data.id
Check "  B 上传到 A 私有库（应 1101）" (Upload "http://localhost:8082/api/kb/$kbAId/documents" "$Data\切片测试.md" $tokenB).code 1101
# 同租户下 requireOwned 仅校验 tenant_id 会通过，随后由 kb 的 requireReadable/requireManageable
# 按 PRIVATE+owner 拦截，故返回 1101（而非文档级 1111）——同样不泄露存在性，安全上已被拦住
Check "  B 读 A 文档切片（应 1101）" (GetApi "http://localhost:8082/api/documents/$docId/chunks" $tokenB).code 1101
Check "  B 删 A 文档（应 1101）" (DelApi "http://localhost:8082/api/documents/$docId" $tokenB).code 1101

Write-Host "`n=========== 五、RBAC：对账接口仅 ADMIN ===========" -ForegroundColor Cyan
$rcUser = HttpCode "http://localhost:8082/api/kb/reconcile/run" "POST" $tokenB
Check "普通用户调对账接口（HTTP 应 401）" $rcUser 401
$rcBody = (curl.exe -s -X POST "http://localhost:8082/api/kb/reconcile/run" -H "Authorization: Bearer $tokenB" | ConvertFrom-Json)
Check "  业务码应 403" $rcBody.code 403
# 直接提权用户B 为 ADMIN 后重试（模拟管理员）
& $Mysql -uroot -p123456 -e "use wisebase; update user set role='ADMIN' where username='$uB';" 2>$null
$adminLogin = PostJson "http://localhost:8081/api/auth/login" "{`"username`":`"$uB`",`"password`":`"W8Test2026Pass`"}" $null
$adminToken = $adminLogin.data.token
$rcAdmin = HttpCode "http://localhost:8082/api/kb/reconcile/run" "POST" $adminToken
Check "ADMIN 调对账接口（HTTP 应 200）" $rcAdmin 200
& $Mysql -uroot -p123456 -e "use wisebase; update user set role='USER' where username='$uB';" 2>$null

Write-Host "`n=========== 六、存储配额拦截 ===========" -ForegroundColor Cyan
$tenantA = $regA.data.tenantId
$origQuota = (& $Mysql -uroot -p123456 -N -e "use wisebase; select quota_storage from tenant where id=$tenantA;" 2>$null)
& $Mysql -uroot -p123456 -e "use wisebase; update tenant set quota_storage=10 where id=$tenantA;" 2>$null
$quotaUp = Upload "http://localhost:8082/api/kb/$kbAId/documents" "$Data\切片测试.md" $tokenA
Check "超配额上传（应 1012）" $quotaUp.code 1012
& $Mysql -uroot -p123456 -e "use wisebase; update tenant set quota_storage=$origQuota where id=$tenantA;" 2>$null

Write-Host "`n=========== 七、跨租户隔离 ===========" -ForegroundColor Cyan
$uC = "w8c$stamp"
$regC = PostJson "http://localhost:8081/api/auth/register" "{`"username`":`"$uC`",`"password`":`"W8Test2026Pass`",`"nickname`":`"W8用户C`",`"tenantName`":`"W8隔离租户$stamp`"}" $null
Check "注册新租户用户C" $regC.code 200
$tokenC = $regC.data.token
Check "  C 与 A 不同租户" (@($regC.data.tenantId -ne $regA.data.tenantId)[0]) 'True'
Check "  C 读 A 私有库（应 1101）" (GetApi "http://localhost:8082/api/kb/$kbAId" $tokenC).code 1101
Check "  C 读 A 共享库（跨租户，应 1101）" (GetApi "http://localhost:8082/api/kb/$kbTId" $tokenC).code 1101
Check "  C 检索 A 共享库（应 1101）" (PostJson "http://localhost:8082/api/search" "{`"kbId`":$kbTId,`"query`":`"测试`"}" $tokenC).code 1101

Write-Host "`n=========== 八、注册不得加入已有租户（#22） ===========" -ForegroundColor Cyan
# 用已存在租户名再次注册，应被拒绝（1014），而非加入该租户
$joinTry = PostJson "http://localhost:8081/api/auth/register" "{`"username`":`"w8join$stamp`",`"password`":`"W8Test2026Pass`",`"nickname`":`"尝试加入`",`"tenantName`":`"W8隔离租户$stamp`"}" $null
Check "凭已有租户名注册（应 1014 拒绝）" $joinTry.code 1014

Write-Host "`n=========== 九、无 Token 访问 ===========" -ForegroundColor Cyan
Check "无 Token 访问受保护接口（HTTP 401）" (HttpCode "http://localhost:8082/api/kb/$kbAId" "GET" $null) 401

Write-Host "`n=========== 十、?token= URL 传参已移除（S4#39 回归） ===========" -ForegroundColor Cyan
# JWT 只认 Authorization 头，URL 参数中的有效 token 不得再放行（防进访问日志/Referer/代理日志）
$qryToken = (& curl.exe -s -o NUL -w '%{http_code}' "http://localhost:8082/api/kb/$kbAId?token=$tokenA")
Check "URL 传有效 token 不带头（HTTP 应 401）" $qryToken 401
Check "  对照：头传 token 正常（HTTP 200）" (HttpCode "http://localhost:8082/api/kb/$kbAId" "GET" $tokenA) 200

Write-Host "`n=========== 十一、MCP 端点入站鉴权（S4 回归） ===========" -ForegroundColor Cyan
# 启动 agent（注入 MCP 静态令牌 = tokenA），等待 8084 就绪
Start-Process java -ArgumentList '-jar', "$Root\wisebase-agent\target\wisebase-agent-1.0.0-SNAPSHOT.jar", "--wisebase.agent.mcp.token=$tokenA" `
    -RedirectStandardOutput "$Root\logs\agent.w8.log" -RedirectStandardError "$Root\logs\agent.w8.err" -WindowStyle Hidden
$agentReady = $false
for ($i = 1; $i -le 20; $i++) {
    Start-Sleep -Seconds 3
    if (Test-NetConnection 127.0.0.1 -Port 8084 -InformationLevel Quiet -WarningAction SilentlyContinue) { $agentReady = $true; break }
}
if ($agentReady) {
    Check "  /sse 无令牌（HTTP 401）"        (& curl.exe -s -o NUL -w '%{http_code}' -m 3 "http://localhost:8084/sse") 401
    Check "  /sse 错误令牌（HTTP 401）"      (& curl.exe -s -o NUL -w '%{http_code}' -m 3 -H "Authorization: Bearer wrong-token" "http://localhost:8084/sse") 401
    Check "  /sse ?token= 传参不放行（401）" (& curl.exe -s -o NUL -w '%{http_code}' -m 3 "http://localhost:8084/sse?token=$tokenA") 401
    Check "  /message 无令牌（HTTP 401）"    (& curl.exe -s -o NUL -w '%{http_code}' -m 3 -X POST "http://localhost:8084/mcp/message?sessionId=x") 401
    # 正确令牌：SSE 连接建立（响应头 200，-m 3 超时截断流）
    Check "  /sse 正确令牌（HTTP 200）"      (& curl.exe -s -o NUL -w '%{http_code}' -m 3 -H "Authorization: Bearer $tokenA" "http://localhost:8084/sse") 200
} else {
    Write-Host "  [FAIL] agent 启动失败，MCP 入站鉴权用例跳过" -ForegroundColor Red
    $script:fail++
}

Write-Host "`n=========== 十二、agent Token 配额拦截（S4 回归） ===========" -ForegroundColor Cyan
if ($agentReady) {
    $tenantA = $regA.data.tenantId
    $origTokenQuota = (& $Mysql -uroot -p123456 -N -e "use wisebase; select quota_token from tenant where id=$tenantA;" 2>$null)
    & $Mysql -uroot -p123456 -e "use wisebase; update tenant set quota_token=0 where id=$tenantA;" 2>$null
    # 配额拒绝发生在同步段（LLM 调用前），无需真实 AI Key 即可验证
    $bodyFile = Join-Path $env:TEMP 'w8-quota-body.json'
    [System.IO.File]::WriteAllText($bodyFile, '{"question":"配额拦截测试"}', (New-Object System.Text.UTF8Encoding($false)))
    $quotaBody = (& curl.exe -s -m 10 -X POST "http://localhost:8084/api/agent/chat" `
        -H "Authorization: Bearer $tokenA" -H "Content-Type: application/json; charset=utf-8" `
        --data-binary "@$bodyFile")
    $quotaResp = ($quotaBody | ConvertFrom-Json)
    Check "  配额用尽调 agent 问答（应 1013）" $quotaResp.code 1013
    & $Mysql -uroot -p123456 -e "use wisebase; update tenant set quota_token=$origTokenQuota where id=$tenantA;" 2>$null
} else {
    Write-Host "  [SKIP] agent 未就绪，跳过" -ForegroundColor Yellow
}

Write-Host "`n=========== 清理 ===========" -ForegroundColor Cyan
DelApi "http://localhost:8082/api/kb/$kbAId" $tokenA | Out-Null
DelApi "http://localhost:8082/api/kb/$kbTId" $tokenA | Out-Null
& $Mysql -uroot -p123456 -e "use wisebase; delete from user where username like 'w8a%' or username like 'w8b%' or username like 'w8c%' or username like 'w8join%'; delete from tenant where name like 'W8隔离租户%'; delete from knowledge_base where name like 'W8%';" 2>$null

Stop-Services
Write-Host "`n=========== 测试结束 ===========" -ForegroundColor Cyan
Write-Host "  通过 $script:pass 项，失败 $script:fail 项" -ForegroundColor $(if ($script:fail -eq 0) { 'Green' } else { 'Red' })
