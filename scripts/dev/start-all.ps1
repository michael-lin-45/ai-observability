#Requires -Version 7.0
<#
.SYNOPSIS
    本机开发全栈一键启停（Windows 原生 detach 版）。

.DESCRIPTION
    为什么要有 .ps1 版本：
      `bash start-all.sh` 里的 `nohup ... &` 在本机**绑不住进程** —— 命令一结束，
      Git Bash 会话/作业对象回收会把 node、java、otelcol 统统带走（实测：启动 20 分钟后
      8 个单元同时消失，日志里连一句崩溃都没有）。Windows 下唯一可靠的是
      Start-Process，但它有两个硬要求，缺一个就起不来：
        1. -RedirectStandardInput 必须指向一个真实文件，否则 esbuild 子进程继承不到
           有效 stdin，vite 启动即 `write EPIPE: The service was stopped`；
        2. -RedirectStandardOutput / -RedirectStandardError 不能是同一个文件。

.PARAMETER Check
    只体检，不启动任何进程。

.PARAMETER DryRun
    干跑：只打印将要启动/跳过的单元，不启动任何进程。

.PARAMETER Only
    只处理指定单元，逗号分隔，例如 `-Only obs-backend,spring-ai`。

.PARAMETER AiInsights
    平台后端启动时显式打开「AI 洞察」入口（`obs.ai-insights-enabled=true`）。该开关是进程内存态，
    默认已开启（1215 起）；设置页临时切换只对本次运行有效，重启回落到默认开启。

.EXAMPLE
    pwsh -File scripts/dev/start-all.ps1
    pwsh -File scripts/dev/start-all.ps1 -Check
    pwsh -File scripts/dev/start-all.ps1 -DryRun
    pwsh -File scripts/dev/start-all.ps1 -Only spring-ai,jiuwen
    # JIUWEN_RAG_MODE=shared requires SHARED_RAG_TOKEN and an explicit shared-rag unit when using -Only.
    $env:JIUWEN_RAG_MODE = 'shared'
    pwsh -File scripts/dev/start-all.ps1 -Only shared-rag,jiuwen
    pwsh -File scripts/dev/start-all.ps1 -AiInsights
#>
param(
    [switch]$Check,
    [switch]$DryRun,
    [string]$Only = '',
    [switch]$AiInsights,
    [switch]$Detached
)

$ErrorActionPreference = 'Stop'

$Root    = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
if (!(Test-Path -LiteralPath (Join-Path $Root 'demo/mobile-bank-spring-ai/pom.xml'))) {
    throw 'Use a verified joint workspace. See scripts/split/README.md.'
}
$SpringRoot = Join-Path $Root 'demo/mobile-bank-spring-ai'
$RunDir  = Join-Path $Root 'tmp\dev-run'
$LogDir  = Join-Path $RunDir 'logs'
$PidDir  = Join-Path $RunDir 'pids'
$BuildDir = Join-Path $RunDir 'build'
$EmptyIn = Join-Path $LogDir 'empty.stdin'
foreach ($d in @($RunDir, $LogDir, $PidDir, $BuildDir)) {
    if (-not (Test-Path $d)) { New-Item -ItemType Directory -Path $d -Force | Out-Null }
}
if (-not (Test-Path $EmptyIn)) { New-Item -ItemType File -Path $EmptyIn -Force | Out-Null }

# ── 集中配置（可用环境变量覆盖） ───────────────────────────────
$ObsPort       = if ($env:OBS_PORT)       { [int]$env:OBS_PORT }       else { 9090 }
$ObsMgmtPort   = if ($env:OBS_MGMT_PORT)  { [int]$env:OBS_MGMT_PORT }  else { 9092 }
$OtelPort      = if ($env:OTEL_HTTP_PORT) { [int]$env:OTEL_HTTP_PORT } else { 4318 }
$OtelGrpcPort  = if ($env:OTEL_GRPC_PORT) { [int]$env:OTEL_GRPC_PORT } else { 4317 }
$AppPort       = if ($env:APP_PORT)       { [int]$env:APP_PORT }       else { 8080 }
$RagPort       = if ($env:SHARED_RAG_PORT){ [int]$env:SHARED_RAG_PORT} else { 18085 }
$JiuwenPort    = if ($env:JIUWEN_PORT)    { [int]$env:JIUWEN_PORT }    else { 18090 }
$ObsUiPort     = if ($env:OBS_UI_PORT)    { [int]$env:OBS_UI_PORT }    else { 8765 }
$UiSpringPort  = if ($env:UI_SPRING_PORT) { [int]$env:UI_SPRING_PORT } else { 5173 }
$UiJiuwenPort  = if ($env:UI_JIUWEN_PORT) { [int]$env:UI_JIUWEN_PORT } else { 5187 }
# ★ Prometheus 是 recording rules（AGT-002/RUN-024/REL-018 等派生序列）的唯一求值器；
#   2026-12-13 实测它掉线时整批派生指标 NO_DATA 且 start-all 无人拉起它，故纳管为单元。
$PromPort      = if ($env:PROM_PORT)      { [int]$env:PROM_PORT }      else { 9091 }
$PromExe       = Join-Path $Root 'observability\prometheus-3.14.0.windows-386\prometheus.exe'

$ObsDb      = if ($env:OBS_DB) { $env:OBS_DB } else { Join-Path $Root 'tmp\run-1210\db-new\observability' }
$IngestTok  = if ($env:OBS_INGEST_TOKEN) { $env:OBS_INGEST_TOKEN } else { throw 'Missing required development credential' }
$RagMode = if ($env:JIUWEN_RAG_MODE) { $env:JIUWEN_RAG_MODE } else { 'local' }
if ($RagMode -cnotin @('local','shared')) { throw 'JIUWEN_RAG_MODE must be local or shared' }
$RagToken = $env:SHARED_RAG_TOKEN
$requested = @($Only -split ',' | ForEach-Object { $_.Trim() })
$needsRag = ($requested -contains 'shared-rag') -or ($RagMode -eq 'shared' -and (!$Only -or $requested -contains 'jiuwen'))
if ($needsRag -and !$Check -and !$DryRun -and [string]$RagToken -cnotmatch '^[A-Za-z0-9_-]{24,}$') { throw 'Set SHARED_RAG_TOKEN for shared RAG' }
Write-Host "Jiuwen RAG mode = $RagMode"
$AgentJar   = Join-Path $Root 'observability\opentelemetry-javaagent.jar'
$AdapterDir = Join-Path $Root 'demo/mobile-bank-jiuwen-java/adapter'
. (Join-Path $PSScriptRoot 'workflow-bank.ps1')
$UiRepo     = if ($env:UI_DIR) { $env:UI_DIR } else { Join-Path $Root 'demo/mobile-bank-ui' }
$AccountDb  = if ($env:ACCOUNT_DB) { $env:ACCOUNT_DB } else { Join-Path $Root 'scripts\wealth\db\customer_risk.db' }
$CustomerId = if ($env:WORKFLOW_BANK_ACCOUNT_CUSTOMER) { $env:WORKFLOW_BANK_ACCOUNT_CUSTOMER } elseif ($env:BANKING_CUSTOMER_ID) { $env:BANKING_CUSTOMER_ID } else { '沈砚' }

# ── Jiuwen agent 档模型三件套（体验与 Spring AI 对齐的前提）──────────────
# 不给模型时 Jiuwen 默认 execution-mode=deterministic：agentHost=null，
# 意图路由退化为纯关键词匹配，「基金XXX怎么样」这类自然说法直接 OUT_OF_SCOPE。
# 默认与 Spring AI 同网关同模型（token.sensenova.cn + sensenova-6.8-flash-lite）；
# key 默认从 gitignore 的 config/application-local.yml 解析，脚本与日志不落明文。
# key 取不到时退回 deterministic 档并告警，不让整个栈起不来。
$ModelBaseUrl = if ($env:JIUWEN_MODEL_BASE_URL) { $env:JIUWEN_MODEL_BASE_URL } else { 'https://token.sensenova.cn' }
$ModelName    = if ($env:JIUWEN_MODEL_NAME)    { $env:JIUWEN_MODEL_NAME }    else { 'sensenova-6.8-flash-lite' }
$ModelKey     = if ($env:JIUWEN_MODEL_KEY)     { $env:JIUWEN_MODEL_KEY }     else {
    $localCfg = Join-Path $SpringRoot 'config\application-local.yml'
    if (!(Test-Path $localCfg)) { $localCfg = Join-Path $Root 'config\application-local.yml' }
    if (Test-Path $localCfg) {
        $hit = Select-String -Path $localCfg -Pattern 'sk-[A-Za-z0-9]+' -AllMatches |
            Select-Object -First 1
        if ($hit) { $hit.Matches[0].Value } else { '' }
    } else { '' }
}

$BuildObs   = if ($env:OBS_BUILD_DIR)           { $env:OBS_BUILD_DIR }           else { Join-Path $BuildDir 'obs-backend' }
$BuildAi    = if ($env:SPRING_AI_BUILD_DIR)     { $env:SPRING_AI_BUILD_DIR }     else { Join-Path $BuildDir 'spring-ai' }
$BuildRag   = if ($env:SPRING_AI_RAG_BUILD_DIR) { $env:SPRING_AI_RAG_BUILD_DIR } else { Join-Path $BuildDir 'spring-ai-rag' }

$Units = @('obs-backend','otelcol','prometheus','spring-ai','shared-rag','jiuwen','obs-ui','ui-spring','ui-jiuwen')
if ($RagMode -eq 'local' -and $requested -notcontains 'shared-rag') {
    $Units = @($Units | Where-Object { $_ -ne 'shared-rag' })
}
$PortOf = @{
    'obs-backend' = $ObsPort;  'otelcol'   = $OtelPort;  'spring-ai'  = $AppPort
    'shared-rag'  = $RagPort;  'jiuwen'    = $JiuwenPort
    'obs-ui'      = $ObsUiPort; 'ui-spring' = $UiSpringPort; 'ui-jiuwen' = $UiJiuwenPort
    'prometheus'  = $PromPort
}

function Clear-Env([string[]]$Names) {
    # 必须逐个判定存在：本机 safe-delete 包装器对"目标不存在"是 fail-closed 直接抛错，
    # 一条 `Remove-Item Env:A,Env:B` 里只要有一个不存在，整条命令就失败。
    foreach ($n in $Names) {
        if (Test-Path "Env:$n") { Remove-Item "Env:$n" -Force -ErrorAction SilentlyContinue }
    }
}

function Get-ListeningPid([int]$Port) {
    $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $conn) { return $null }
    return [int]$conn.OwningProcess
}

function Test-Listening([int]$Port) {
    $null -ne (Get-ListeningPid $Port)
}

function Test-Ready([string]$Unit) {
    # 用 curl.exe（Windows 自带）而不是 Invoke-WebRequest：后者在本机沙箱里
    # 受 -NoProxy / -SkipHttpErrorCheck 组合影响，会把已经启动成功的服务判成 NOT_READY，
    # 实测误导过一整轮排查。
    $p = $PortOf[$Unit]
    switch ($Unit) {
        'obs-backend' {
            $h = (& curl.exe -s -m 3 "http://127.0.0.1:$ObsMgmtPort/actuator/health" 2>$null) -join ''
            if ($h -notmatch '"status":"UP"') { return $false }
            # 只验 health 会被"占着 9090 的其它 Spring 应用"骗过（它们也暴露 actuator），
            # 平台身份以匿名入口的 202 隔离策略为准。
            $body = '{"event_id":"probe-' + [guid]::NewGuid().ToString('N') + '","event_type":"mbank_page_view","page":"home","session_id":"probe","user_id":"probe_user"}'
            $code = (& curl.exe -s -o NUL -w '%{http_code}' -m 3 -X POST "http://127.0.0.1:$ObsPort/api/v1/public/business-events" `
                        -H 'Content-Type: application/json' -d $body 2>$null) -join ''
            return ($code -eq '202')
        }
        'otelcol'    { return (Test-Listening $p) }
        'prometheus' {
            $h = (& curl.exe -s -m 3 "http://127.0.0.1:$PromPort/-/healthy" 2>$null) -join ''
            return ($h -match 'Healthy')
        }
        'spring-ai'  {
            $code = (& curl.exe -s -o NUL -w '%{http_code}' -m 3 "http://127.0.0.1:$AppPort/api/bank/accounts" 2>$null) -join ''
            return ($code -ne '' -and $code -ne '000')
        }
        'shared-rag' { return (Test-Listening $p) }
        # jiuwen 只判自己起来了：BFF 依赖下游平台，平台没起它回 503，不该算 jiuwen 未就绪
        'jiuwen'     { return (Test-Listening $p) }
        default {
            $code = (& curl.exe -s -o NUL -w '%{http_code}' -m 3 "http://127.0.0.1:$p/" 2>$null) -join ''
            return ($code -eq '200')
        }
    }
}

$script:Started = @()

function Get-ObservationEnvironment([string]$Role) {
    $settings = @{}
    foreach ($line in Get-Content (Join-Path $PSScriptRoot 'observation.defaults')) {
        $scope, $entry = $line -split ' ', 2
        if ($scope -in @('all', $Role)) {
            $key, $value = $entry -split '=', 2
            $settings[$key] = $value.Replace('@http@', "http://127.0.0.1:$OtelPort")
        }
    }
    if ($env:JDK_JAVA_OPTIONS) {
        $settings.JDK_JAVA_OPTIONS = "$env:JDK_JAVA_OPTIONS $($settings.JDK_JAVA_OPTIONS)"
    }
    if (!$settings.OTEL_SERVICE_NAME) { throw "Missing observation profile: $Role" }
    return $settings
}

function Go([string]$Name, [string]$File, [string[]]$CliArgs, [string]$WorkDir, [hashtable]$ChildEnv = @{}) {
    # PowerShell 7.0 compatibility. Restrict overrides to process creation, including failures.
    $prior = @{}
    try {
        foreach ($key in $ChildEnv.Keys) {
            $prior[$key] = [Environment]::GetEnvironmentVariable($key)
            [Environment]::SetEnvironmentVariable($key, $ChildEnv[$key])
        }
        $p = Start-Process -FilePath $File -ArgumentList $CliArgs -WorkingDirectory $WorkDir `
                -WindowStyle Hidden -PassThru `
                -RedirectStandardInput  $EmptyIn `
                -RedirectStandardOutput (Join-Path $LogDir "$Name.out.log") `
                -RedirectStandardError  (Join-Path $LogDir "$Name.err.log")
    } finally {
        foreach ($key in $prior.Keys) {
            [Environment]::SetEnvironmentVariable($key, $prior[$key])
        }
    }
    Set-Content -Path (Join-Path $PidDir "$Name.pid") -Value $p.Id -NoNewline
    Write-Host ("[{0}] {1}: started, wrapper PID {2}" -f (Get-Date -Format 'HH:mm:ss'), $Name, $p.Id)
    $script:Started += $Name
    Start-Sleep -Milliseconds 600
}

function Wait-Ready([string]$Unit, [int]$TimeoutSeconds) {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $TimeoutSeconds) {
        if (Test-Ready $Unit) { return $true }
        Start-Sleep -Seconds 3
    }
    return $false
}

# ── 公共环境：模型域名一律直连 ─────────────────────────────────
Clear-Env @('HTTP_PROXY','HTTPS_PROXY','ALL_PROXY','http_proxy','https_proxy','all_proxy')
$env:NO_PROXY    = '127.0.0.1,localhost,::1,.xf-yun.com,.sensenova.cn'
$env:MAVEN_OPTS  = '-Dfile.encoding=UTF-8'
$env:OBS_INGEST_TOKEN = $IngestTok
$Mvn = (Get-Command mvn.cmd -ErrorAction SilentlyContinue).Source

# ── 体检模式 ───────────────────────────────────────────────────
if ($Check) {
    $bad = 0
    $fmt = '{0,-13} {1,-7} {2,-8} {3}'
    Write-Host ($fmt -f 'UNIT','PORT','LISTEN','READY')
    foreach ($u in $Units) {
        if ($Only -and $requested -notcontains $u) { continue }
        $p   = $PortOf[$u]
        $lis = Test-Listening $p
        $rdy = Test-Ready $u
        if (-not $rdy) { $bad++ }
        Write-Host ($fmt -f $u, $p, $lis, $(if ($rdy) { 'READY' } else { 'NOT_READY' }))
    }
    exit $(if ($bad -eq 0) { 0 } else { 1 })
}

# ── 脱离宿主会话（防进程树回收）────────────────────────────────────
# 12-13 19:44 实测：经 agent 工具会话（前台/后台任务均可）用 Start-Process 拉起的服务，
# 该次工具调用结束后整棵进程树被回收——连 Start-Process 子进程也在作业对象里逃不掉。
# 唯一实证可靠的通道：WMI Win32_Process.Create 派生一个**作业对象之外**的 pwsh 副本
# 执行真正的启动；本进程只负责派生与就绪轮询。WMI 创建的进程不受调用方 Job 约束。
if (-not $Check -and -not $DryRun -and -not $Detached) {
    $cl = 'pwsh -NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File "{0}"' -f $PSCommandPath
    if ($Only) { $cl += (' -Only "{0}"' -f $Only) }
    if ($AiInsights) { $cl += ' -AiInsights' }
    $cl += ' -Detached'
    # WMI otherwise inherits the service environment and loses shell-only RAG settings.
    # Supply the environment out of band, never in the command line or logs.
    $startup = New-CimInstance -ClassName Win32_ProcessStartup -ClientOnly -Property @{
        EnvironmentVariables = [string[]]@(Get-ChildItem Env: | Where-Object {
            $_.Name -ne 'OBS_JVM_OPTS'
        } | ForEach-Object { "$($_.Name)=$($_.Value)" })
    }
    $r = Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{
        ProcessStartupInformation = $startup
        CommandLine      = $cl
        CurrentDirectory = $Root
    }
    if ($r.ReturnValue -ne 0) { Write-Error "WMI 派生失败 ReturnValue=$($r.ReturnValue)"; exit 1 }
    Write-Host ("[{0}] 已派生脱离会话的启动进程 PID {1}（副本输出：{2}\start-detached-*.log）" -f `
        (Get-Date -Format 'HH:mm:ss'), $r.ProcessId, $LogDir)
    # 派生副本在隐藏控制台里跑，本进程只按真实端点轮询就绪（判据与 Test-Ready 一致）
    $targets0 = if ($Only) { $Only.Split(',') | ForEach-Object { $_.Trim() } } else { $Units }
    # 12-15 修正：派生副本按单元串行启动+等待，单是 obs-backend/spring-ai/shared-rag 三个 mvn
    # 启动就各需 1-2 分钟（启动时 spring-boot:run 会先 test-compile），总耗时 7 分钟属正常；
    # 旧版只给 300s 一个总死线，于是「全部就绪」了前台还报超时。现在默认 900s，且派生进程
    # 一旦退出就立即复核/收尾，不再傻等到死线。
    $deadline = if ($env:READY_TIMEOUT) { [int]$env:READY_TIMEOUT } else { 900 }
    $detachedPid = [int]$r.ProcessId
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $lastReport = 0.0
    while ($sw.Elapsed.TotalSeconds -lt $deadline) {
        Start-Sleep -Seconds 5
        $pending = @($targets0 | Where-Object { -not (Test-Ready $_) })
        if ($pending.Count -eq 0) {
            Write-Host ("[{0}] 全部就绪：{1}" -f (Get-Date -Format 'HH:mm:ss'), ($targets0 -join ', '))
            exit 0
        }
        if ($sw.Elapsed.TotalSeconds - $lastReport -ge 30) {
            $lastReport = $sw.Elapsed.TotalSeconds
            Write-Host ("[{0}] 等待就绪（已 {1:N0}s）：未就绪 {2}" -f (Get-Date -Format 'HH:mm:ss'), $sw.Elapsed.TotalSeconds, ($pending -join ', '))
        }
        if ($null -eq (Get-Process -Id $detachedPid -ErrorAction SilentlyContinue)) {
            Start-Sleep -Milliseconds 500
            $pending = @($targets0 | Where-Object { -not (Test-Ready $_) })
            if ($pending.Count -eq 0) {
                Write-Host ("[{0}] 全部就绪：{1}" -f (Get-Date -Format 'HH:mm:ss'), ($targets0 -join ', '))
                exit 0
            }
            Write-Warning ("派生启动进程 {0} 已退出，仍未就绪：{1}（查 {2}\start-detached-*.log 与各单元 .out/.err 日志）" -f $detachedPid, ($pending -join ', '), $LogDir)
            exit 1
        }
    }
    Write-Warning ("超时（{0}s）仍未就绪：{1}（查 {2}\start-detached-*.log 与各单元 .out/.err 日志；可用 $env:READY_TIMEOUT 调大）" -f $deadline, ($pending -join ', '), $LogDir)
    exit 1
}
if ($Detached) {
    # 隐藏控制台里看不到输出，落一份 transcript 便于排查
    Start-Transcript -Path (Join-Path $LogDir ('start-detached-{0}.log' -f (Get-Date -Format 'yyyyMMdd-HHmmss'))) `
        -ErrorAction SilentlyContinue | Out-Null
}

$targets = if ($Only) { $Only.Split(',') | ForEach-Object { $_.Trim() } } else { $Units }
# 双栈共享路由注册表（spring 侧 spring.config.import、jiuwen agent 档 additional-location
# 都指向它）：缺失时 spring 静默丢注册表、jiuwen agent 档启动即 BANK_ROUTING_DOMAINS_MISSING。
$RoutingRegistry = Join-Path $SpringRoot 'config\bank-routing-registry.yml'
if (-not (Test-Path $RoutingRegistry)) {
    Write-Error "缺少共享路由注册表：$RoutingRegistry（双栈单一来源，不得删除）"
    exit 1
}
$timeout = if ($env:READY_TIMEOUT) { [int]$env:READY_TIMEOUT } else { 240 }
$failed  = @()

Write-Host ("[{0}] 全栈{1}，目标：{2}" -f (Get-Date -Format 'HH:mm:ss'), $(if ($DryRun) { '干跑' } else { '启动' }), ($targets -join ', '))

foreach ($u in $targets) {
    if (-not $PortOf.ContainsKey($u)) { Write-Warning "未知单元：$u"; continue }
    $p = $PortOf[$u]
    $existingPid = Get-ListeningPid $p
    if ($null -ne $existingPid) {
        $existingState = if (Test-Ready $u) { 'READY' } else { 'NOT_READY（请确认现有占用进程）' }
        Write-Host ("[{0}] {1}: 端口 {2} 已被 PID {3} 占用，跳过（不 kill；当前 {4}）" -f (Get-Date -Format 'HH:mm:ss'), $u, $p, $existingPid, $existingState)
        continue
    }
    if ($DryRun) {
        Write-Host ("[{0}] {1}: 将启动（端口 {2}）" -f (Get-Date -Format 'HH:mm:ss'), $u, $p)
        continue
    }

    $launched = $true
    if ($u -in @('spring-ai','shared-rag') -or ($u -eq 'jiuwen' -and $RagMode -eq 'local')) {
        if (!$env:WORKFLOW_BANK_PRODUCT_CATALOG_DB) {
            $catalogDb = & python -B (Join-Path $PSScriptRoot 'prepare-rag-catalog.py')
            if ($LASTEXITCODE -ne 0 -or !$catalogDb -or !(Test-Path -LiteralPath $catalogDb -PathType Leaf)) {
                throw 'Failed to prepare demo RAG catalog'
            }
            $env:WORKFLOW_BANK_PRODUCT_CATALOG_DB = $catalogDb
        }
    }
    switch ($u) {
        'otelcol' {
            $env:OBS_INGEST_TOKEN = $IngestTok
            Go 'otelcol' (Join-Path $Root 'observability\otelcol-contrib.exe') `
                @('--config','otel-collector/config-demo.yaml') (Join-Path $Root 'observability')
        }
        'obs-backend' {
            # 平台自身没有 logback-spring.xml；classes 里出现它一定是根工程资源混入，会启动即崩
            $polluted = Join-Path $BuildObs 'classes\logback-spring.xml'
            if (Test-Path $polluted) { Remove-Item $polluted -Force; Write-Host "  已清除污染文件 logback-spring.xml" }
            $env:SERVER_PORT = "$ObsPort"; $env:MANAGEMENT_SERVER_PORT = "$ObsMgmtPort"
            # 与 bash 版同口径：允许 OBS_BOOTSTRAP_ADMIN_USERNAME/PASSWORD 环境变量覆盖默认管理员
            $env:OBS_BOOTSTRAP_ADMIN_USERNAME = if ($env:OBS_BOOTSTRAP_ADMIN_USERNAME) { $env:OBS_BOOTSTRAP_ADMIN_USERNAME } else { 'admin' }
            $env:OBS_BOOTSTRAP_ADMIN_PASSWORD = if ($env:OBS_BOOTSTRAP_ADMIN_PASSWORD) { $env:OBS_BOOTSTRAP_ADMIN_PASSWORD } else { throw 'Missing required development credential' }
            # ★ JDBC URL 里必须用正斜杠：反斜杠会被 H2 当转义/路径分隔解析成另一个文件，
            #   表现为 JdbcSQLInvalidAuthorizationSpecException: Wrong user name or password
            #   （其实连的不是那个库）。bash 版传正斜杠所以一直正常。
            $ObsDbJdbc = $ObsDb.Replace('\','/')
            $env:SPRING_DATASOURCE_URL = "jdbc:h2:file:$ObsDbJdbc;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
            # ★ 必须在 observability\backend 里跑：在仓根跑起的是手机银行应用，它会占住 9090/9092，
            #   而且它自带 /actuator/health，健康探针会照样 READY —— 平台其实从未启动。
            # 环境变量经 Start-Process -> mvn.cmd -> fork java 这条链会丢，
            # 直接以 JVM 系统属性传入（Windows cmd 里 `;` 不是命令分隔符，可安全内联）。
            $DbUrl = "jdbc:h2:file:$ObsDbJdbc;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
            # 整个值必须自带双引号：Start-Process 不补引号，含空格会被 mvn 拆成多个选项。
            $JvmInner = "-Xms128m -Xmx1280m -XX:+UseG1GC -XX:ActiveProcessorCount=4 -Dspring.datasource.url=$DbUrl -Dspring.datasource.username=sa"
            # 「AI 洞察」入口开关是进程内存态、缺省关闭：只有带 -AiInsights 才在启动时打开。
            if ($AiInsights) { $JvmInner += ' -Dobs.ai-insights-enabled=true' }
            # Tomcat 访问日志：登录排障必须看到"请求到底有没有到达后端"。
            # 12-14 排障实测：浏览器点击后审计零记录 ≠ 请求没到（401 会在认证前斩断、不写审计），
            # 访问日志是唯一能回答"到达/未到达"的证据面。
            # ★ 必须走 JVM -D，不能放在 spring-boot:run 之后：mvn 会把 --server.* 当自己的选项，
            #   直接 "Unrecognized option" 启动失败。pattern 用下划线连接、不带空格与引号，
            #   避免 Start-Process 不补引号导致的拆分。
            $AccessDir = (Join-Path $LogDir 'access').Replace('\','/')
            if (-not (Test-Path $AccessDir)) { New-Item -ItemType Directory -Path $AccessDir -Force | Out-Null }
            $JvmInner += " -Dserver.tomcat.accesslog.enabled=true"
            $JvmInner += " -Dserver.tomcat.accesslog.directory=$AccessDir"
            $JvmInner += " -Dserver.tomcat.accesslog.prefix=obs-access"
            $JvmInner += " -Dserver.tomcat.accesslog.suffix=.log"
            $JvmInner += " -Dserver.tomcat.accesslog.file-date-format=yyyyMMdd"
            $JvmInner += " -Dserver.tomcat.accesslog.pattern=%t_%a_%r_%s_%b"
            $JvmArg = '-Dspring-boot.run.jvmArguments="' + $JvmInner + '"'
            Go 'obs-backend' $Mvn @('-o',"-Dobservability.build.dir=$BuildObs",$JvmArg,'spring-boot:run') (Join-Path $Root 'observability\backend')
            Clear-Env @('SERVER_PORT','MANAGEMENT_SERVER_PORT','OBS_BOOTSTRAP_ADMIN_USERNAME','OBS_BOOTSTRAP_ADMIN_PASSWORD','SPRING_DATASOURCE_URL')
        }
        'prometheus' {
            if (-not (Test-Path $PromExe)) {
                Write-Warning "缺少 Prometheus 可执行文件：$PromExe"
                $failed += $u
                $launched = $false
                break
            }
            Go 'prometheus' $PromExe @(
                '--config.file', "$Root\observability\prometheus\prometheus.yml",
                '--storage.tsdb.path', "$RunDir\prometheus-data",
                '--web.listen-address', "127.0.0.1:$PromPort") $Root
        }
        'spring-ai' {
            Go 'spring-ai' $Mvn @('-o','-DskipTests',"-Dobservability.build.dir=$BuildAi",
                "-Dspring-boot.run.jvmArguments=-javaagent:$AgentJar",'spring-boot:run') $SpringRoot (Get-ObservationEnvironment spring)
        }
        'shared-rag' {
            # ★ 值必须自带双引号：Start-Process 只做命令行拼接、不补引号，
            #   否则 mvn 会把 --bank.shared-rag.enabled 当成自己的选项直接报
            #   "Unrecognized option: --bank.shared-rag.enabled=true"。
            $sbArgs = '-Dspring-boot.run.arguments="' + "--server.port=$RagPort --bank.shared-rag.enabled=true" + '"'
            Go 'shared-rag' $Mvn @('-o','-DskipTests',"-Dobservability.build.dir=$BuildRag",
                "-Dspring-boot.run.jvmArguments=-javaagent:$AgentJar",$sbArgs,'spring-boot:run') $SpringRoot ((Get-ObservationEnvironment rag) + @{ BANK_SHARED_RAG_TOKEN = $RagToken })
        }
        'jiuwen' {
            $JiuwenJar = Get-WorkflowBankJar $AdapterDir
            if (-not (Test-Path $JiuwenJar)) {
                Write-Warning "缺少 Jiuwen jar：$JiuwenJar（先按 adapter/owned-sdk/wp7/README.md 构建）"
                $failed += $u
                $launched = $false
                break
            }
            Assert-WorkflowBankJar $AdapterDir $JiuwenJar $env:JIUWEN_MAVEN_REPO
            $jiuwenSrcDir = Join-Path $AdapterDir 'workflow-bank/src'
            if (Test-Path $jiuwenSrcDir) {
                $jarTime = (Get-Item $JiuwenJar).LastWriteTimeUtc
                $newerSrc = Get-ChildItem -Path $jiuwenSrcDir -Recurse -File -ErrorAction SilentlyContinue |
                    Where-Object { $_.LastWriteTimeUtc -gt $jarTime } | Select-Object -First 1
                if ($null -ne $newerSrc) {
                    Write-Warning "提示：Jiuwen 源码 ($($newerSrc.Name)) 比预编译 jar 更新，如需生效请先重打包 workflow-bank jar。"
                }
            }
            $env:WORKFLOW_BANK_ACCOUNT_DB = $AccountDb
            $env:WORKFLOW_BANK_ACCOUNT_CUSTOMER = $CustomerId
            # agent 档模型三件套 + 分层路由注册表（routing.domains/intents）。
            # 缺失后果：① 无模型三件套 → 默认 deterministic，意图路由退化为关键词匹配；
            # ② 无注册表 → BANK_ROUTING_DOMAINS_MISSING 启动失败（jar 内不带）。
            # 注册表与 Spring AI 共用 config/bank-routing-registry.yml（双栈单一来源），
            # spring 侧经 spring.config.import 引入同一份文件。
            # Start-Process 不做引号处理：以下值均无空格，可安全直拼。
            $modelArgs = @()
            if ($ModelKey) {
                $modelArgs = @(
                    '--workflow.bank.execution-mode=agent',
                    "--workflow.bank.model.api-base=$ModelBaseUrl",
                    "--workflow.bank.model.name=$ModelName",
                    '--workflow.bank.model.enable-thinking=false',
                    '--models.thinking.roles.param-extract=false',
                    '--models.thinking.roles.wealth-interpret=false',
                    '--workflow.bank.session-observation.enabled=true',
                    '--workflow.bank.business-result-capture.enabled=true',
                    '--bank.business-result.recommendation-v1-enabled=true',
                    '--bank.provider-stream-message.enabled=true',
                    '--bank.provider-stream-message.transfer-budget-ms=40000',
                    '--workflow.bank.genai-metrics.enabled=true',
                    '--bank.genai-metrics.source-version=GENAI_MODEL_V1',
                    '--bank.genai-metrics.system-key=mobile-bank-jiuwen-java',
                    '--bank.genai-metrics.service-name=mobile-bank-jiuwen-java-workflow',
                    '--bank.genai-metrics.producer-id=mobile-bank-jiuwen-java-workflow',
                    "--bank.genai-metrics.endpoint=http://127.0.0.1:$OtelPort/v1/metrics",
                    '--workflow.bank.native-metrics.enabled=true',
                    '--bank.native-metrics.source-version=BANK_AGENT_TOOL_V1',
                    '--bank.native-metrics.system-key=mobile-bank-jiuwen-java',
                    '--bank.native-metrics.service-name=mobile-bank-jiuwen-java-workflow',
                    '--bank.native-metrics.producer-id=mobile-bank-jiuwen-java-workflow',
                    "--bank.native-metrics.endpoint=http://127.0.0.1:$OtelPort/v1/metrics",
                    '--bank.native-metrics.interval-ms=10000',
                    '--bank.native-metrics.freshness-ms=30000',
                    '--bank.native-metrics.timeout-ms=5000',
                    "--spring.config.additional-location=$(([uri]$RoutingRegistry).AbsoluteUri)"
                )
            } else {
                Write-Warning '未取到模型 key（config/application-local.yml 无 sk- 项且未设 JIUWEN_MODEL_KEY），Jiuwen 以 deterministic 档启动，意图路由退化为关键词匹配'
            }
            # RAG 共用：Jiuwen 的产品解读/推荐检索走 shared-rag 单元（Spring AI 应用第二实例，18085）。
            # 没起来就告警——jiuwen 本身能起，但 WEALTH_INTERPRET 的检索腿会降级（FALLBACK_HIT/ERROR）。
            if ($RagMode -eq 'shared' -and -not (Test-Listening $RagPort)) {
                Write-Warning "shared-rag($RagPort) 未就绪：Jiuwen 产品解读/RAG 检索将降级（可先 -Only shared-rag）"
            }
            # 两个旁路依赖只告警不拦启动：观测平台没起 → BFF/遥测 503；采集器没起 → 遥测腿静默丢失。
            if (-not (Test-Listening $ObsPort)) {
                Write-Warning "obs-backend($ObsPort) 未就绪：Jiuwen 的 BFF 转发与会话事件上报将 503（可先 -Only obs-backend,otelcol）"
            }
            if (-not (Test-Listening $OtelPort)) {
                Write-Warning "otelcol($OtelPort) 未就绪：Jiuwen 的 trace/metrics 遥测腿静默丢失（可先 -Only otelcol）"
            }
            if ($RagMode -eq 'shared') {
                $modelArgs += '--workflow.bank.products.local=false'
                $modelArgs += "--workflow.bank.shared-rag-url=http://127.0.0.1:$RagPort/internal/bank/product-knowledge"
            } else {
                $modelArgs += '--workflow.bank.products.local=true'
            }
            Go 'jiuwen' 'java' (@('-jar',$JiuwenJar,
                "--server.port=$JiuwenPort",'--server.address=127.0.0.1',
                "--workflow.bank.platform-base-url=http://127.0.0.1:$ObsPort",
                '--workflow.bank.owner-registered=true',
                '--workflow.bank.input-execution.observation-enabled=true',
                # ★ 业务图链路追踪的开关就是这行：ObservedGraphTracer.open 只认 Spring 属性
                #   workflow.bank.otlp.endpoint（默认空 → tracer=null → trace_enabled:false），
                #   上面给 javaagent 的 OTEL_EXPORTER_OTLP_ENDPOINT 环境变量喂不到它。
                #   collector 的 otlp grpc receiver 在 4317（http 在 4318），jiuwen 用的是
                #   OtlpGrpcSpanExporter，必须指 4317；与 kylin 参考部署 run-jiuwen-bank.sh 一致。
                "--workflow.bank.otlp.endpoint=http://127.0.0.1:$OtelGrpcPort",
                '--workflow.bank.trace.sample-rate=1.0',
                '--workflow.bank.server-turn-metrics.enabled=true',
                '--workflow.bank.server-turn-metrics.source-version=WORKFLOW_SERVER_TURN_V1',
                '--workflow.bank.server-turn-metrics.system-key=mobile-bank-jiuwen-java',
                '--workflow.bank.server-turn-metrics.service-name=mobile-bank-jiuwen-java-workflow',
                '--workflow.bank.server-turn-metrics.producer-id=mobile-bank-jiuwen-java-workflow',
                "--workflow.bank.server-turn-metrics.endpoint=http://127.0.0.1:$OtelPort/v1/metrics",
                "--workflow.bank.data-dir=$RunDir\jiuwen-data") + $modelArgs) $Root ((Get-ObservationEnvironment jw) + @{
                WORKFLOW_BANK_INGEST_TOKEN = $IngestTok
                WORKFLOW_BANK_SHARED_RAG_TOKEN = if ($RagMode -eq 'shared') { $RagToken } else { $null }
                WORKFLOW_BANK_MODEL_API_KEY = $ModelKey
            })
            Clear-Env @('WORKFLOW_BANK_ACCOUNT_DB','WORKFLOW_BANK_ACCOUNT_CUSTOMER')
        }
        'obs-ui' {
            $env:OBS_UI_PORT = "$ObsUiPort"
            $env:OBS_API_PROXY_TARGET = "http://127.0.0.1:$ObsPort"
            Go 'obs-ui' 'node' @((Join-Path $Root 'observability\frontend\node_modules\vite\bin\vite.js'),
                '--port',"$ObsUiPort",'--host','127.0.0.1') (Join-Path $Root 'observability\frontend')
            Clear-Env @('OBS_UI_PORT','OBS_API_PROXY_TARGET')
        }
        'ui-spring' {
            $env:VITE_BACKEND_PORT = "$AppPort"; $env:VITE_API_PATH = '/api/bank/chat'
            Go 'ui-spring' 'node' @((Join-Path $UiRepo 'node_modules\vite\bin\vite.js'),
                '--port',"$UiSpringPort",'--host','127.0.0.1') $UiRepo
            Clear-Env @('VITE_BACKEND_PORT','VITE_API_PATH')
        }
        'ui-jiuwen' {
            $env:VITE_BACKEND_PORT = "$JiuwenPort"; $env:VITE_API_PATH = '/api/jiuwen/workflow-bank/chat'
            Go 'ui-jiuwen' 'node' @((Join-Path $UiRepo 'node_modules\vite\bin\vite.js'),
                '--port',"$UiJiuwenPort",'--host','127.0.0.1') $UiRepo
            Clear-Env @('VITE_BACKEND_PORT','VITE_API_PATH')
        }
    }

    if (-not $launched) { continue }

    if (Wait-Ready $u $timeout) {
        # ★ 写回真正监听端口的子进程 PID：mvn spring-boot:run 会 fork 子 java.exe，
        #   只记录包装进程 PID 会导致 stop 脚本的 live == rec 校验跳过该服务。
        $realPid = Get-ListeningPid $p
        if ($null -ne $realPid) {
            Set-Content -Path (Join-Path $PidDir "$u.pid") -Value $realPid -NoNewline
        }
        Write-Host ("[{0}] {1}: READY (PID {2})" -f (Get-Date -Format 'HH:mm:ss'), $u, $(if ($null -ne $realPid) { $realPid } else { '未知' }))
    } else {
        Write-Host ("[{0}] {1}: NOT READY after {2}s — 看 {3}\{1}.out.log / .err.log" -f (Get-Date -Format 'HH:mm:ss'), $u, $timeout, $LogDir)
        $failed += $u
    }
}

Clear-Env @('OBS_INGEST_TOKEN')

if ($DryRun) {
    Write-Host ("[{0}] 干跑结束：未启动任何进程。" -f (Get-Date -Format 'HH:mm:ss'))
    exit 0
}
if ($failed.Count -gt 0) {
    Write-Host ("[{0}] 未就绪单元：{1}" -f (Get-Date -Format 'HH:mm:ss'), ($failed -join ', '))
    if ($Detached) { Stop-Transcript -ErrorAction SilentlyContinue | Out-Null }
    exit 1
}
Write-Host ("[{0}] 全部就绪。入口：观测 http://127.0.0.1:{1}  手机银行 http://127.0.0.1:{2} / http://127.0.0.1:{3}" -f (Get-Date -Format 'HH:mm:ss'), $ObsUiPort, $UiSpringPort, $UiJiuwenPort)
if ($Detached) { Stop-Transcript -ErrorAction SilentlyContinue | Out-Null }
exit 0
