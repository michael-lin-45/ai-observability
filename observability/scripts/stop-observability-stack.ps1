<#
.SYNOPSIS
  停止 AI 业务可观测全栈服务（与 start-observability-stack.ps1 配对使用）
.DESCRIPTION
  一键停止全部或指定服务组件。清理策略三层兜底：
    1) stack-pids.json 记录的启动 PID（start 脚本落盘）；
    2) 组件端口（netstat 解析）反查监听进程 —— mvnw 派生的子 java 进程由此定位；
       （注：本沙箱环境 Get-NetTCPConnection 会挂起，故用 netstat -ano 解析）
    3) 仅当进程名在白名单(java/javax/node/otelcol-contrib/prometheus/cmd)内才执行 Kill，
       防止端口复用误杀无关进程。
  停止后轮询确认端口释放，输出残留清单；存在残留时退出码 1。
.PARAMETER Component
  all（默认）/ collector / prometheus / backend / agent / frontend。选单组件只停该组件。
.EXAMPLE
  .\stop-observability-stack.ps1                      # 停止全部
  .\stop-observability-stack.ps1 -Component agent     # 只停主 Agent(8080)
#>
param(
  [ValidateSet('all','collector','prometheus','backend','agent','frontend')][string]$Component = 'all',
  [switch]$IncludeAgent
)

$ErrorActionPreference = 'Stop'

$obs = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'StackPorts.ps1')
$stackPorts = Get-StackPorts

$root = Split-Path -Parent $obs
$logDir = if ($env:OBS_STACK_LOG_DIR) { [IO.Path]::GetFullPath($env:OBS_STACK_LOG_DIR) } else {
  Join-Path $obs '.run/stack-logs'
}
$pidFile = Join-Path $logDir 'stack-pids.json'

# 终止决策模块：与 start 脚本共用同一套「能不能停」判定
$stopDecisionModule = Join-Path $PSScriptRoot 'IngestStopDecision.ps1'
if (-not (Test-Path -LiteralPath $stopDecisionModule)) {
  Write-Host "[✗] 缺少终止决策模块：$stopDecisionModule" -ForegroundColor Red
  exit 2
}
. $stopDecisionModule

# 组件 → 端口/期望进程名/命令行特征 映射（与 start 脚本 probes 对应）
# CmdPattern: 该组件宿主进程命令行特征，用于清扫"端口已关但宿主还活着"的孤儿
# （如 mvnw 宿主仍握着日志文件句柄，导致下次启动 Access denied）
$components = [ordered]@{
  collector  = @{ Ports = @($stackPorts.Health); Names = @('otelcol-contrib'); CmdPattern = 'otelcol-contrib\.exe' }
  prometheus = @{ Ports = @($stackPorts.Prometheus);  Names = @('prometheus');       CmdPattern = 'prometheus\.exe' }
  backend    = @{ Ports = @($stackPorts.Api, $stackPorts.Management); Names = @('java','javaw'); CmdPattern = $null }
  agent      = @{ Ports = @($stackPorts.Agent);  Names = @('java','javaw');
                     CmdPattern = ('{0}|opentelemetry-javaagent\.jar' -f [regex]::Escape("$root\demo\mobile-bank-spring-ai\mvnw.cmd")) }
  frontend   = @{ Ports = @($stackPorts.Ui);  Names = @('node');
                   # 只匹配 observability 前端自身的 vite（显式 8765 端口，或路径含 observability\frontend），
                   # 不能裸匹配 vite.js——否则会把兄弟目录 mobile-ai-bank-ui(5173) 的 vite 一并误杀
                   CmdPattern = '--port\s+8765|observability[\\/]+frontend.*vite\.js' }
}
# 额外允许被终止的宿主进程名（mvnw.cmd 的 cmd 宿主 / maven wrapper java）
$extraKillNames = @('cmd')

function Test-PortListening([int]$Port) {
  $lines = netstat -ano | Select-String (':{0}\s.*LISTENING' -f $Port)
  return ($null -ne $lines -and @($lines).Count -gt 0)
}

function Get-PortOwnerPids([int]$Port) {
  $pids = @()
  foreach ($line in (netstat -ano | Select-String (':{0}\s.*LISTENING' -f $Port))) {
    $cols = ($line.ToString().Trim() -split '\s+')
    $maybePid = $cols[-1]
    if ($maybePid -match '^\d+$') { $pids += [int]$maybePid }
  }
  return ($pids | Sort-Object -Unique)
}

function Stop-PidSafe([int]$ProcId, [string[]]$AllowedNames, [string]$Tag, $Identity = $null) {
  <#
  终止前必须重新核验身份：PID 会被复用，仅凭号码终止可能打到别的进程。
  判定逻辑统一走 Test-IngestStopDecision（可单测的纯逻辑），本函数只负责执行。
  #>
  $decision = Test-IngestStopDecision -ProcessId $ProcId -Identity $Identity
  if (-not $decision.Allow) {
    Write-Host "  [SKIP-KEEP] $Tag PID=$ProcId 不终止（$($decision.Reason)）：$($decision.Detail)" -ForegroundColor Yellow
    return $false
  }

  try {
    Stop-Process -Id $ProcId -Force -ErrorAction Stop
    Write-Host "  [STOP] $Tag PID=$ProcId（$($decision.Reason)）" -ForegroundColor Green
    return $true
  } catch {
    Write-Host "  [WARN] 终止 PID=$ProcId 失败: $($_.Exception.Message)" -ForegroundColor Yellow
    return $false
  }
}

function Stop-CmdlineMatches([string]$Pattern, [string[]]$AllowedNames, [string]$Tag, $IdentityMap = $null) {
  try {
    $procs = Get-CimInstance Win32_Process |
      Where-Object { $_.CommandLine -and ($_.CommandLine -match $Pattern) }
  } catch {
    Write-Host "  [WARN] 进程命令行扫描失败: $($_.Exception.Message)" -ForegroundColor Yellow
    return
  }
  foreach ($pr in $procs) {
    $pname = ($pr.Name -replace '\.exe$', '')
    if ($AllowedNames -notcontains $pname) { continue }
    # 身份表必须一起传：否则层0永远 identity-missing（1030 实测：端口已关但宿主还活着的
    # 孤儿因此永远清不掉，只能人工杀），而放宽成「按名杀」又是设计明确禁止的盲杀。
    $identity = if ($IdentityMap) { $IdentityMap[[int]$pr.ProcessId] } else { $null }
    Stop-PidSafe ([int]$pr.ProcessId) $AllowedNames $Tag -Identity $identity | Out-Null
  }
}

Write-Host "`n===== 停止可观测全栈 (component=$Component) =====" -ForegroundColor Cyan

# 读取 start 脚本记录的 PID 清单
# 1030 F-2：stack-pids.json 的键是「组件启动名」（obs-backend / otel-collector / mobile-agent），
# 而本脚本的键是「逻辑名」（backend / collector / agent）。旧实现直接 $recordedPids[$key]，
# 四个组件里三个永远取不到值，层 1 实际失效（只有 frontend / prometheus 键名恰好相同）。
$recordedKeyAlias = @{
  collector  = 'otel-collector'
  prometheus = 'prometheus'
  backend    = 'obs-backend'
  agent      = 'mobile-agent'
  frontend   = 'frontend'
}
$recordedPids = @{}
if (Test-Path $pidFile) {
  try {
    $raw = Get-Content $pidFile -Raw | ConvertFrom-Json
    foreach ($prop in $raw.PSObject.Properties) { $recordedPids[$prop.Name] = [int]$prop.Value }
  } catch { Write-Host "  [WARN] PID 文件解析失败: $pidFile" -ForegroundColor Yellow }
}

# 读取身份记录（pid/path/startUtc）：终止前据此重新核验，防 PID 复用
$identityMap = @{}
$identityFile = Join-Path (Split-Path -Parent $pidFile) 'stack-identities.json'
if (Test-Path -LiteralPath $identityFile) {
  try {
    $idoc = Get-Content -Raw -LiteralPath $identityFile | ConvertFrom-Json
    $items = if ($idoc.processes) { @($idoc.processes) } elseif ($idoc.identities) { @($idoc.identities) } else { @() }
    foreach ($it in $items) {
      if ($null -eq $it -or $null -eq $it.pid) { continue }
      $identityMap[[int]$it.pid] = $it
    }
    Write-Host "  [INFO] 已载入身份记录 $($identityMap.Count) 条" -ForegroundColor DarkGray
  } catch { Write-Host "  [WARN] 身份记录解析失败: $identityFile" -ForegroundColor Yellow }
}

$killedAny = $false
foreach ($key in $components.Keys) {
  if (($Component -ne 'all' -and $Component -ne $key) -or ($Component -eq 'all' -and $key -eq 'agent' -and -not $IncludeAgent)) {
    Write-Host "  [SKIP] $key（未选择：Component=$Component）" -ForegroundColor DarkGray
    continue
  }
  $cfg   = $components[$key]
  $allow = @($cfg.Names) + $extraKillNames
  Write-Host ""
  Write-Host ">>> [$key] 端口 $($cfg.Ports -join '/')"

  # 层0：命令行特征清扫孤儿宿主（mvnw/cmd 包装进程：端口已关但仍握有日志/target 文件句柄）
  if ($cfg.CmdPattern) {
    Stop-CmdlineMatches $cfg.CmdPattern $allow "$key(orphan)" $identityMap
  }

  # 层1：PID 文件记录值（可能对应已退出的 mvnw cmd 宿主）
  $recordedKey = if ($recordedKeyAlias.ContainsKey($key)) { $recordedKeyAlias[$key] } else { $key }
  $rp = $recordedPids[$recordedKey]
  if ($rp) { $killedAny = (Stop-PidSafe $rp $allow "$key(recorded:$recordedKey)" -Identity $identityMap[[int]$rp]) -or $killedAny }

  # 层2：端口反查实际监听者（mvnw 子 java 在这里被抓到）
  foreach ($port in $cfg.Ports) {
    foreach ($opid in (Get-PortOwnerPids $port)) {
      $killedAny = (Stop-PidSafe $opid $allow "$key(port:$port)" -Identity $identityMap[[int]$opid]) -or $killedAny
    }
  }
}

# 等待端口释放并汇报残留
Write-Host "`n----- 端口释放检查 -----"
$deadline = (Get-Date).AddSeconds(15)
do {
  Start-Sleep -Milliseconds 800
  $leftover = @()
  foreach ($key in $components.Keys) {
    if (($Component -ne 'all' -and $Component -ne $key) -or ($Component -eq 'all' -and $key -eq 'agent' -and -not $IncludeAgent)) { continue }
    foreach ($port in $components[$key].Ports) {
      if (Test-PortListening $port) { $leftover += "$key($port)" }
    }
  }
} while ($leftover.Count -gt 0 -and (Get-Date) -lt $deadline)

if ($leftover.Count -eq 0) {
  Write-Host "  目标组件端口已全部释放 ✓" -ForegroundColor Green
} else {
  Write-Host "  ⚠ 以下端口仍被占用: $($leftover -join ', ')" -ForegroundColor Red
  Write-Host "    可重跑本脚本，或手动排查: netstat -ano | findstr LISTENING" -ForegroundColor Yellow
}

# 更新 PID 文件（仅保留未选择组件的记录）；键必须保持 start 脚本的原始名，否则下次层1又取不到
$remaining = @{}
foreach ($key in $components.Keys) {
  if (($Component -ne 'all' -and $Component -ne $key) -or ($Component -eq 'all' -and $key -eq 'agent' -and -not $IncludeAgent)) {
    $rk = if ($recordedKeyAlias.ContainsKey($key)) { $recordedKeyAlias[$key] } else { $key }
    if ($recordedPids.ContainsKey($rk)) { $remaining[$rk] = $recordedPids[$rk] }
  }
}
try {
  if (Test-Path -LiteralPath $logDir -PathType Container) {
    $remaining | ConvertTo-Json | Set-Content $pidFile
  }
  Write-Host "  PID 清单已更新: $pidFile"
} catch {
  Write-Host "  [WARN] PID 清单写入失败(文件被锁,不影响停止结果): $($_.Exception.Message)" -ForegroundColor Yellow
}
Write-Host ""

if ($leftover.Count -gt 0) { [Environment]::Exit(1) }
[Environment]::Exit(0)
