<#
.SYNOPSIS
  启动 AI 业务可观测全栈服务（后台 Collector/Prometheus/backend/Agent + 前台 frontend）
.DESCRIPTION
  按 demo-prom 或 demo-sql profile 启动全栈。具备三项健壮性能力：
    1) 启动前探测：若组件端口已就绪则 [SKIP] 跳过，不中断程序（-Force 时改为强制重启该组件）；
    2) 失败不中断：组件探活超时或秒退只记录失败并继续拉起后续组件，结尾汇总失败清单，
       有失败时以退出码 2 结束（全失败/部分失败均为 2，全部成功为 0）；
    3) 选择性启动：通过 -Component 只启动指定组件（如 agent），便于单独拉起主 Agent。
  -Force 强制模式（restart 脚本使用）：端口已被占用时不再跳过，而是终止白名单内
  (java/javax/javaw/node/otelcol-contrib/prometheus/cmd) 的占用进程后照常启动；
  白名单外进程占用端口则该组件记为失败，不影响其他组件。
  Agent 可选（需要 LLM API Key 或走规则模式）；不带 Agent 也能验证可观测基础设施。
.PARAMETER Profile
  prom（默认）或 sql。prom 启动 Prometheus 热层；sql 仅用 SQL 权威路径。
.PARAMETER Force
  强制模式：已在运行的组件也终止后重启（不再 SKIP）；配合 restart 脚本实现真全栈重启。
.PARAMETER Component
  all（默认）/ collector / prometheus / backend / agent / frontend。
  all 会启动全部；选单组件时只启动该组件（agent 不受 -StartAgent 限制）。
.PARAMETER StartAgent
  在 -Component all 模式下是否启动主应用 Agent（端口 8080）。默认 $true。
.PARAMETER AgentApiKey
  覆盖 LLM API Key（写入 DOMAIN_API_KEY 等 10 个环境变量）。
  不提供则沿用 application.yml 里 models.*.api-key 的默认值；只有 yml 默认值也为空时才会启动失败
  （ModelConfig.requireCredential 抛 IllegalStateException），并非「退化为规则模式」。
#>
param(
  [ValidateSet('prom','sql')][string]$Profile = 'prom',
  [ValidateSet('all','collector','prometheus','backend','agent','frontend')][string]$Component = 'all',
  [switch]$StartAgent = $true,
  [string]$AgentApiKey = $env:SENSENOVA_API_KEY,
  [switch]$Force,
  [switch]$IncrementalBuild
)

$ErrorActionPreference = 'Stop'

# 按 profile 预设指标查询源环境变量，确保「选择性启动」（如只拉 Agent）时组件也能拿到正确配置
if ($Profile -eq 'prom') {
  $env:OBS_METRIC_QUERY_SOURCE = 'prometheus'
  $env:OBS_PROMETHEUS_ENABLED  = 'true'
  $env:OBS_PROMETHEUS_URL      = 'http://127.0.0.1:9091'
} else {
  $env:OBS_METRIC_QUERY_SOURCE = 'sql'
  $env:OBS_PROMETHEUS_ENABLED  = 'false'
}

$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$obs = Join-Path $root 'observability'
$tokenFile = Join-Path $obs 'backend\data\obs-ingest-token.txt'
if ([string]::IsNullOrWhiteSpace($env:OBS_INGEST_TOKEN) -and (Test-Path $tokenFile)) {
  $env:OBS_INGEST_TOKEN = (Get-Content -Path $tokenFile -Raw).Trim()
}
$logDir = Join-Path $root 'output\audit\observability\stack-logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$pidFile = Join-Path $logDir 'stack-pids.json'

$script:pids = @{}
$script:lastProc = $null
$script:lastOut = $null
$script:lastErr = $null
$script:componentSkip = $false
$script:failedComponents = @()

# ── 组件健康探针定义（含监听端口，用于跳过时反查 PID） ──
$probes = @{
  collector  = @{ Port = 13133; Url = 'http://127.0.0.1:13133/health';      Text = 'Server available|ok|healthy'; JsonPath = $null; JsonVal = $null }
  prometheus = @{ Port = 9091;  Url = 'http://127.0.0.1:9091/-/ready';      Text = $null;                        JsonPath = $null; JsonVal = $null }
  backend    = @{ Port = 9092;  Url = 'http://127.0.0.1:9092/actuator/health'; Text = $null;                     JsonPath = 'status'; JsonVal = 'UP' }
  agent      = @{ Port = 8080;  Url = 'http://127.0.0.1:8080/actuator/health'; Text = $null;                     JsonPath = 'status'; JsonVal = 'UP' }
  frontend   = @{ Port = 8765;  Url = 'http://127.0.0.1:8765/';             Text = $null;                        JsonPath = $null; JsonVal = $null }
}

function ShouldStart {
  param([string]$Key)
  if ($Component -eq 'all') {
    if ($Key -eq 'agent')     { return $StartAgent }
    if ($Key -eq 'prometheus'){ return ($Profile -eq 'prom') }
    return $true
  }
  return ($Component -eq $Key)
}

function Test-ReadyOnce {
  param([hashtable]$Probe)
  # 用 .NET TcpClient 做端口连通性检测：硬超时 2s，绝不挂起，且不受系统代理对 localhost 的干扰
  $tcp = $null
  try {
    $tcp = New-Object System.Net.Sockets.TcpClient
    $ar = $tcp.BeginConnect('127.0.0.1', [int]$Probe.Port, $null, $null)
    if ($ar.AsyncWaitHandle.WaitOne(2000) -and $tcp.Connected) { return $true }
    return $false
  } catch { return $false }
  finally { if ($tcp) { try { $tcp.Close() } catch { } } }
}

function Wait-Ready {
  param([string]$Name, [hashtable]$Probe, [int]$TimeoutSec = 60)
  $deadline = (Get-Date).AddSeconds($TimeoutSec)
  while ((Get-Date) -lt $deadline) {
    if (Test-ReadyOnce -Probe $Probe) { Write-Host "  [READY] $Name " -ForegroundColor Green; return $true }
    Start-Sleep -Milliseconds 1000
  }
  Write-Host "  [TIMEOUT] $Name 未在 ${TimeoutSec}s 内就绪" -ForegroundColor Yellow
  return $false
}

# netstat -ano 解析端口监听进程（本沙箱 Get-NetTCPConnection 会挂起，与 stop 脚本保持一致）
function Get-ListeningPids([int]$Port) {
  $pids = @()
  foreach ($line in (netstat -ano | Select-String (':{0}\s.*LISTENING' -f $Port))) {
    $cols = ($line.ToString().Trim() -split '\s+')
    $maybePid = $cols[-1]
    if ($maybePid -match '^\d+$') { $pids += [int]$maybePid }
  }
  return ($pids | Sort-Object -Unique)
}

# 从 yml 中提取 models.*.api-key 占位符 ${ENV_NAME:默认值} 的非空默认值，返回 @{ 环境变量名=key }。
# 背景：application.yml 已去除真实 key（仅剩 ${ENV:} 空默认占位），真实 key 保存在
# config\snapshots\application - Copy.yml（2026-09-18 由 src\main\resources 移出归档；
# 该目录及其旧的 resources 路径均已 gitignore，pom 亦排除出构建产物）。
# 未显式传 -AgentApiKey 时由此兜底注入，避免 Agent 因
# ModelConfig.requireCredential 启动失败。key 值绝不打印/落盘。
function Get-AgentApiKeysFromYml {
  param([string]$Path)
  $result = @{}
  if (-not (Test-Path -LiteralPath $Path)) { return $result }
  foreach ($line in (Get-Content -LiteralPath $Path)) {
    if ($line -match 'api-key:\s*\$\{([A-Za-z0-9_]+):([^}]*)\}') {
      $envName = $matches[1]
      $val = $matches[2].Trim()
      if ($val) { $result[$envName] = $val }
    }
  }
  return $result
}

# -Force 模式：终止白名单内的端口占用者并等待端口释放；白名单外进程占用则返回 $false
function Force-FreePort {
  param([int]$Port, [string]$Name)
  $allow = @('java','javax','javaw','node','otelcol-contrib','prometheus','cmd')
  foreach ($opid in (Get-ListeningPids -Port $Port)) {
    $proc = Get-Process -Id $opid -ErrorAction SilentlyContinue
    if (-not $proc) { continue }
    if ($allow -notcontains $proc.ProcessName) {
      Write-Host "  [FORCED][KEEP] $Name 端口 $Port 被 PID=$opid ($($proc.ProcessName)) 占用，不在白名单，不终止" -ForegroundColor Yellow
      return $false
    }
    try {
      Stop-Process -Id $opid -Force -ErrorAction Stop
      Write-Host "  [FORCED] $Name 已强制终止旧实例 PID=$opid ($($proc.ProcessName))" -ForegroundColor Yellow
    } catch {
      Write-Host "  [WARN] 强制终止 PID=$opid 失败: $($_.Exception.Message)" -ForegroundColor Yellow
    }
  }
  $deadline = (Get-Date).AddSeconds(10)
  while ((Get-Date) -lt $deadline) {
    if ((Get-ListeningPids -Port $Port).Count -eq 0) { return $true }
    Start-Sleep -Milliseconds 500
  }
  return ((Get-ListeningPids -Port $Port).Count -eq 0)
}

function Start-Bg {
  param([string]$Name, [string]$FilePath, [string[]]$Arguments, [string]$WorkingDirectory, [hashtable]$EnvVars = @{})
  # 按次时间戳日志：避免旧实例句柄未释放导致的 Access denied（曾踩坑），并保留历次运行日志
  $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
  $outLog = Join-Path $logDir "$Name.$stamp.log"
  $errLog = Join-Path $logDir "$Name.$stamp.err.log"

  foreach ($k in $EnvVars.Keys) { Set-Item -Path "env:$k" -Value $EnvVars[$k] }

  $splat = @{
    FilePath               = $FilePath
    ArgumentList           = $Arguments
    RedirectStandardOutput = $outLog
    RedirectStandardError  = $errLog
    WindowStyle            = 'Hidden'
    PassThru               = $true
  }
  if ($WorkingDirectory) { $splat.WorkingDirectory = $WorkingDirectory }
  $p = Start-Process @splat

  $script:lastProc = $p
  $script:lastOut  = $outLog
  $script:lastErr  = $errLog
  $script:pids[$Name] = $p.Id
  Write-Host "  [START] $Name (PID=$($p.Id)) -> $outLog"
  return $p
}

function Register-Failure {
  param([string]$Name, [string]$Reason = '', [string]$OutLog = '', [string]$ErrLog = '')
  Write-Host "`n[✗] 启动失败: $Name" -ForegroundColor Red
  if ($Reason) { Write-Host "  原因         : $Reason" -ForegroundColor Red }
  Write-Host "  标准输出日志 : $OutLog" -ForegroundColor Red
  Write-Host "  错误日志     : $ErrLog" -ForegroundColor Red
  if ($ErrLog -and (Test-Path $ErrLog)) {
    Write-Host "  ---- $ErrLog 尾部（最近 25 行） ----" -ForegroundColor Yellow
    Get-Content $ErrLog -Tail 25 | ForEach-Object { Write-Host "    $_" }
  }
  if ($OutLog -and (Test-Path $OutLog)) {
    Write-Host "  ---- $OutLog 尾部（最近 15 行） ----" -ForegroundColor Yellow
    Get-Content $OutLog -Tail 15 | ForEach-Object { Write-Host "    $_" }
  }
  # 记录失败但不中断：继续拉起后续组件，结尾统一汇总并决定退出码
  $script:failedComponents += $Name
  try {
    $script:pids | ConvertTo-Json | Set-Content $pidFile
  } catch { }
}

function Start-Component {
  param([string]$Key, [string]$Name, [hashtable]$Probe, [int]$TimeoutSec, [scriptblock]$Action)
  $script:componentSkip = $false
  $script:lastProc = $null

  if (-not (ShouldStart $Key)) {
    Write-Host "  [SKIP] $Name（未选择：Component=$Component）" -ForegroundColor DarkGray
    return
  }

  # 已运行检测：
  #   非 Force：端口已就绪则跳过，不中断（Prometheus 另有配置新于进程时自动重启）
  #   Force：强制重启——终止白名单内占用者后照常启动，不再跳过任何组件
  # 注意：不在此反查 PID（Get-NetTCPConnection 在本沙箱环境会挂起）；stop 脚本按进程名兜底清理
  if (Test-ReadyOnce -Probe $Probe) {
    if ($Force) {
      if (-not (Force-FreePort -Port $Probe.Port -Name $Name)) {
        Register-Failure -Name $Name -Reason "端口 $($Probe.Port) 被白名单外进程占用，无法强制释放" -OutLog $script:lastOut -ErrLog $script:lastErr
        return
      }
    } else {
      $reloadStalePrometheus = $false
      if ($Key -eq 'prometheus') {
        $rulesFile = Join-Path $obs 'prometheus\recording-rules.yml'
        $promYml = Join-Path $obs 'prometheus\prometheus.yml'
        $promProc = Get-Process -Name 'prometheus' -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($promProc) {
          $stale = $false
          if (Test-Path -LiteralPath $rulesFile) {
            $rulesMtime = (Get-Item -LiteralPath $rulesFile).LastWriteTime
            if ($promProc.StartTime -lt $rulesMtime) { $stale = $true }
          }
          if ((Test-Path -LiteralPath $promYml) -and ($promProc.StartTime -lt (Get-Item -LiteralPath $promYml).LastWriteTime)) {
            $stale = $true
          }
          if ($stale) {
            Write-Host "  [RESTART] Prometheus 进程启动于 $($promProc.StartTime.ToString('yyyy-MM-dd HH:mm:ss'))，早于规则/配置文件，停止旧进程并重新加载。" -ForegroundColor Yellow
            Stop-Process -Id $promProc.Id -Force -ErrorAction SilentlyContinue
            $deadline = (Get-Date).AddSeconds(15)
            while ((Get-Date) -lt $deadline) {
              if (-not (Test-ReadyOnce -Probe $Probe)) { break }
              Start-Sleep -Milliseconds 300
            }
            $reloadStalePrometheus = $true
          }
        }
      }
      if (-not $reloadStalePrometheus) {
        Write-Host "  [SKIP] $Name 已在运行（端口 $($Probe.Port) 就绪），跳过启动" -ForegroundColor Cyan
        return
      }
    }
  }

  # 启动
  & $Action
  if ($script:componentSkip) { return }  # Action 内部决定跳过（如二进制缺失）

  # 启动后 2s 检测是否秒退（崩溃）
  Start-Sleep -Seconds 2
  if ($script:lastProc -and $script:lastProc.HasExited) {
    Register-Failure -Name $Name -OutLog $script:lastOut -ErrLog $script:lastErr
    return
  }

  # 等待就绪；超时则记为失败，继续后续组件
  $ok = Wait-Ready -Name $Name -Probe $Probe -TimeoutSec $TimeoutSec
  if (-not $ok) {
    Register-Failure -Name $Name -OutLog $script:lastOut -ErrLog $script:lastErr
  }
}

Write-Host "`n===== 启动可观测全栈 (profile=$Profile, component=$Component) =====" -ForegroundColor Cyan

# ── 1. Collector ──
$collectorExe = Join-Path $obs 'otelcol-contrib.exe'
$collectorCfg = Join-Path $obs 'otel-collector\config-demo.yaml'
Start-Component -Key 'collector' -Name 'otel-collector' -Probe $probes.collector -TimeoutSec 30 -Action {
  if (Test-Path $collectorExe) {
    Start-Bg -Name 'otel-collector' -FilePath $collectorExe -Arguments @('--config', $collectorCfg) -WorkingDirectory $obs
  } else {
    Write-Host "  [SKIP] Collector 二进制不存在: $collectorExe" -ForegroundColor Yellow
    $script:componentSkip = $true
  }
}

# ── 2. Prometheus（仅 demo-prom） ──
$promExe = Join-Path $obs 'prometheus-3.14.0.windows-386\prometheus.exe'
$promCfg = Join-Path $obs 'prometheus\prometheus.yml'
Start-Component -Key 'prometheus' -Name 'prometheus' -Probe $probes.prometheus -TimeoutSec 20 -Action {
  if (Test-Path $promExe) {
    Start-Bg -Name 'prometheus' -FilePath $promExe `
      -Arguments @('--config.file', $promCfg, '--web.listen-address', '127.0.0.1:9091') -WorkingDirectory $obs
    $env:OBS_METRIC_QUERY_SOURCE = 'prometheus'
    $env:OBS_PROMETHEUS_ENABLED = 'true'
    $env:OBS_PROMETHEUS_URL = 'http://127.0.0.1:9091'
  } else {
    Write-Host "  [SKIP] Prometheus 二进制不存在: $promExe" -ForegroundColor Yellow
    $script:componentSkip = $true
  }
}
if ($Profile -eq 'sql') {
  $env:OBS_METRIC_QUERY_SOURCE = 'sql'
  $env:OBS_PROMETHEUS_ENABLED = 'false'
}

# ── 3. backend ──
$backendMvnw = Join-Path $obs 'backend\mvnw.cmd'
$backendDir = Join-Path $obs 'backend'
$backendEnv = @{
  'OBS_METRIC_QUERY_SOURCE' = $env:OBS_METRIC_QUERY_SOURCE
  'OBS_PROMETHEUS_ENABLED'  = $env:OBS_PROMETHEUS_ENABLED
}

# ★ 2026-10-09 统一观测库（唯一库）：标准栈与手工栈共用同一个 H2 文件
#   observability/backend/data/observability，不再各用一份（手工栈原用
#   tmp/test/jiuwen-manual-durable/db/observability）。两个库并存会导致
#   「同一个用户名/口令在 A 栈能登、在 B 栈报『用户名或密码错误』」的假故障。
#   两点必须同时做对：
#     1) URL 用**绝对路径**——AUTO_SERVER 按数据库路径散列 TCP 端口，相对路径与
#        绝对路径算出不同端口，另一进程就找不到服务端，退化成 The file is locked；
#     2) 显式 AUTO_SERVER=TRUE——允许后到的进程（手工栈 / H2 Shell 播种账号）附着，
#        否则必须停掉栈才能写库。
$sharedDbPath = ((Join-Path $obs 'backend\data\observability') -replace '\\', '/')
$backendEnv['SPRING_DATASOURCE_URL'] = "jdbc:h2:file:${sharedDbPath};MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE"
if (-not [string]::IsNullOrWhiteSpace($env:OBS_INGEST_TOKEN)) {
  $backendEnv['OBS_INGEST_TOKEN'] = $env:OBS_INGEST_TOKEN
}
if (-not [string]::IsNullOrWhiteSpace($env:OBS_BOOTSTRAP_ADMIN_USERNAME)) {
  $backendEnv['OBS_BOOTSTRAP_ADMIN_USERNAME'] = $env:OBS_BOOTSTRAP_ADMIN_USERNAME
}
if (-not [string]::IsNullOrWhiteSpace($env:OBS_BOOTSTRAP_ADMIN_PASSWORD)) {
  $backendEnv['OBS_BOOTSTRAP_ADMIN_PASSWORD'] = $env:OBS_BOOTSTRAP_ADMIN_PASSWORD
}
if ($env:OBS_PROMETHEUS_URL) { $backendEnv['OBS_PROMETHEUS_URL'] = $env:OBS_PROMETHEUS_URL }

# ★ 防误设防线（2026-10-10）：observability.retention.days 设正值会真的删除历史数据
#   （2026-10-09 曾以 retention=7 清掉 spans/metric_fact/logs 共 107,246 行，不可逆）。
#   本脚本自身从不设置该值，但 Start-Process 会继承调用方 shell 的环境变量——其它
#   会话/AI 若 export 过 OBS_RETENTION_DAYS，后端进程会原样吃进去。这里一律强制归 0：
#   既有正值先告警再覆盖，未设置则显式写入，保证后端拿到的永远是 0（永久保留）。
$requestedRetention = $env:OBS_RETENTION_DAYS
if (-not [string]::IsNullOrWhiteSpace($requestedRetention) -and
    $requestedRetention -match '^\d+$' -and [int]$requestedRetention -gt 0) {
  Write-Host "  [GUARD] 检测到外部 OBS_RETENTION_DAYS=$requestedRetention（正值会永久删除历史数据），已强制归 0" -ForegroundColor Red
}
$env:OBS_RETENTION_DAYS = '0'
$backendEnv['OBS_RETENTION_DAYS'] = '0'
# 就绪窗口 240s：实测冷启动约 150s（5s 启动清理 + 10s Web 容器初始化 + 95 项目录装载/SLO 校验），
# 原先的 120s 会把"已就绪但要等 150s"误判成 [TIMEOUT] 并计入失败汇总。见设计 28 §6 Q11。
#
# 76 接线：迭代期用 -IncrementalBuild 复用固定构建目录（实测 130s -> 21s）。
# 默认不传 => 落到新的时间戳目录 => 全量，与 AGENTS.md §5 签收口径一致；
# 该固定目录与 mvnw test 的固定目录分离，避免 classes/test-classes 混用。
$backendBuildArgs = @()
if ($IncrementalBuild) {
  $stackBuildDir = (Join-Path $root 'tmp/test/maven-targets/stack-incremental/observability-backend') -replace '\\', '/'
  $backendBuildArgs = @("-Dobservability.build.dir=$stackBuildDir")
  Write-Host "  [BUILD] 复用构建目录（增量编译）：$stackBuildDir" -ForegroundColor Cyan
}
Start-Component -Key 'backend' -Name 'obs-backend' -Probe $probes.backend -TimeoutSec 240 -Action {
  Start-Bg -Name 'obs-backend' -FilePath $backendMvnw `
    -Arguments (@('-q', 'spring-boot:run', '-Dspring-boot.run.arguments=--server.port=9090') + $backendBuildArgs) `
    -WorkingDirectory $backendDir -EnvVars $backendEnv
}

# ── 4. Agent（可选 / 可单独启动） ──
if ((ShouldStart 'agent')) {
  $agentMvnw = Join-Path $root 'mvnw.cmd'
  $otelAgent = Join-Path $obs 'opentelemetry-javaagent.jar'
  # Java agent 2.x 默认协议是 http/protobuf（4318）。只写 4317 会把 HTTP 打到 gRPC 端口，
  # 表现为 Failed to export spans/metrics/logs，而 collector health/4317 监听仍显示正常。
  # 路径无空格，不要给 javaagent 路径单独套引号；但必须把整个
  # `spring-boot.run.jvmArguments` 属性包成一个带引号的 Start-Process 参数。
  # 否则 ArgumentList 会按空格拆开，只有第一个 javaagent 参数能传到 forked JVM，
  # 其余 `-Dotel.*` 会落到 Maven CLI，应用进程实际看不到这些开关。
  $jvmArgs = "-javaagent:$otelAgent -Dotel.service.name=mobile-ai-bank-agent -Dotel.exporter.otlp.protocol=http/protobuf -Dotel.exporter.otlp.endpoint=http://127.0.0.1:4318 -Dotel.metrics.exporter=otlp -Dotel.logs.exporter=otlp -Dotel.instrumentation.runtime-telemetry.enabled=false"
  $jvmArgumentsProperty = '-Dspring-boot.run.jvmArguments="{0}"' -f $jvmArgs
  # 模型 API Key 解析：显式 -AgentApiKey 优先；否则从配置快照兜底提取。
  # application.yml 现已不含真实 key（${ENV:} 空默认占位），不注入时 Agent 会在
  # ModelConfig.requireCredential 处抛 IllegalStateException 导致启动失败。
  # ★ 2026-09-18：含明文密钥的快照已从 src\main\resources 归档到 config\snapshots\
  #   （两处均已 gitignore，pom 亦排除出构建产物）。这里按候选顺序取第一个**存在**的文件：
  #   Get-AgentApiKeysFromYml 在路径不存在时**静默返回空表**，若只改路径而不加候选兜底，
  #   文件一旦再次搬家就只会打一行 WARN、然后 Agent 起不来 —— 症状离根因很远。
  $script:agentKeyEnv = @{}
  if ($AgentApiKey) {
    Write-Host "  [INFO] 已传 -AgentApiKey：将覆盖 application.yml 中 models.*.api-key"
  } else {
    # 候选只放「同一份 key 快照的两个位置」。刻意**不**把 application - 0917.yml
    # 之类列进来：实测它只有 1 个非空 key，回落到它会打成 [INFO] 已提取 1 个 而跳过
    # 下面的完整性 WARN ⇒ 变成「部分注入」的静默失败。
    $snapshotCandidates = @(
      (Join-Path $root 'config\snapshots\application - Copy.yml'),
      (Join-Path $root 'src\main\resources\application - Copy.yml')
    )
    $copyYml = $null
    foreach ($cand in $snapshotCandidates) {
      if (Test-Path -LiteralPath $cand) { $copyYml = $cand; break }
    }
    if (-not $copyYml) { $copyYml = $snapshotCandidates[0] }
    $script:agentKeyEnv = Get-AgentApiKeysFromYml -Path $copyYml
    if ($script:agentKeyEnv.Count -gt 0) {
      Write-Host ("  [INFO] 未传 -AgentApiKey：已从 {0} 提取 {1} 个模型 API Key（不回显），将注入对应环境变量" -f $copyYml, $script:agentKeyEnv.Count) -ForegroundColor DarkCyan
      # 10 = 上面 -AgentApiKey 分支枚举的模型 key 个数。少于它说明快照不完整，
      # 只注入一部分会表现为「Agent 起来了但部分意图调不通」，必须显式说出来。
      if ($script:agentKeyEnv.Count -lt 10) {
        Write-Host ("  [WARN] 只提取到 {0}/10 个模型 API Key，快照可能不完整；缺的请用 -AgentApiKey 显式传入（否则对应意图会调不通）" -f $script:agentKeyEnv.Count) -ForegroundColor Yellow
      }
    } else {
      Write-Host ("  [WARN] 未传 -AgentApiKey 且未能从 {0} 提取到 key（文件缺失或占位符无默认值），Agent 可能启动失败" -f $copyYml) -ForegroundColor Yellow
    }
  }
  # 20260829: mvnw spring-boot:run 含编译，实测从启动到就绪约 191s，原 180s 会误判失败并杀掉已启动的进程，放宽到 300s
  Start-Component -Key 'agent' -Name 'mobile-agent' -Probe $probes.agent -TimeoutSec 300 -Action {
    $agentEnv = @{
      'OBS_METRIC_QUERY_SOURCE' = $env:OBS_METRIC_QUERY_SOURCE
      'SPRING_PROFILES_ACTIVE' = 'dev'
      'SERVER_PORT' = '8080'
      'OBSERVABILITY_RAG_REFERENCE_ENABLED' = 'true'
      'OBSERVABILITY_E2E_FORCE_ERROR_TOKEN' = '__e2e006_provider_error__'
    }
    if ($env:CHAT_BASE_URL) {
      $agentEnv['CHAT_BASE_URL'] = $env:CHAT_BASE_URL
      Write-Host "  [INFO] 已透传 CHAT_BASE_URL=$($env:CHAT_BASE_URL)（用于故障注入，勿用于日常联调）" -ForegroundColor Yellow
    }
    if ($AgentApiKey) {
      foreach ($k in @('DOMAIN_API_KEY','CONTEXT_API_KEY','INTENT_API_KEY','PARAM_EXTRACT_API_KEY','CHAT_API_KEY','WEALTH_INTERPRET_API_KEY','WEALTH_PURCHASE_API_KEY','ORCH_PLANNER_API_KEY','ORCH_API_KEY','DECOMPOSE_API_KEY')) {
        $agentEnv[$k] = $AgentApiKey
      }
    } elseif ($script:agentKeyEnv.Count -gt 0) {
      foreach ($k in $script:agentKeyEnv.Keys) { $agentEnv[$k] = $script:agentKeyEnv[$k] }
    }
    Start-Bg -Name 'mobile-agent' -FilePath $agentMvnw `
      -Arguments @('-q', 'spring-boot:run', $jvmArgumentsProperty) `
      -WorkingDirectory $root -EnvVars $agentEnv
  }
} else {
  Write-Host "  [SKIP] 主应用 Agent（-StartAgent:`$false 或 Component≠all/agent）"
}

# ── 5. frontend ──
$frontendDir = Join-Path $obs 'frontend'
Start-Component -Key 'frontend' -Name 'frontend' -Probe $probes.frontend -TimeoutSec 30 -Action {
  $nodeExe = 'node'
  $npxCmd = 'node_modules/vite/bin/vite.js'
  # 本机是"独立端口"形态（非 nginx 路径前缀）：UI base 显式声明为根路径，与手工栈脚本写法一致。
  # 云端 /obs/ 由 vite build --base=/obs/ 注入，与本开发服务器无关。
  $env:VITE_BASE = '/'
  Start-Bg -Name 'frontend' -FilePath $nodeExe -Arguments @($npxCmd, '--host', '127.0.0.1', '--port', '8765') `
    -WorkingDirectory $frontendDir
}

# ── 汇总 ──
$hasFailure = ($script:failedComponents.Count -gt 0)
if ($hasFailure) {
  Write-Host "`n===== 启动完成（部分组件失败）=====" -ForegroundColor Red
  foreach ($f in $script:failedComponents) { Write-Host "  [✗] 失败: $f" -ForegroundColor Red }
} else {
  Write-Host "`n===== 全栈启动完成 =====" -ForegroundColor Green
}
Write-Host "  Collector    : http://127.0.0.1:13133/health"
if ($Profile -eq 'prom') { Write-Host "  Prometheus   : http://127.0.0.1:9091/-/ready" }
Write-Host "  backend      : http://127.0.0.1:9092/actuator/health"
Write-Host "  Agent        : http://127.0.0.1:8080/actuator/health (POST /api/bank/chat?sessionId=xxx)"
Write-Host "  frontend     : http://127.0.0.1:8765/  (VITE_BASE=/ 根路径)"
Write-Host "  日志目录      : $logDir"

try {
  $script:pids | ConvertTo-Json | Set-Content $pidFile
  Write-Host "  PID 清单      : $pidFile"
} catch {
  Write-Host "  [WARN] PID 清单写入失败(沙箱锁定,不影响运行): $($_.Exception.Message)" -ForegroundColor Yellow
}
Write-Host ""

# 强制退出，确保后台任务上报完成（服务进程为 Start-Process 派生的独立进程，不会被杀死）
if ($hasFailure) { [Environment]::Exit(2) }
[Environment]::Exit(0)
