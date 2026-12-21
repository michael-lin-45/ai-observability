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
  在 -Component all 模式下是否启动主应用 Agent（端口 8080）。默认 $false。
.PARAMETER 模型配置
  本脚本不接收、不注入任何密钥/端点/模型参数。全部由 config\application-local.yml 提供
  （已 gitignore，被 spring.config.import 自动导入），同名项可被环境变量覆盖。
  起 Agent 前只做一次只读自检：缺配置就告警并指路，不猜、不兜底到别的文件。
#>
param(
  [ValidateSet('prom','sql')][string]$Profile = 'prom',
  [ValidateSet('all','collector','prometheus','backend','agent','frontend')][string]$Component = 'all',
  [Obsolete('Legacy Agent launch requires a full repository checkout.')][switch]$StartAgent,
  [switch]$Force,
  [switch]$IncrementalBuild, # compatibility: standard target is incremental
  [switch]$CleanBuild,
  [switch]$SkipBuild,
  [string]$BackendJar,
  [string]$AgentMaven,
  [string]$AgentJar,
  [string]$AgentWorkingDirectory,
  [string]$AgentLocalConfig,
  [string]$BackendUri = 'http://127.0.0.1:9090'
)

$ErrorActionPreference = 'Stop'

$obs = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'StackPorts.ps1')
$stackPorts = Get-StackPorts
if ($env:OBS_STACK_PORT_OFFSET) {
  $localUri = "http://127.0.0.1:$($stackPorts.Api)"
  if ($PSBoundParameters.ContainsKey('BackendUri') -and $BackendUri -ne $localUri) {
    throw 'BackendUri conflicts with OBS_STACK_PORT_OFFSET'
  }
  $BackendUri = $localUri
}

$root = Split-Path -Parent $obs
$logDir = if ($env:OBS_STACK_LOG_DIR) { [IO.Path]::GetFullPath($env:OBS_STACK_LOG_DIR) } else {
  Join-Path $obs '.run/stack-logs'
}


# ── 阶段 0：启动前预检（设计 81 §4.3）──
# 顺序强制：令牌文件 → 目标身份 → 进程身份 → 后端是否真的接受该令牌；
# 全部通过之前不创建日志目录、不写 PID/身份状态、不种账号、不接共享库、不启动任何组件。
$preflightModule = Join-Path $PSScriptRoot 'IngestLaunchPreflight.ps1'
if (-not (Test-Path -LiteralPath $preflightModule)) {
  Write-Host "[✗] 缺少预检模块：$preflightModule" -ForegroundColor Red
  [Environment]::Exit(2)
}
. $preflightModule

# 终止决策模块：把「能不能停」做成可单测的纯逻辑，供 Force-FreePort 使用
$stopDecisionModule = Join-Path $PSScriptRoot 'IngestStopDecision.ps1'
if (-not (Test-Path -LiteralPath $stopDecisionModule)) {
  Write-Host "[✗] 缺少终止决策模块：$stopDecisionModule" -ForegroundColor Red
  [Environment]::Exit(2)
}
. $stopDecisionModule

function Test-PortListening([int]$Port) {
  $client = $null
  try {
    $client = [System.Net.Sockets.TcpClient]::new()
    $ar = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
    if (-not $ar.AsyncWaitHandle.WaitOne(1500)) { return $false }
    return $client.Connected
  } catch { return $false }
  finally { if ($client) { try { $client.Close() } catch { } } }
}

$identityFile = Join-Path $logDir 'stack-identities.json'
# 本次允许强制终止的身份清单（预检通过后填充）；为空时 -Force 不终止任何进程
$script:ApprovedIdentities = @()
$launchContext = $null
$envPrevious = $null
$targetRunning = $false
$startsBackend = ($Component -eq 'all' -or $Component -eq 'backend')
try {
  $targetUri = Assert-IngestBackendUri -BackendUri $BackendUri
  $targetRunning = Test-PortListening -Port $targetUri.Port
  $identities = @()
  if ($targetRunning) {
    $recorded = Read-IngestIdentityState -StatePath $identityFile
    if ($null -eq $recorded -or @($recorded).Count -eq 0) {
      throw "INGEST_TARGET_INVALID (端口 $($targetUri.Port) 有监听但无身份记录；本脚本不接管未知实例)"
    }
    $identities = @($recorded)
  }
  $launchContext = New-IngestLaunchContext -RepoRoot $obs -Action 'Start' -BackendUri $BackendUri `
    -CredentialMode 'Shared' -ExpectedProcesses $identities -TargetRunning:$targetRunning
  if ($targetRunning) {
    $probe = Assert-IngestBackendCredential -BackendUri $BackendUri -Token $launchContext.TokenSnapshot.Value -TimeoutSeconds 3
    Write-Host ("  [PREFLIGHT] 已识别在跑实例，后端接受权威凭据（code={0} parsed={1}）" -f $probe.Code, $probe.Parsed) -ForegroundColor Green
  } elseif (-not $startsBackend) {
    # 只拉发送器却不启动后端：无法证明目标接受值 ⇒ 失败关闭（不能把事件发给未证明的目标）
    throw "INGEST_TARGET_UNVERIFIED (component=$Component 不启动后端，而后端端口 $($targetUri.Port) 未监听)"
  }

  . (Join-Path $PSScriptRoot 'Resolve-ObservabilityExecutable.ps1')
  $collectorExe = $null
  $promExe = $null
  if ($Component -in @('all', 'collector')) {
    $collectorExe = Resolve-ObservabilityExecutable -RepoRoot $obs `
      -RelativePath 'otelcol-contrib.exe' -OverrideVariable OBS_OTELCOL_EXE -Required:($Profile -eq 'prom')
  }
  if ($Component -eq 'prometheus' -or ($Component -eq 'all' -and $Profile -eq 'prom')) {
    $promExe = Resolve-ObservabilityExecutable -RepoRoot $obs `
      -RelativePath 'prometheus-3.14.0.windows-386/prometheus.exe' -OverrideVariable OBS_PROMETHEUS_EXE -Required
  }
  $envPrevious = Set-IngestTokenEnvironment -Token $launchContext.TokenSnapshot.Value

  # -Force 只能处置本次预检核准过的实例：把已核验 PID 写入脚本作用域
  $script:ApprovedIdentities = @($launchContext.VerifiedProcesses)
} catch {
  Write-Host "[✗] 启动前检查失败，未启动任何组件：$($_.Exception.Message)" -ForegroundColor Red
  if ($null -ne $launchContext) { try { Close-IngestLaunchContext -Context $launchContext } catch { } }
  [Environment]::Exit(2)
}

# 按 profile 预设指标查询源环境变量，确保「选择性启动」（如只拉 Agent）时组件也能拿到正确配置
if ($Profile -eq 'prom') {
  $env:OBS_METRIC_QUERY_SOURCE = 'prometheus'
  $env:OBS_PROMETHEUS_ENABLED  = 'true'
  $env:OBS_PROMETHEUS_URL      = "http://127.0.0.1:$($stackPorts.Prometheus)"
} else {
  $env:OBS_METRIC_QUERY_SOURCE = 'sql'
  $env:OBS_PROMETHEUS_ENABLED  = 'false'
}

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
  collector  = @{ Port = $stackPorts.Health; Url = "http://127.0.0.1:$($stackPorts.Health)/health";      Text = 'Server available|ok|healthy'; JsonPath = $null; JsonVal = $null }
  prometheus = @{ Port = $stackPorts.Prometheus;  Url = "http://127.0.0.1:$($stackPorts.Prometheus)/-/ready";      Text = $null;                        JsonPath = $null; JsonVal = $null }
  backend    = @{ Port = $stackPorts.Management;  Url = "http://127.0.0.1:$($stackPorts.Management)/actuator/health/readiness"; Text = $null;                     JsonPath = 'status'; JsonVal = 'UP' }
  agent      = @{ Port = $stackPorts.Agent;  Url = "http://127.0.0.1:$($stackPorts.Agent)/actuator/health"; Text = $null;                     JsonPath = 'status'; JsonVal = 'UP' }
  frontend   = @{ Port = $stackPorts.Ui;  Url = "http://127.0.0.1:$($stackPorts.Ui)/";             Text = $null;                        JsonPath = $null; JsonVal = $null }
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
  if ($Probe.JsonPath) {
    try {
      $health = Invoke-RestMethod -Uri $Probe.Url -TimeoutSec 2 -NoProxy
      return ($health.($Probe.JsonPath) -eq $Probe.JsonVal)
    } catch { return $false }
  }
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

# 只读自检：确认模型凭据有可解析的来源，并提示应改哪个文件。
# 本脚本**不再**持有「从哪个文件读 key」的知识，也不注入任何 key：
# 配置优先级由 Spring 决定（环境变量 > config/application-local.yml > application.yml 默认值）。
# 缺 key 时 Agent 会在 ModelConfig.requireCredential 处明确失败，这里的告警只是把根因提前。
function Test-ModelCredentialConfig {
  param([string]$Root)
  $local = if ($AgentLocalConfig) { (Resolve-Path -LiteralPath $AgentLocalConfig).Path } else { Join-Path $Root 'config\application-local.yml' }
  if (-not (Test-Path -LiteralPath $local)) {
    Write-Host ("  [WARN] 未找到 {0}：若环境变量也没提供 models.*.api-key，Agent 会启动失败" -f $local) -ForegroundColor Yellow
    return
  }
  $count = 0
  foreach ($line in (Get-Content -LiteralPath $local)) {
    if ($line -match '^\s*api-key:\s*(\S+)\s*$') {
      $v = $matches[1]
      if ($v -and $v -notlike '${*}') { $count++ }
    }
  }
  if ($count -ge 10) {
    Write-Host ("  [INFO] 模型配置源: {0}（{1} 个 key，值不回显）；base-url/model 由 Spring 配置决定" -f $local, $count) -ForegroundColor DarkCyan
  } elseif ($count -gt 0) {
    Write-Host ("  [WARN] {0} 只有 {1}/10 个 key；缺的槽若环境变量也没给，对应意图会调不通" -f $local, $count) -ForegroundColor Yellow
  } else {
    Write-Host ("  [WARN] {0} 未提供任何非占位 key；若环境变量也没给，Agent 会启动失败" -f $local) -ForegroundColor Yellow
  }
}

# -Force 模式：只终止「本次预检核准清单」内的端口占用者，并等待端口释放。
# 进程名不在判断依据里——同名进程也可能是别的任务；未核准一律 KEEP。
function Force-FreePort {
  param(
    [int]$Port,
    [string]$Name,
    [object[]]$ApprovedIdentities = @()
  )
  foreach ($opid in (Get-ListeningPids -Port $Port)) {
    $proc = Get-Process -Id $opid -ErrorAction SilentlyContinue
    if (-not $proc) { continue }

    # 只在核准身份记录里找；不是裸 PID 列表——PID 会复用
    $identity = @($ApprovedIdentities | Where-Object { $null -ne $_ -and [int]$_.Pid -eq [int]$opid }) | Select-Object -First 1
    if ($null -eq $identity) {
      Write-Host "  [FORCED][KEEP] $Name 端口 $Port 被 PID=$opid ($($proc.ProcessName)) 占用，不在本次核准清单，不终止" -ForegroundColor Yellow
      return $false
    }

    # 真正终止前用同一份现场值再判一次：核验后到此刻之间 PID 可能已被复用
    $decision = Test-IngestStopDecision -ProcessId $opid -Identity $identity
    if (-not $decision.Allow) {
      Write-Host "  [FORCED][KEEP] $Name 端口 $Port 的 PID=$opid 未通过终止核验（$($decision.Reason)）：$($decision.Detail)" -ForegroundColor Yellow
      return $false
    }

    try {
      Stop-Process -Id $opid -Force -ErrorAction Stop
      Write-Host "  [FORCED] $Name 已终止核准实例 PID=$opid ($($proc.ProcessName))" -ForegroundColor Yellow
    } catch {
      Write-Host "  [WARN] 终止 PID=$opid 失败: $($_.Exception.Message)" -ForegroundColor Yellow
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

  # Apply component overrides only to the child, never to later components.

  $splat = @{
    FilePath               = $FilePath
    ArgumentList           = $Arguments
    RedirectStandardOutput = $outLog
    RedirectStandardError  = $errLog
    WindowStyle            = 'Hidden'
    PassThru               = $true
  }
  if ($WorkingDirectory) { $splat.WorkingDirectory = $WorkingDirectory }
  if ($EnvVars.Count) { $splat.Environment = $EnvVars }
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
      # 核准清单由预检（IngestLaunchPreflight）产出；未接线时清单为空 ⇒ 一律不终止，属安全默认
      if (-not (Force-FreePort -Port $Probe.Port -Name $Name -ApprovedIdentities $script:ApprovedIdentities)) {
        Register-Failure -Name $Name -Reason "端口 $($Probe.Port) 的占用者不在本次核准清单内（或未提供核准清单），不终止" -OutLog $script:lastOut -ErrLog $script:lastErr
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
  try { & $Action } catch {
    Register-Failure -Name $Name -Reason $_.Exception.Message
    return
  }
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

# ── 1. backend（必须先起；就绪并通过凭据闸门后才启动发送器）──
$backendMvnw = Join-Path $obs 'backend\mvnw.cmd'
$backendDir = Join-Path $obs 'backend'
$backendEnv = @{
  'MANAGEMENT_SERVER_PORT' = [string]$stackPorts.Management
  'OBS_DEMO_SEED_SYSTEMS' = if ($env:OBS_DEMO_SEED_SYSTEMS) { $env:OBS_DEMO_SEED_SYSTEMS } elseif ($StartAgent) { 'true' } else { 'false' }
  'OBS_METRIC_QUERY_SOURCE' = $env:OBS_METRIC_QUERY_SOURCE
  'OBS_PROMETHEUS_ENABLED'  = $env:OBS_PROMETHEUS_ENABLED
  'MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED' = 'true'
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
$dataDir = if ($env:OBS_STACK_DATA_DIR) { [IO.Path]::GetFullPath($env:OBS_STACK_DATA_DIR) } else {
  Join-Path $obs 'backend/data'
}
$sharedDbPath = (Join-Path $dataDir 'observability') -replace '\\', '/'
$backendEnv['SPRING_DATASOURCE_URL'] = "jdbc:h2:file:${sharedDbPath};MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE"
if (-not [string]::IsNullOrWhiteSpace($env:OBS_INGEST_TOKEN)) {
  $backendEnv['OBS_INGEST_TOKEN'] = $env:OBS_INGEST_TOKEN
}
# Default machine collection covers all systems/frameworks. An operator can opt into an
# explicit restricted list (or NONE); human account grants remain a separate boundary.
$backendEnv['OBS_INGEST_SYSTEMS'] = if ([string]::IsNullOrWhiteSpace($env:OBS_INGEST_SYSTEMS)) { 'ALL' } else { $env:OBS_INGEST_SYSTEMS }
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
$runtimeJar = $null
$runtimeJarSha256 = $null
Start-Component -Key 'backend' -Name 'obs-backend' -Probe $probes.backend -TimeoutSec 240 -Action {
  if ($BackendJar -and $CleanBuild) { throw '-BackendJar cannot be combined with -CleanBuild.' }
  if ($SkipBuild -and $CleanBuild) { throw '-SkipBuild cannot be combined with -CleanBuild.' }
  if (-not $BackendJar -and -not $SkipBuild) {
    $buildArgs = @('-q')
    if ($CleanBuild) { $buildArgs += 'clean' }
    $buildArgs += @('package', '-DskipTests')
    Push-Location $backendDir
    try {
      & $backendMvnw @buildArgs
      if ($LASTEXITCODE -ne 0) { throw "观测后端构建失败，exit=$LASTEXITCODE" }
    } finally { Pop-Location }
  }
  $jar = if ($BackendJar) { (Resolve-Path -LiteralPath $BackendJar).Path } else {
    Join-Path $backendDir 'target/observability-backend-0.1.0-SNAPSHOT.jar'
  }
  if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) { throw "缺少构建产物：$jar" }
  if ($BackendJar) {
    $script:runtimeJar = $jar
  } else {
    $runtimeDir = Join-Path $obs '.run/obs-backend'
    New-Item -ItemType Directory -Force -Path $runtimeDir | Out-Null
    $script:runtimeJar = Join-Path $runtimeDir 'observability-backend.jar'
    Copy-Item -LiteralPath $jar -Destination $script:runtimeJar -Force
  }
  $script:runtimeJarSha256 = (Get-FileHash -LiteralPath $script:runtimeJar -Algorithm SHA256).Hash
  $java = (Get-Command java.exe -ErrorAction Stop).Source
  Start-Bg -Name 'obs-backend' -FilePath $java `
    -Arguments @('-Dh2.bindAddress=127.0.0.1', '-jar', ('"' + $script:runtimeJar + '"'), "--server.port=$($targetUri.Port)") `
    -WorkingDirectory $backendDir -EnvVars $backendEnv
}

function Write-IngestStackIdentities {
  # 只记录本轮实际启动的进程身份（PID + 可执行路径 + 启动时间）；不写环境、不写命令行。
  #
  # 1030 F-3：旧实现只记 Start-Process 返回的**包装 PID**（mvnw.cmd / cmd.exe），
  # 而真正监听端口的是它派生的 java/node 子进程。stop 脚本第二层按端口反查到子进程后，
  # 在身份表里查不到 → identity-missing → 拒停（1030 实测：script 全 4 个组件都停不掉，
  # 只能人工按 PID 杀）。因此这里补记每个组件的「真实监听者」身份：
  #   role = "<组件>-listener"，带 port；pid/path/startUtc 取现场值。
  # 包装 PID 仍保留：端口已关但宿主还活着时，stop 的孤儿清扫要用它。
  $records = @()
  if (Test-Path -LiteralPath $identityFile) {
    try {
      $document = Get-Content -Raw -LiteralPath $identityFile | ConvertFrom-Json -ErrorAction Stop
      $old = if ($document.processes) { @($document.processes) } else { @($document.identities) }
    } catch { $old = @() }
    foreach ($r in $old) {
      if (-not $r -or -not $r.role) { continue }
      # 本轮启动的组件，其旧记录（含上一轮的 listener 记录）一律作废，避免陈旧身份累积
      $baseRole = ([string]$r.role) -replace '-listener$', ''
      if ($script:pids.ContainsKey([string]$r.role) -or $script:pids.ContainsKey($baseRole)) { continue }
      $live = Get-IngestProcessIdentityRecord -ProcessId ([int]$r.pid) -Role ([string]$r.role)
      if (-not $live -or -not $r.path -or -not $r.startUtc -or
          $live.path -ne $r.path -or ([DateTimeOffset]$live.startUtc).UtcTicks -ne ([DateTimeOffset]$r.startUtc).UtcTicks) { continue }
      $records += $r
    }
  }
  foreach ($k in @($script:pids.Keys)) {
    $rec = Get-IngestProcessIdentityRecord -ProcessId $script:pids[$k] -Role $k
    if ($null -ne $rec) {
      if ($k -eq 'obs-backend' -and $runtimeJar) {
        $rec | Add-Member -NotePropertyName jarPath -NotePropertyValue $runtimeJar
        $rec | Add-Member -NotePropertyName jarSha256 -NotePropertyValue $runtimeJarSha256
      }
      $records += $rec
    }
  }
  # 真实监听者：按端口反查（netstat 解析，本沙箱 Get-NetTCPConnection 会挂起）
  foreach ($k in @($script:pids.Keys)) {
    $port = $script:listenerPortByPidKey[$k]
    if (-not $port) { continue }
    foreach ($listenPid in (Get-ListeningPids -Port $port)) {
      # 1030 五轮复核 §5.2：反查到的监听者**不等于**本轮创建的进程。必须核父链：
      #   只有「监听者=本轮 root」或「父链含本轮 root」才写成本组件 listener；
      #   否则记为 <组件>-foreign-listener（不参与停止、不贴自有身份），并告警。
      $own = Test-IngestListenerOwnership -ListenerPid $listenPid -RootPid ([int]$script:pids[$k])
      if (-not $own.owned) {
        $records += [pscustomobject][ordered]@{
          role       = "$k-foreign-listener"
          pid        = [int]$listenPid
          port       = $port
          ownership  = $own.mode
          reason     = $own.reason
          ancestry   = @($own.ancestry)
          recordedAt = (Get-Date).ToUniversalTime().ToString('o')
        }
        Write-Warning ("端口 {0} 上的 PID={1} 不是本轮 {2}（root={3}）的后代（{4}），拒绝认领" -f $port, $listenPid, $k, $script:pids[$k], $own.reason)
        continue
      }
      $rec = Get-IngestProcessIdentityRecord -ProcessId $listenPid -Role "$k-listener" -Port $port
      if ($null -ne $rec) {
        $rec | Add-Member -NotePropertyName ownership -NotePropertyValue $own.mode -Force
        $records += $rec
      }
    }
  }
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $identityFile) | Out-Null
  ([pscustomobject]@{ processes = @($records); writtenAt = (Get-Date).ToUniversalTime().ToString('o') } | ConvertTo-Json -Depth 5) |
    Set-Content -LiteralPath $identityFile -Encoding utf8
}

# stack-pids.json 的键 → 该组件的真实监听端口（与 $probes 对应）
$script:listenerPortByPidKey = @{
  'obs-backend'    = $targetUri.Port
  'otel-collector' = $stackPorts.Health
  'prometheus'     = $stackPorts.Prometheus
  'mobile-agent'   = $stackPorts.Agent
  'frontend'       = $stackPorts.Ui
}

# ── 1b. 后端凭据闸门：新后端必须「身份可核 + 实际接受权威凭据」，否则不启动任何发送器 ──
if ($startsBackend) {
  if (-not $script:pids.ContainsKey('obs-backend') -and (-not $targetRunning -or $Force)) {
    Write-Host "[✗] 后端未能启动（见上方失败清单）：不启动 Collector / Agent / 前端。" -ForegroundColor Red
    if ($null -ne $envPrevious) { Restore-IngestTokenEnvironment -Previous $envPrevious }
    if ($null -ne $launchContext) { Close-IngestLaunchContext -Context $launchContext }
    [Environment]::Exit(2)
  }
  if ($script:pids.ContainsKey('obs-backend')) {
    Write-IngestStackIdentities
  try {
    $newBackend = @(Read-IngestIdentityState -StatePath $identityFile) | Where-Object { $_.Pid -eq $script:pids['obs-backend'] }
    if ($null -eq $newBackend) { throw 'INGEST_TARGET_INVALID (new-backend-identity-not-recorded)' }
    Assert-IngestProcessIdentity -Entries @($newBackend) -Purpose 'new-backend' | Out-Null
    $probe = Assert-IngestBackendCredential -BackendUri $BackendUri -Token $launchContext.TokenSnapshot.Value -TimeoutSeconds 5
    Write-Host ("  [PREFLIGHT] 新后端（PID={0}）接受权威凭据（code={1} parsed={2} quarantined={3}）" -f $script:pids['obs-backend'], $probe.Code, $probe.Parsed, $probe.Quarantined) -ForegroundColor Green
  } catch {
    Write-Host "[✗] 新后端凭据闸门未通过，不启动发送器：$($_.Exception.Message)" -ForegroundColor Red
    if ($null -ne $envPrevious) { Restore-IngestTokenEnvironment -Previous $envPrevious }
    if ($null -ne $launchContext) { Close-IngestLaunchContext -Context $launchContext }
    [Environment]::Exit(2)
  }
}

}

# ── 1. Collector ──
$collectorCfg = Join-Path $obs 'otel-collector\config-demo.yaml'
if ($env:OBS_STACK_PORT_OFFSET -and (ShouldStart 'collector')) {
  $collectorCfg = New-StackConfiguration $collectorCfg $logDir
}
Start-Component -Key 'collector' -Name 'otel-collector' -Probe $probes.collector -TimeoutSec 30 -Action {
  if ($collectorExe) {
    Start-Bg -Name 'otel-collector' -FilePath $collectorExe -Arguments @('--config', ('"' + $collectorCfg + '"')) -WorkingDirectory $logDir
  } else {
    Write-Host '  [SKIP] Collector 二进制不存在' -ForegroundColor Yellow
    $script:componentSkip = $true
  }
}

# ── 2. Prometheus（仅 demo-prom） ──
$promCfg = Join-Path $obs 'prometheus\prometheus.yml'
if ($env:OBS_STACK_PORT_OFFSET -and (ShouldStart 'prometheus')) {
  $promCfg = New-StackConfiguration $promCfg $logDir
}
Start-Component -Key 'prometheus' -Name 'prometheus' -Probe $probes.prometheus -TimeoutSec 20 -Action {
  Start-Bg -Name 'prometheus' -FilePath $promExe `
    -Arguments @('--config.file', ('"' + $promCfg + '"'), '--web.listen-address', "127.0.0.1:$($stackPorts.Prometheus)") -WorkingDirectory $logDir
  $env:OBS_METRIC_QUERY_SOURCE = 'prometheus'
  $env:OBS_PROMETHEUS_ENABLED = 'true'
  $env:OBS_PROMETHEUS_URL = "http://127.0.0.1:$($stackPorts.Prometheus)"
}
if ($Profile -eq 'sql') {
  $env:OBS_METRIC_QUERY_SOURCE = 'sql'
  $env:OBS_PROMETHEUS_ENABLED = 'false'
}


# ── 4. Agent（可选 / 可单独启动） ──
if ((ShouldStart 'agent')) {
  $spring = Join-Path $root 'demo/mobile-bank-spring-ai'
  $agentDir = if ($AgentWorkingDirectory) { (Resolve-Path -LiteralPath $AgentWorkingDirectory).Path } else { $spring }
  $agentMvnw = if ($AgentMaven) { (Resolve-Path -LiteralPath $AgentMaven).Path } else { Join-Path $spring 'mvnw.cmd' }
  if (!$AgentJar -and -not (Test-Path -LiteralPath $agentMvnw -PathType Leaf)) { throw 'The legacy Agent requires a full repository checkout.' }
  $otelAgent = if ($env:OBS_JAVA_AGENT) { (Resolve-Path -LiteralPath $env:OBS_JAVA_AGENT).Path } else { Join-Path $obs 'opentelemetry-javaagent.jar' }
  # Java agent 2.x 默认协议是 http/protobuf（4318）。只写 4317 会把 HTTP 打到 gRPC 端口，
  # 表现为 Failed to export spans/metrics/logs，而 collector health/4317 监听仍显示正常。
  # 路径无空格，不要给 javaagent 路径单独套引号；但必须把整个
  # `spring-boot.run.jvmArguments` 属性包成一个带引号的 Start-Process 参数。
  # 否则 ArgumentList 会按空格拆开，只有第一个 javaagent 参数能传到 forked JVM，
  # 其余 `-Dotel.*` 会落到 Maven CLI，应用进程实际看不到这些开关。
  $jvmArgs = "-javaagent:$otelAgent -Dotel.service.name=mobile-ai-bank-agent -Dotel.exporter.otlp.protocol=http/protobuf -Dotel.exporter.otlp.endpoint=http://127.0.0.1:$($stackPorts.Http) -Dotel.metrics.exporter=none -Dotel.logs.exporter=otlp -Dotel.instrumentation.runtime-telemetry.enabled=false"
  $jvmArgumentsProperty = '-Dspring-boot.run.jvmArguments="{0}"' -f $jvmArgs
  Test-ModelCredentialConfig -Root $agentDir
  Start-Component -Key 'agent' -Name 'mobile-agent' -Probe $probes.agent -TimeoutSec 300 -Action {
    $agentEnv = @{
      'OBSERVABILITY_SESSION_BACKEND_URL' = $BackendUri
      'APP_PROJECT_ROOT' = if ($AgentWorkingDirectory) { $agentDir } else { $root }
      'OBS_METRIC_QUERY_SOURCE' = $env:OBS_METRIC_QUERY_SOURCE
      'SPRING_PROFILES_ACTIVE' = 'dev'
      # The Spring Micrometer registry owns bank metrics. The Java agent exports traces and logs.
      'MANAGEMENT_OTLP_METRICS_EXPORT_ENABLED' = 'true'
      'MANAGEMENT_OTLP_METRICS_EXPORT_URL' = "http://127.0.0.1:$($stackPorts.Http)/v1/metrics"
      'OTEL_SERVICE_NAME' = 'mobile-ai-bank-agent'
      'SERVER_PORT' = ([string]$stackPorts.Agent)
      'SERVER_ADDRESS' = '127.0.0.1'
      'OBSERVABILITY_RAG_REFERENCE_ENABLED' = 'true'
      # 仅在隔离测试中显式提供故障触发串。留空时普通对话不能触发该测试分支。
      'OBSERVABILITY_E2E_FORCE_ERROR_TOKEN' = [string]$env:OBSERVABILITY_E2E_FORCE_ERROR_TOKEN
    }
    if ($AgentLocalConfig) {
      $agentEnv['SPRING_CONFIG_ADDITIONAL_LOCATION'] = ([uri](Resolve-Path -LiteralPath $AgentLocalConfig).Path).AbsoluteUri
      $agentEnv['SPRING_PROFILES_ACTIVE'] = 'local'
    }
    if ($env:CHAT_BASE_URL) {
      $agentEnv['CHAT_BASE_URL'] = $env:CHAT_BASE_URL
      Write-Host "  [INFO] 已透传 CHAT_BASE_URL=$($env:CHAT_BASE_URL)（用于故障注入，勿用于日常联调）" -ForegroundColor Yellow
    }
    if ($AgentJar) {
      $jar = (Resolve-Path -LiteralPath $AgentJar).Path
      $javaArgs = @(('"-javaagent:' + $otelAgent + '"')) + ($jvmArgs -split ' -D' | Select-Object -Skip 1 | ForEach-Object { "-D$_" })
      $javaArgs += @('-jar', ('"' + $jar + '"'))
      Start-Bg -Name 'mobile-agent' -FilePath (Get-Command java.exe).Source -Arguments $javaArgs -WorkingDirectory $agentDir -EnvVars $agentEnv
    } else {
      Start-Bg -Name 'mobile-agent' -FilePath $agentMvnw -Arguments @('-q', 'spring-boot:run', $jvmArgumentsProperty) -WorkingDirectory $agentDir -EnvVars $agentEnv
    }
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
  Start-Bg -Name 'frontend' -FilePath $nodeExe -Arguments @($npxCmd, '--host', '127.0.0.1', '--port', ([string]$stackPorts.Ui)) `
    -WorkingDirectory $frontendDir -EnvVars @{ OBS_API_PROXY_TARGET = $BackendUri; OBS_UI_PORT = [string]$stackPorts.Ui }
}

# 全部组件起完后重写一次身份记录：此时每个端口的真实监听者都已存在，
# stop 才能按「端口反查到的 PID」在同一份身份表里核验通过（1030 F-3）。
if (@($script:pids.Keys).Count -gt 0) {
  try { Write-IngestStackIdentities } catch { Write-Host "  [WARN] 身份记录写入失败: $($_.Exception.Message)" -ForegroundColor Yellow }
}

# ── 汇总 ──
$hasFailure = ($script:failedComponents.Count -gt 0)
if ($hasFailure) {
  Write-Host "`n===== 启动完成（部分组件失败）=====" -ForegroundColor Red
  foreach ($f in $script:failedComponents) { Write-Host "  [✗] 失败: $f" -ForegroundColor Red }
} else {
  Write-Host "`n===== 全栈启动完成 =====" -ForegroundColor Green
}
Write-Host "  Collector    : http://127.0.0.1:$($stackPorts.Health)/health"
if ($Profile -eq 'prom') { Write-Host "  Prometheus   : http://127.0.0.1:$($stackPorts.Prometheus)/-/ready" }
Write-Host "  backend      : http://127.0.0.1:$($stackPorts.Management)/actuator/health"
if (ShouldStart 'agent') { Write-Host "  Agent        : http://127.0.0.1:$($stackPorts.Agent)/actuator/health" }
Write-Host "  frontend     : http://127.0.0.1:$($stackPorts.Ui)/  (VITE_BASE=/ 根路径)"
Write-Host "  日志目录      : $logDir"

try {
  $script:pids | ConvertTo-Json | Set-Content $pidFile
  Write-Host "  PID 清单      : $pidFile"
} catch {
  Write-Host "  [WARN] PID 清单写入失败(沙箱锁定,不影响运行): $($_.Exception.Message)" -ForegroundColor Yellow
}
Write-Host ""

# 退出前显式释放：Environment.Exit 不会执行 PowerShell 的 finally
if ($null -ne $envPrevious) { try { Restore-IngestTokenEnvironment -Previous $envPrevious } catch { } }
if ($null -ne $launchContext) { try { Close-IngestLaunchContext -Context $launchContext } catch { } }

# 强制退出，确保后台任务上报完成（服务进程为 Start-Process 派生的独立进程，不会被杀死）
if ($hasFailure) { [Environment]::Exit(2) }
[Environment]::Exit(0)
