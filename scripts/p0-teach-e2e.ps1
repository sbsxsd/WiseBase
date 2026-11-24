param(
    [int]$HealthTimeoutSec = 180,
    [int]$DocTimeoutSec = 300,
    [int]$OutlineTimeoutSec = 300,
    [int]$GenerateTimeoutSec = 900
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$Root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$LogDir = Join-Path $Root 'logs'
$InternalToken = if ($env:WISEBASE_INTERNAL_TOKEN) { $env:WISEBASE_INTERNAL_TOKEN } else { 'wisebase-dev-internal-token' }
$Java = (Get-Command java).Source
$Services = @()
$Script:AuthHeaders = @{}

function Step([string]$Message) {
    Write-Host ""
    Write-Host "=== $Message ===" -ForegroundColor Cyan
}

function Assert([bool]$Condition, [string]$Message) {
    if (-not $Condition) {
        throw "ASSERT FAILED: $Message"
    }
}

function Invoke-Api {
    param(
        [string]$Uri,
        [string]$Method = 'GET',
        [hashtable]$Headers = @{},
        $Body = $null
    )
    $invokeParams = @{
        Uri        = $Uri
        Method     = $Method
        Headers    = $Headers
        TimeoutSec = 120
    }
    if ($null -ne $Body) {
        $invokeParams.ContentType = 'application/json'
        $invokeParams.Body = ($Body | ConvertTo-Json -Depth 12 -Compress)
    }
    try {
        $resp = Invoke-RestMethod @invokeParams
    } catch {
        $detail = $_.Exception.Message
        if ($_.ErrorDetails -and $_.ErrorDetails.Message) {
            $detail = $detail + ' | ' + $_.ErrorDetails.Message
        }
        throw "API $Method $Uri failed: $detail"
    }
    if ($null -ne $resp -and $resp.PSObject.Properties.Name -contains 'code' -and $resp.code -ne 200) {
        throw "API $Method $Uri failed: code=$($resp.code) message=$($resp.message)"
    }
    return $resp.data
}

function Wait-Health {
    param([string]$Name, [int]$Port, $Process, [string]$ErrLog)
    $deadline = (Get-Date).AddSeconds($HealthTimeoutSec)
    while ((Get-Date) -lt $deadline) {
        if ($Process.HasExited) {
            $tail = if (Test-Path $ErrLog) { Get-Content $ErrLog -Tail 30 | Out-String } else { '' }
            throw "$Name exited early. stderr:`n$tail"
        }
        try {
            $health = Invoke-RestMethod -Uri "http://localhost:$Port/actuator/health" -TimeoutSec 3
            if ($health.status -eq 'UP') {
                Write-Host "  $Name health UP on $Port"
                return
            }
        } catch { }
        Start-Sleep -Seconds 2
    }
    throw "$Name did not become healthy on port $Port within ${HealthTimeoutSec}s"
}

function Wait-JobDone {
    param([long]$JobId, [int]$TimeoutSec, [string]$Label)
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    $last = $null
    while ((Get-Date) -lt $deadline) {
        $last = Invoke-Api "http://localhost:8085/api/teach/jobs/$JobId" 'GET' $Script:AuthHeaders
        if ($last.status -in @('DONE', 'PARTIAL')) {
            Write-Host "  ${Label} job $JobId -> $($last.status) (progress=$($last.progress)%)"
            return $last
        }
        if ($last.status -in @('FAILED', 'CANCELED')) {
            throw "$Label job $JobId ended with $($last.status): $($last.error)"
        }
        Start-Sleep -Seconds 3
    }
    throw "$Label job $JobId timeout. last=" + ($last | ConvertTo-Json -Depth 8 -Compress)
}

try {
    Step '0. Preconditions'
    New-Item -ItemType Directory -Force $LogDir | Out-Null
    foreach ($port in 8081, 8082, 8085) {
        $listener = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue |
            Select-Object -First 1
        if ($listener) {
            throw "Port $port is already in use (pid=$($listener.OwningProcess)); stop it before running E2E"
        }
    }
    $testDoc = Join-Path $Root 'testdata\w9-test-doc.md'
    Assert (Test-Path $testDoc) "test document not found: $testDoc"
    Write-Host "  Root=$Root"
    Write-Host "  InternalToken=$InternalToken"

    Step '1. Start auth / kb / teach'
    $serviceDefs = @(
        @{ Name = 'auth';  Jar = 'wisebase-auth\target\wisebase-auth-1.0.0-SNAPSHOT.jar';   Port = 8081; Out = 'p0-e2e-auth.out.log';  Err = 'p0-e2e-auth.err.log' },
        @{ Name = 'kb';    Jar = 'wisebase-kb\target\wisebase-kb-1.0.0-SNAPSHOT.jar';       Port = 8082; Out = 'p0-e2e-kb.out.log';    Err = 'p0-e2e-kb.err.log' },
        @{ Name = 'teach'; Jar = 'wisebase-teach\target\wisebase-teach-1.0.0-SNAPSHOT.jar'; Port = 8085; Out = 'p0-e2e-teach.out.log'; Err = 'p0-e2e-teach.err.log' }
    )
    foreach ($def in $serviceDefs) {
        $outLog = Join-Path $LogDir $def.Out
        $errLog = Join-Path $LogDir $def.Err
        $def.OutLog = $outLog
        $def.ErrLog = $errLog
        $def.Process = Start-Process -FilePath $Java `
            -ArgumentList '-jar', (Join-Path $Root $def.Jar) `
            -WorkingDirectory $Root `
            -RedirectStandardOutput $outLog `
            -RedirectStandardError $errLog `
            -WindowStyle Hidden -PassThru
        $Services += $def
        Write-Host "  started $($def.Name) pid=$($def.Process.Id)"
    }
    foreach ($def in $Services) {
        Wait-Health -Name $def.Name -Port $def.Port -Process $def.Process -ErrLog $def.ErrLog
    }
    Start-Sleep -Seconds 2

    Step '2. Register and login'
    $username = 'p0teach_' + (Get-Date -Format 'HHmmss')
    $registered = Invoke-Api 'http://localhost:8081/api/auth/register' 'POST' @{} @{
        username = $username
        password = 'p0TeachE2e2026'
        nickname = 'P0 E2E'
    }
    $token = $registered.token
    $tenantId = $registered.tenantId
    $userId = $registered.userId
    Assert (-not [string]::IsNullOrWhiteSpace($token)) 'token is empty'
    $Script:AuthHeaders = @{ Authorization = "Bearer $token" }
    Write-Host "  user=$username userId=$userId tenantId=$tenantId"

    Step '3. Create knowledge base and upload document'
    $kb = Invoke-Api 'http://localhost:8082/api/kb' 'POST' $Script:AuthHeaders @{
        name = "p0-teach-e2e-$username"
        description = 'P0 teaching E2E verification'
        visibility = 'PRIVATE'
    }
    $kbId = $kb.id
    Assert ($kbId -gt 0) 'kbId invalid'
    Write-Host "  kbId=$kbId"

    $uploadJson = & curl.exe -s -X POST `
        -H "Authorization: Bearer $token" `
        -F "file=@$testDoc;type=text/markdown" `
        "http://localhost:8082/api/kb/$kbId/documents"
    if ($LASTEXITCODE -ne 0) {
        throw "curl upload failed with exit code $LASTEXITCODE"
    }
    $upload = $uploadJson | ConvertFrom-Json
    Assert ($upload.code -eq 200) "upload failed: $uploadJson"
    $docId = $upload.data.id
    Write-Host "  docId=$docId"

    Step '4. Wait for document pipeline completion'
    $deadline = (Get-Date).AddSeconds($DocTimeoutSec)
    $doc = $null
    while ((Get-Date) -lt $deadline) {
        $docs = Invoke-Api "http://localhost:8082/api/kb/$kbId/documents?pageNum=1&pageSize=20" 'GET' $Script:AuthHeaders
        $doc = @($docs) | Where-Object { $_.id -eq $docId } | Select-Object -First 1
        if ($doc) {
            Write-Host "  doc status=$($doc.status), chunks=$($doc.chunkCount)"
            if ($doc.status -eq 'COMPLETED') { break }
            if ($doc.status -eq 'FAILED') {
                throw "document pipeline FAILED: $($doc.failReason)"
            }
        }
        Start-Sleep -Seconds 3
    }
    Assert ($doc -and $doc.status -eq 'COMPLETED') 'document did not reach COMPLETED'
    Assert ($doc.chunkCount -gt 0) 'document chunkCount is 0'

    Step '5. Verify kb internal search'
    $internalHeaders = @{
        'X-Internal-Token' = $InternalToken
        'X-Tenant-Id'      = "$tenantId"
        'X-User-Id'        = "$userId"
    }
    $hits = Invoke-Api 'http://localhost:8082/api/internal/search' 'POST' $internalHeaders @{
        kbId  = $kbId
        query = 'WiseBase RAG hybrid search'
        topK  = 5
    }
    $hitCount = @($hits).Count
    Assert ($hitCount -gt 0) 'internal search returned no hits'
    Write-Host "  internal search hits=$hitCount, firstChunkId=$(@($hits)[0].chunkId)"

    Step '6. Create learning goal and clarify'
    $goal = Invoke-Api 'http://localhost:8085/api/teach/goals' 'POST' $Script:AuthHeaders @{
        title    = 'WiseBase RAG Hybrid Search'
        topic    = 'WiseBase RAG Hybrid Search'
        subject  = 'computer-ai'
        goalType = 'DOC_TO_LESSON'
        kbIds    = @($kbId)
        docIds   = @($docId)
    }
    $goalId = $goal.id
    Assert ($goalId -gt 0) 'goalId invalid'
    Write-Host "  goalId=$goalId status=$($goal.status) questions=$(@($goal.questions).Count)"

    $answerMap = @{
        subject       = 'computer-ai'
        topic         = 'WiseBase RAG Hybrid Search'
        learner_level = 'BEGINNER'
        purpose       = 'LEARN'
        time_budget   = '10h'
        preference    = 'CODE'
        doc_usage     = 'MATERIAL'
    }
    $goalState = $goal
    for ($round = 0; $round -lt 3 -and -not $goalState.ready; $round++) {
        $answers = @{}
        foreach ($q in @($goalState.questions)) {
            if ($q.key -and $answerMap.ContainsKey($q.key)) {
                $answers[$q.key] = $answerMap[$q.key]
            }
        }
        $goalState = Invoke-Api "http://localhost:8085/api/teach/goals/$goalId/messages" 'POST' $Script:AuthHeaders @{
            content = 'Use the suggested options'
            answers = $answers
        }
        Write-Host "  clarify round $($round + 1): status=$($goalState.status) ready=$($goalState.ready) remaining=$(@($goalState.questions).Count)"
        if ($goalState.status -eq 'READY') { break }
    }
    Assert ($goalState.status -eq 'READY' -or $goalState.ready) 'goal did not become READY'
    Invoke-Api "http://localhost:8085/api/teach/goals/$goalId/confirm" 'POST' $Script:AuthHeaders @{} | Out-Null

    Step '7. Create lesson and generate outline'
    $lesson = Invoke-Api 'http://localhost:8085/api/teach/lessons' 'POST' $Script:AuthHeaders @{
        goalId         = $goalId
        kbIds          = @($kbId)
        docIds         = @($docId)
        title          = 'WiseBase RAG Hybrid Search'
        outputLanguage = 'zh-CN'
    }
    $lessonId = $lesson.id
    Assert ($lessonId -gt 0) 'lessonId invalid'
    Write-Host "  lessonId=$lessonId status=$($lesson.status)"

    $outlineResp = Invoke-Api "http://localhost:8085/api/teach/lessons/$lessonId/outline" 'POST' $Script:AuthHeaders @{}
    $outlineJobId = $outlineResp.jobId
    Assert ($outlineJobId -gt 0) 'outline jobId invalid'
    Wait-JobDone -JobId $outlineJobId -TimeoutSec $OutlineTimeoutSec -Label 'outline' | Out-Null

    $lessonState = Invoke-Api "http://localhost:8085/api/teach/lessons/$lessonId" 'GET' $Script:AuthHeaders
    $outlineCount = @($lessonState.outline).Count
    Assert ($outlineCount -gt 0) 'outline is empty'
    Write-Host "  outline sections=$outlineCount, lessonStatus=$($lessonState.status)"

    Step '8. Confirm outline and start generation'
    Invoke-Api "http://localhost:8085/api/teach/lessons/$lessonId/confirm" 'POST' $Script:AuthHeaders @{} | Out-Null
    $genResp = Invoke-Api "http://localhost:8085/api/teach/lessons/$lessonId/generate" 'POST' $Script:AuthHeaders @{
        tokenBudget = 200000
    }
    $genJobId = $genResp.jobId
    Assert ($genJobId -gt 0) 'generate jobId invalid'
    Write-Host "  generate jobId=$genJobId"
    $finalJob = Wait-JobDone -JobId $genJobId -TimeoutSec $GenerateTimeoutSec -Label 'generate'

    Step '9. Verify lesson content and HTML'
    $lessonState = Invoke-Api "http://localhost:8085/api/teach/lessons/$lessonId" 'GET' $Script:AuthHeaders
    $doneSections = @($lessonState.sections | Where-Object { $_.status -eq 'DONE' }).Count
    $sectionsWithCitations = @($lessonState.sections | Where-Object { @($_.citations).Count -gt 0 }).Count
    Write-Host "  lessonStatus=$($lessonState.status), doneSections=$doneSections/$(@($lessonState.sections).Count), tokens=$($finalJob.tokenUsed)"
    Write-Host "  sources=$($lessonState.sourceCount), citations=$($lessonState.citationCount), sectionsWithCitations=$sectionsWithCitations"
    Assert ($doneSections -gt 0) 'no section reached DONE'
    Assert ($lessonState.sourceCount -gt 0) 'no teach_source rows persisted'
    Assert ($lessonState.citationCount -gt 0) 'no teach_lesson_citation rows persisted'
    Assert ($sectionsWithCitations -gt 0) 'no section citations persisted'

    $htmlResp = Invoke-WebRequest -Uri "http://localhost:8085/api/teach/lessons/$lessonId/html" `
        -Headers $Script:AuthHeaders -UseBasicParsing -TimeoutSec 60
    Assert ($htmlResp.StatusCode -eq 200) "html status=$($htmlResp.StatusCode)"
    $html = [string]$htmlResp.Content
    Assert ($html.Contains('</html>')) 'html document is not complete'
    Assert ($html.Contains('WiseBase')) 'html does not contain lesson title'
    Write-Host "  html bytes=$($html.Length)"

    Write-Host ""
    Write-Host "P0 E2E PASSED" -ForegroundColor Green
    Write-Host "  username=$username userId=$userId tenantId=$tenantId"
    Write-Host "  kbId=$kbId docId=$docId chunks=$($doc.chunkCount)"
    Write-Host "  goalId=$goalId lessonId=$lessonId outlineSections=$outlineCount"
    Write-Host "  generateJob=$genJobId status=$($finalJob.status) progress=$($finalJob.progress)%"
} catch {
    Write-Host ""
    Write-Host "P0 E2E FAILED: $($_.Exception.Message)" -ForegroundColor Red
    foreach ($def in $Services) {
        if ($def.OutLog -and (Test-Path $def.OutLog)) {
            Write-Host "--- tail $($def.OutLog) ---"
            Get-Content $def.OutLog -Tail 25
        }
        if ($def.ErrLog -and (Test-Path $def.ErrLog)) {
            $errTail = Get-Content $def.ErrLog -Tail 25
            if ($errTail) {
                Write-Host "--- tail $($def.ErrLog) ---"
                $errTail
            }
        }
    }
    exit 1
} finally {
    Step '10. Stop services'
    foreach ($def in $Services) {
        if ($def.Process -and -not $def.Process.HasExited) {
            Stop-Process -Id $def.Process.Id -Force -ErrorAction SilentlyContinue
            Write-Host "  stopped $($def.Name) pid=$($def.Process.Id)"
        }
    }
}
