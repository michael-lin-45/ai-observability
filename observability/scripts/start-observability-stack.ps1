<#
.SYNOPSIS
  启动 AI 业务可观测全栈服务（后台 Collector/Prometheus/backend/Agent + 前台 frontend）
.DESCRIPTION
  按 demo-prom 或 demo-sql profile 启动全栈。具备三项健壮性能力：
    1) 启动前探测：若组件端口已就绪则 [SKIP] 跳过，不中断程序；
    2) 启动失败中断：若组件探活超时或进程秒退，打印组件名+日志路径+日志尾部后 exit 1；
    3) 选择性启动：通过 -Component 只启动指定组件（如 agent），便于单独拉起主 Agent。
  Agent 可选（需要 LLM API Key 或走规则模式）；不带 Agent 也能验证可观测基础设施。
.PARAMETER Profile
  prom（默认）或 sql。prom 启动 Prometheus 热层；sql 仅用 SQL 权威路径。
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
  [string]$AgentApiKey = $env:SENSENOVA_API_KEY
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
$logDir = Join-Path $root 'output\audit\observability\stack-logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$pidFile = Join-Path $logDir 'stack-pids.json'

$script:pids = @{}
$script:lastProc = $null
$script:lastOut = $null
$script:lastErr = $null
$script:componentSkip = $false

# ── 组件健康探针定义（含监听端口，用于跳过时反查 PID） ──
$probes = @{
  collector  = @{ Port = 13133; Url = 'http://127.0.0.1:13133/health';      Text = 'Server available|ok|healthy'; JsonPath = $null; JsonVal = $null }
  prometheus = @{ Port = 9091;  Url = 'http://127.0.0.1:9091/-/ready';      Text = $null;                        JsonPath = $null; JsonVal = $null }
  backend    = @{ Port = 9090;  Url = 'http://127.0.0.1:9090/actuator/health'; Text = $null;                     JsonPath = 'status'; JsonVal = 'UP' }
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

function Fail-Component {
  param([string]$Name, [string]$OutLog, [string]$ErrLog)
  Write-Host "`n[✗] 启动失败: $Name" -ForegroundColor Red
  Write-Host "  标准输出日志 : $OutLog" -ForegroundColor Red
  Write-Host "  错误日志     : $ErrLog" -ForegroundColor Red
  if (Test-Path $ErrLog) {
    Write-Host "  ---- $ErrLog 尾部（最近 25 行） ----" -ForegroundColor Yellow
    Get-Content $ErrLog -Tail 25 | ForEach-Object { Write-Host "    $_" }
  }
  if (Test-Path $OutLog) {
    Write-Host "  ---- $OutLog 尾部（最近 15 行） ----" -ForegroundColor Yellow
    Get-Content $OutLog -Tail 15 | ForEach-Object { Write-Host "    $_" }
  }
  # 已成功启动的组件 PID 落盘，便于 stop-observability-stack.ps1 清理
  try {
    $script:pids | ConvertTo-Json | Set-Content $pidFile
    Write-Host "`n已启动组件 PID 已写入: $pidFile" -ForegroundColor Cyan
  } catch {
    Write-Host "`n[WARN] PID 清单写入失败(不影响失败诊断): $($_.Exception.Message)" -ForegroundColor Yellow
  }
  exit 1
}

function Start-Component {
  param([string]$Key, [string]$Name, [hashtable]$Probe, [int]$TimeoutSec, [scriptblock]$Action)
  $script:componentSkip = $false
  $script:lastProc = $null

  if (-not (ShouldStart $Key)) {
    Write-Host "  [SKIP] $Name（未选择：Component=$Component）" -ForegroundColor DarkGray
    return
  }

  # 已运行检测：端口已就绪则跳过，不中断
  # 注意：不在此反查 PID（Get-NetTCPConnection 在本沙箱环境会挂起）；stop 脚本按进程名兜底清理
  if (Test-ReadyOnce -Probe $Probe) {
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

  # 启动
  & $Action
  if ($script:componentSkip) { return }  # Action 内部决定跳过（如二进制缺失）

  # 启动后 2s 检测是否秒退（崩溃）
  Start-Sleep -Seconds 2
  if ($script:lastProc -and $script:lastProc.HasExited) {
    Fail-Component -Name $Name -OutLog $script:lastOut -ErrLog $script:lastErr
  }

  # 等待就绪；超时则中断报错
  $ok = Wait-Ready -Name $Name -Probe $Probe -TimeoutSec $TimeoutSec
  if (-not $ok) {
    Fail-Component -Name $Name -OutLog $script:lastOut -ErrLog $script:lastErr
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
if ($env:OBS_PROMETHEUS_URL) { $backendEnv['OBS_PROMETHEUS_URL'] = $env:OBS_PROMETHEUS_URL }
Start-Component -Key 'backend' -Name 'obs-backend' -Probe $probes.backend -TimeoutSec 120 -Action {
  Start-Bg -Name 'obs-backend' -FilePath $backendMvnw `
    -Arguments @('-q', 'spring-boot:run', '-Dspring-boot.run.arguments=--server.port=9090') `
    -WorkingDirectory $backendDir -EnvVars $backendEnv
}

# ── 4. Agent（可选 / 可单独启动） ──
if ((ShouldStart 'agent')) {
  $agentMvnw = Join-Path $root 'mvnw.cmd'
  $otelAgent = Join-Path $obs 'opentelemetry-javaagent.jar'
  # Java agent 2.x 默认协议是 http/protobuf（4318）。只写 4317 会把 HTTP 打到 gRPC 端口，
  # 表现为 Failed to export spans/metrics/logs，而 collector health/4317 监听仍显示正常。
  # 路径无空格，不要给 javaagent 再套一层双引号：Start-Process / Maven -D 会在内嵌引号处截断，
  # 后续 `--spring.profiles.active=dev` 会漏成 Maven CLI 未知选项导致秒退。
  $jvmArgs = "-javaagent:$otelAgent -Dotel.service.name=mobile-ai-bank-agent -Dotel.exporter.otlp.protocol=http/protobuf -Dotel.exporter.otlp.endpoint=http://127.0.0.1:4318 -Dotel.metrics.exporter=otlp -Dotel.logs.exporter=otlp"
  if ($AgentApiKey) {
    Write-Host "  [INFO] 已传 -AgentApiKey：将覆盖 application.yml 中 models.*.api-key"
  } else {
    # 注意：yml 里 models.*.api-key 均带默认值，未传参不等于「规则模式」。
    # 仅当 yml 默认值也为空时，ModelConfig.requireCredential 会抛 IllegalStateException 导致启动失败。
    Write-Host "  [INFO] 未传 -AgentApiKey：沿用 application.yml 中 models.*.api-key 的默认值" -ForegroundColor DarkCyan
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
    }
    Start-Bg -Name 'mobile-agent' -FilePath $agentMvnw `
      -Arguments @('-q', 'spring-boot:run', "-Dspring-boot.run.jvmArguments=$jvmArgs") `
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
  Start-Bg -Name 'frontend' -FilePath $nodeExe -Arguments @($npxCmd, '--host', '127.0.0.1', '--port', '8765') `
    -WorkingDirectory $frontendDir
}

# ── 汇总 ──
Write-Host "`n===== 全栈启动完成 =====" -ForegroundColor Green
Write-Host "  Collector    : http://127.0.0.1:13133/health"
if ($Profile -eq 'prom') { Write-Host "  Prometheus   : http://127.0.0.1:9091/-/ready" }
Write-Host "  backend      : http://127.0.0.1:9090/actuator/health"
Write-Host "  Agent        : http://127.0.0.1:8080/actuator/health (POST /api/bank/chat?sessionId=xxx)"
Write-Host "  frontend     : http://127.0.0.1:8765/"
Write-Host "  日志目录      : $logDir"

try {
  $script:pids | ConvertTo-Json | Set-Content $pidFile
  Write-Host "  PID 清单      : $pidFile"
} catch {
  Write-Host "  [WARN] PID 清单写入失败(沙箱锁定,不影响运行): $($_.Exception.Message)" -ForegroundColor Yellow
}
Write-Host ""

# 强制退出，确保后台任务上报完成（服务进程为 Start-Process 派生的独立进程，不会被杀死）
[Environment]::Exit(0)
