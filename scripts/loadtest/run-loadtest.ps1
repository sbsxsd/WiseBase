# 压测入口：串行执行读链路 / 上传管道 / RAG 问答三个场景，结果落到 docs/perf
#
# 用法：
#   powershell -ExecutionPolicy Bypass -File scripts\loadtest\run-loadtest.ps1                 # 全部场景
#   powershell -ExecutionPolicy Bypass -File scripts\loadtest\run-loadtest.ps1 -Scenario read   # 只跑读链路
#   ... -Vus 50 -Hold 120s                                                                     # 覆盖并发与时长
param(
    [ValidateSet('all', 'read', 'chat', 'ingest')]
    [string]$Scenario = 'all',
    [string]$BaseUrl = 'http://localhost:8080',
    [int]$Vus = 20,
    [string]$Hold = '60s',
    [string]$Ramp = '30s',
    [string]$OutDir = 'docs\perf'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Set-Location $root
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

if (-not (Get-Command k6 -ErrorAction SilentlyContinue)) {
    throw '未找到 k6，请先安装（https://k6.io/docs/get-started/installation/）'
}

# 前置检查：网关与目标服务必须已启动
$health = try {
    (Invoke-WebRequest -Uri "$BaseUrl/actuator/health" -TimeoutSec 5 -UseBasicParsing).StatusCode
} catch { 0 }
if ($health -eq 0) {
    $health = try {
        (Invoke-WebRequest -Uri "$BaseUrl/api/kb/ping" -TimeoutSec 5 -UseBasicParsing).StatusCode
    } catch { 0 }
}
if ($health -eq 0) {
    throw "网关不可用（$BaseUrl），请先启动全部服务"
}

$env:BASE_URL = $BaseUrl
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'

function Invoke-Scenario {
    param([string]$Name, [string]$Script, [string]$ExtraArgs = '')

    Write-Host "==== 压测场景：$Name ====" -ForegroundColor Cyan
    $summary = Join-Path $OutDir "$Name-$stamp.json"
    $k6Args = @('run', $Script, '--summary-export', $summary, '--summary-trend-stats', 'avg,p(50),p(95),p(99),max')
    if ($ExtraArgs) { $k6Args += $ExtraArgs.Split(' ') }

    & k6 @k6Args
    if ($LASTEXITCODE -ne 0) {
        throw "场景 $Name 未通过阈值检查（exit=$LASTEXITCODE），详见 $summary"
    }
    Write-Host "场景 $Name 完成，摘要：$summary`n" -ForegroundColor Green
}

switch ($Scenario) {
    'read'   { Invoke-Scenario 'read' 'scripts/loadtest/k6-read.js' "--env VUS=$Vus --env HOLD=$Hold --env RAMP=$Ramp" }
    'chat'   { Invoke-Scenario 'chat' 'scripts/loadtest/k6-chat.js' "--env VUS=$Vus --env HOLD=$Hold" }
    'ingest' { Invoke-Scenario 'ingest' 'scripts/loadtest/k6-ingest.js' "--env VUS=$Vus --env ITER=3" }
    'all' {
        Invoke-Scenario 'read' 'scripts/loadtest/k6-read.js' "--env VUS=$Vus --env HOLD=$Hold --env RAMP=$Ramp"
        Invoke-Scenario 'ingest' 'scripts/loadtest/k6-ingest.js' "--env VUS=2 --env ITER=3"
        Invoke-Scenario 'chat' 'scripts/loadtest/k6-chat.js' "--env VUS=2 --env HOLD=60s"
    }
}

Write-Host '全部场景执行完毕，结果目录：' (Resolve-Path $OutDir) -ForegroundColor Green
