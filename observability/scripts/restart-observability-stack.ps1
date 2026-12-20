<#
.SYNOPSIS
  强制重启 AI 业务可观测全栈服务：5 组件（backend/Collector/Prometheus/Agent/frontend）全部重启，绝不跳过
.DESCRIPTION
  流程（10-23 起，见设计 81 §4.3）：
    1) 启动前预检：令牌权威文件、目标身份、进程身份、后端是否真的接受该令牌；
       任一项不过就直接失败，**不调用 stop、不写状态、不种账号、不接共享库**。
    2) stop-observability-stack.ps1 -Component all 停止全部组件（含端口释放确认）。
    3) start-observability-stack.ps1 -Component all -Force 拉起全部组件。
    4) 新后端起来后再次核验凭据；通过后才继续（start 内部按 backend→collector→senders 顺序）。
  与旧版差异（2026-09-05）：不再支持局部重启（-Component 仍可传入；Agent 需显式选择）。
  与旧版差异（2026-10-23）：**预检前移到 stop 之前**，并在 stop/start 全程持有只读快照。
    旧实现「先 stop 再在 start 里才发现没令牌」会让一次配置缺失直接停掉在跑的全栈。
.PARAMETER BackendUri
  后端机器入口，仅允许显式回环地址；鉴权探针 POST <BackendUri>/v1/metrics {"resourceMetrics":[]}。
.PARAMETER Profile
  prom（默认）或 sql。
.EXAMPLE
  .\restart-observability-stack.ps1
#>
param(
  [ValidateSet('prom','sql')][string]$Profile = 'prom',
  # 兼容旧用法：接受但忽略（restart 现在永远强制全栈，任何组件都不跳过）
  [ValidateSet('all','collector','prometheus','backend','agent','frontend')][string]$Component,
  [switch]$StartAgent,
  [string]$AgentJar, [string]$AgentWorkingDirectory, [string]$AgentLocalConfig, [string]$BackendJar,
  [string]$BackendUri = 'http://127.0.0.1:9090'
)

$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$obs = Split-Path -Parent $here
. (Join-Path $here 'StackPorts.ps1')
if ($env:OBS_STACK_PORT_OFFSET) {
  $localUri = "http://127.0.0.1:$((Get-StackPorts).Api)"
  if ($PSBoundParameters.ContainsKey('BackendUri') -and $BackendUri -ne $localUri) { throw 'BackendUri conflicts with OBS_STACK_PORT_OFFSET' }
  $BackendUri = $localUri
}
$logDir = if ($env:OBS_STACK_LOG_DIR) { [IO.Path]::GetFullPath($env:OBS_STACK_LOG_DIR) } else {
  Join-Path $obs '.run/stack-logs'
}
$stopScript  = Join-Path $here 'stop-observability-stack.ps1'
$startScript = Join-Path $here 'start-observability-stack.ps1'
$identityFile = Join-Path $logDir 'stack-identities.json'

# 旧参数兼容告警：restart 一律强制全栈
if ($PSBoundParameters.ContainsKey('Component') -and $Component -ne 'all') {
  Write-Host "[WARN] -Component '$Component' 已被忽略：restart 现在永远强制全栈重启（不再局部重启）。只重启单组件请直接组合 stop/start 脚本。" -ForegroundColor Yellow
}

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

# ── 阶段 0：启动前预检（必须在 stop 之前完成） ──
Write-Host "`n===== RESTART 阶段 0/3: 启动前预检（令牌 + 目标 + 进程身份） =====" -ForegroundColor Magenta

$preflightModule = Join-Path $here 'IngestLaunchPreflight.ps1'
if (-not (Test-Path -LiteralPath $preflightModule)) {
  Write-Host "[✗] 缺少预检模块：$preflightModule" -ForegroundColor Red
  [Environment]::Exit(2)
}
. $preflightModule

$context = $null
$envPrevious = $null
$exitCode = 0
try {
  # 目标 URI 先过白名单（http/https + 回环 + 无 userinfo/query/fragment/context-path），再谈端口
  $targetUri = Assert-IngestBackendUri -BackendUri $BackendUri
  $targetPort = $targetUri.Port
  $targetRunning = Test-PortListening -Port $targetPort

  $identities = @()
  if ($targetRunning) {
    $recorded = Read-IngestIdentityState -StatePath $identityFile
    if ($null -eq $recorded -or @($recorded).Count -eq 0) {
      throw "INGEST_TARGET_INVALID (端口 $targetPort 有监听，但没有可核对的进程身份记录 $identityFile；不结束未知实例)"
    }
    $identities = @($recorded)
  }

  $context = New-IngestLaunchContext -RepoRoot $obs -Action 'Restart' -BackendUri $BackendUri `
    -CredentialMode 'Shared' -ExpectedProcesses $identities -TargetRunning:$targetRunning

  if ($targetRunning) {
    $probe = Assert-IngestBackendCredential -BackendUri $BackendUri -Token $context.TokenSnapshot.Value -TimeoutSeconds 3
    Write-Host ("  [PREFLIGHT] 目标身份已核（PID={0} 条），后端接受权威凭据（code={1} parsed={2} quarantined={3}）" -f @($identities).Count, $probe.Code, $probe.Parsed, $probe.Quarantined) -ForegroundColor Green
  } else {
    Write-Host "  [PREFLIGHT] 目标端口 $targetPort 空闲：冷启动，无旧实例可停；启动后将再次核验凭据" -ForegroundColor Yellow
  }

  # 四个分发变量显式注入（父环境快照用于退出前精确还原）
  if ($Profile -eq 'prom') {
    . (Join-Path $here 'Resolve-ObservabilityExecutable.ps1')
    Resolve-ObservabilityExecutable -RepoRoot $obs `
      -RelativePath 'otelcol-contrib.exe' -OverrideVariable OBS_OTELCOL_EXE -Required | Out-Null
    Resolve-ObservabilityExecutable -RepoRoot $obs `
      -RelativePath 'prometheus-3.14.0.windows-386/prometheus.exe' -OverrideVariable OBS_PROMETHEUS_EXE -Required | Out-Null
  }
  $envPrevious = Set-IngestTokenEnvironment -Token $context.TokenSnapshot.Value

  # stop/start 脚本末尾用 [Environment]::Exit 结束自身进程，必须以独立子进程方式调用
  $hostExe = (Get-Process -Id $PID).Path

  Write-Host "`n===== RESTART 阶段 1/3: 强制停止全部组件 =====" -ForegroundColor Magenta
  $stopArgs = @()
  if ($StartAgent) { $stopArgs += '-IncludeAgent' }
  & $hostExe -NoProfile -ExecutionPolicy Bypass -File $stopScript -Component all @stopArgs
  $stopExit = $LASTEXITCODE

  if ($stopExit -ne 0) {
    Write-Host "`n[WARN] stop 报告存在残留端口（退出码 $stopExit），start 的 -Force 会强制终止白名单内占用者。" -ForegroundColor Yellow
  }

  Write-Host "`n===== RESTART 阶段 2/3: 强制拉起全部组件 (profile=$Profile) =====" -ForegroundColor Magenta
  $startArgs = @(
    '-NoProfile',
    '-ExecutionPolicy', 'Bypass',
    '-File', $startScript,
    '-Profile', $Profile,
    '-Component', 'all',
    '-Force',
    '-BackendUri', $BackendUri
  )
  # 模型凭据不在此传递：start 脚本与 Spring 配置体系自行解析 config\application-local.yml。
  if ($StartAgent) { $startArgs += '-StartAgent' }
  foreach ($name in 'AgentJar','AgentWorkingDirectory','AgentLocalConfig','BackendJar') {
    if ($PSBoundParameters[$name]) { $startArgs += @("-$name", $PSBoundParameters[$name]) }
  }
  & $hostExe @startArgs
  $startExit = $LASTEXITCODE

  if ($startExit -ne 0) {
    Write-Host "`n[✗] 重启完成但有组件失败：start 阶段退出码 $startExit，失败清单见上方汇总，日志在 stack-logs。" -ForegroundColor Red
    $exitCode = 2
  } else {
    # 阶段 3：新实例再核一次（冷启动没有旧后端可比，必须此刻证明实际接受值）
    Write-Host "`n===== RESTART 阶段 3/3: 新实例凭据复核 =====" -ForegroundColor Magenta
    $probe = Assert-IngestBackendCredential -BackendUri $BackendUri -Token $context.TokenSnapshot.Value -TimeoutSeconds 5
    Write-Host ("  [PREFLIGHT] 新实例接受同一凭据（code={0} parsed={1} quarantined={2}）" -f $probe.Code, $probe.Parsed, $probe.Quarantined) -ForegroundColor Green
    Write-Host "`n===== RESTART 完成 ✓ =====" -ForegroundColor Green
  }
} catch {
  Write-Host "`n[✗] 启动前检查失败，未停止任何服务：$($_.Exception.Message)" -ForegroundColor Red
  $exitCode = 2
} finally {
  # [Environment]::Exit 不会执行 PowerShell 的 finally，因此必须先在这里显式释放与还原
  if ($null -ne $envPrevious) { try { Restore-IngestTokenEnvironment -Previous $envPrevious } catch { } }
  if ($null -ne $context) { try { Close-IngestLaunchContext -Context $context } catch { } }
  $envPrevious = $null
  $context = $null
}

[Environment]::Exit($exitCode)
