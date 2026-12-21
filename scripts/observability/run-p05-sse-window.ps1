#Requires -Version 7.0
<#
P05 SSE 只读诊断窗：启动本工作树组件 → 跑真实 UI 驱动 → 固定顺序回收。
本脚本只操作自己启动的 PID；共享 Redis 6379 只观察不触碰。
本轮 UI 直连 workflow-bank 18411（gateway 协议不兼容，链上排除）。
用法：
  pwsh -File scripts/observability/run-p05-sse-window.ps1 -DryRun
  pwsh -File scripts/observability/run-p05-sse-window.ps1 -PreflightOnly
  pwsh -File scripts/observability/run-p05-sse-window.ps1 -SelfTest
  pwsh -File scripts/observability/run-p05-sse-window.ps1            # 正式开窗
#>
[CmdletBinding()]
param(
  [string]$RunRoot = '',
  [ValidateSet('Auto', 'Real', 'Stub')][string]$ModelMode = 'Auto',
  [string]$ModelEnvFile = '',
  [string]$DriverPath = '',
  [string]$UiRoot = '',
  [string]$Chrome = '',
  [string]$ClosureRepo = '',
  [string]$ReuseBuildDir = '',
  [switch]$DryRun,
  [switch]$PreflightOnly,
  [switch]$SelfTest,
  [ValidateSet('none', 'step-fail', 'timeout', 'exception', 'interrupt-sim')]
  [string]$FaultInjection = 'none',
  # 补跑用：只跑必要场景（格式 name=text，可重复）；缺省用 FIXED_SCENARIOS。
  [string[]]$Scenario = @(),
  # 固定场景夹具（JSON）；缺省取 test/observability/fixtures/four-scenario-plan.json。
  [string]$ScenarioFile = '',
  # 可见页场景要求真实前台窗口时显式打开；不置前时保持既有行为。
  [switch]$ForegroundWindow,
  [int]$BackendReadyTimeoutSec = 240,
  [int]$JavaReadyTimeoutSec = 180,
  [int]$UiReadyTimeoutSec = 90,
  # otelcol 冷启动（394MB 二进制）在本机可能远超 60s；补跑时按实测显式放宽并记入 meta。
  [int]$CollectorReadyTimeoutSec = 60,
  [ValidateRange(1, 120)][int]$CollectorDrainTimeoutSec = 15,
  [ValidateSet('UNCONFIGURED', 'TEST_ONLY', 'NATIVE')][string]$CollectorDrainScope = 'UNCONFIGURED',
  [string]$CollectorDrainManifest = '',
  [int]$DriverTimeoutSec = 480,
  # 驱动结束后、回收前保留窗口 N 秒，供同轮平台四信号查询；缺省 0 保持既有即时回收行为。
  [int]$PostDriverPauseSec = 0,
  # 可选点击步骤链：每项形如 `场景名=[{"click":"买入"},{"click":"¥10,000"},{"click":"储蓄卡"}]`，
  # 原样透传给驱动的 --steps；缺省空数组时不传该参数，驱动行为与既有完全一致。
  [string[]]$Steps = @()
)

$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))

# ---- 冻结配置：端口、路径、用例、身份来源 ----
$PORTS = [ordered]@{
  ui = 18477; gateway = 18410; java = 18411; backend = 19080; management = 19081
  redis = 16389; otlp = 19318; otlpGrpc = 19319; prometheus = 19320; stub = 19309; cdp = 9333
}
$FROZEN_PORTS = @($PORTS.Values)
$SHARED_REDIS_PORT = 6379
$GATEWAY_PORT = $PORTS.gateway
$CHAT_PATH = '/api/jiuwen/workflow-bank/chat'

# 固定用例：缺省读取四场景夹具（查余额 → 理财推荐 → 产品解读 → 模拟转账），
# 夹具缺失时退回内置正控/负控两场景。
$FIXED_SCENARIOS = @(
  @{ name = 'balance'; text = '查一下余额' },
  @{ name = 'balance-supported'; text = '查询余额' }
)
if (-not $ScenarioFile) { $ScenarioFile = Join-Path $repoRoot 'test/observability/fixtures/four-scenario-plan.json' }
if ($ScenarioFile -and (Test-Path $ScenarioFile)) {
  $scenarioDoc = Get-Content ([IO.Path]::GetFullPath($ScenarioFile)) -Raw -Encoding utf8 | ConvertFrom-Json
  $FIXED_SCENARIOS = @($scenarioDoc.scenarios | Sort-Object order | ForEach-Object { @{ name = $_.name; text = $_.text } })
  Write-Host "[window] 场景夹具：$ScenarioFile（$($FIXED_SCENARIOS.Count) 条）"
}
$HIDDEN_TEXT = '查一下余额'
# 隐藏页成功场景（合法余额输入）：仅显式给出时追加，缺省不改变既有两场景行为。
$HIDDEN_TEXT_SUPPORTED = '查询余额'

if (-not $RunRoot) { $RunRoot = Join-Path $repoRoot ('tmp/test/p05-sse-' + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
$RunRoot = [IO.Path]::GetFullPath($RunRoot)
if ($ReuseBuildDir) { $ReuseBuildDir = [IO.Path]::GetFullPath($ReuseBuildDir) }
if (-not $ModelEnvFile) { $ModelEnvFile = Join-Path $repoRoot 'tmp/test/jiuwen-model/env.sh' }
if (-not $DriverPath) { $DriverPath = Join-Path $repoRoot 'test/observability/p05-sse-window-driver.mjs' }
if (-not $UiRoot) { $UiRoot = 'D:\GitHub\mobile-ai-bank-ui' }
if (-not $Chrome) { $Chrome = 'C:\Users\Administrator\AppData\Local\Google\Chrome\Application\chrome.exe' }
# 闭包选择：必须同时含 workflow-bank 的两个非中央仓坐标
#   com.openjiuwen:agent-core-java:0.1.17-obs-bank-consumer-1
#   com.openjiuwen.example:bank-acceptance-demo-common:0.1.2
# b74d4254d 闭包缺这两个坐标（首次负控实测 maven 解析失败），改用 j141-1105 闭包。
if (-not $ClosureRepo) { $ClosureRepo = 'D:\GitHub\closures\j141-1105\repository' }

$BACKEND_DIR = Join-Path $repoRoot 'observability/backend'
$WORKFLOW_DIR = Join-Path $repoRoot 'demo/mobile-bank-jiuwen-java/adapter/workflow-bank'
$COLLECTOR_EXE = Join-Path $repoRoot 'observability/otelcol-contrib.exe'
$COLLECTOR_CFG = Join-Path $repoRoot 'test/observability/fixtures/native-reconciliation-collector.yaml'
$COLLECTOR_RECORDER = Join-Path $PSScriptRoot 'p05-collector-recorder.py'
$REDIS_SERVER = 'D:\Tools\Redis\bin\redis-server.exe'
$STUB_MODEL = Join-Path $repoRoot 'demo/mobile-bank-jiuwen-java/adapter/testing/deterministic_model.py'
$TOKEN_FILE = Join-Path $BACKEND_DIR 'data/obs-ingest-token.txt'

$script:Started = @()
$script:RunLockPath = $null
$script:Events = @()
$script:ResultCode = 0
# 宿主电源保护：窗口期阻止 Modern Standby，并记录 Standby 与窗口的重叠区间（失败归因用）。
. (Join-Path $PSScriptRoot 'observability-host-power.ps1')

function Write-Step([string]$Message) { Write-Host "[window] $Message" }

function Write-JsonFile([string]$Path, $Object) {
  $dir = Split-Path -Parent $Path
  if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }
  ($Object | ConvertTo-Json -Depth 12) | Set-Content -Path $Path -Encoding utf8
}

function Read-JsonFile([string]$Path) {
  if (-not (Test-Path $Path)) { return $null }
  try { return (Get-Content -Path $Path -Raw -Encoding utf8 | ConvertFrom-Json) } catch { return $null }
}

function Test-BootJarRole([string]$Path, [string]$StartClass) {
  $archive = [IO.Compression.ZipFile]::OpenRead($Path)
  try {
    $manifest = $archive.GetEntry('META-INF/MANIFEST.MF')
    $classEntry = 'BOOT-INF/classes/' + $StartClass.Replace('.', '/') + '.class'
    if (-not $manifest -or -not $archive.GetEntry($classEntry)) { return $false }
    $reader = [IO.StreamReader]::new($manifest.Open())
    try {
      $mainAttributes = ($reader.ReadToEnd() -split '\r?\n\r?\n', 2)[0]
      $startEntries = @($mainAttributes -split '\r?\n' | Where-Object { $_ -like 'Start-Class:*' })
      return $startEntries.Count -eq 1 -and $startEntries[0] -ceq "Start-Class: $StartClass"
    } finally { $reader.Dispose() }
  } finally { $archive.Dispose() }
}

function Get-ProcessInfo([int]$ProcessId) {
  return Get-CimInstance Win32_Process -Filter "ProcessId=$ProcessId" -ErrorAction SilentlyContinue
}

function Get-CimTime($proc) {
  if (-not $proc -or -not $proc.CreationDate) { return $null }
  return ([datetime]$proc.CreationDate).ToUniversalTime().ToString('o')
}

function Get-Listeners([int[]]$Ports) {
  $lines = & netstat.exe -ano 2>$null
  $result = @()
  foreach ($line in $lines) {
    if ($line -match '^\s*TCP\s+(\S+):(\d+)\s+(\S+)\s+LISTENING\s+(\d+)\s*$') {
      $port = [int]$matches[2]
      if ($Ports -contains $port) {
        $pidValue = [int]$matches[4]
        $proc = Get-ProcessInfo $pidValue
        $result += [pscustomobject]@{
          port = $port; pid = $pidValue; processName = $(if ($proc) { $proc.Name } else { $null })
          createdAt = (Get-CimTime $proc)
        }
      }
    }
  }
  return ($result | Sort-Object port, pid -Unique)
}

function Test-PidIdentity([int]$ProcessId, [string]$ExpectedCreatedAt) {
  $proc = Get-ProcessInfo $ProcessId
  if (-not $proc) { return @{ ok = $false; reason = 'pid_not_found' } }
  if (-not $ExpectedCreatedAt) { return @{ ok = $false; reason = 'expected_created_at_missing' } }
  $actual = Get-CimTime $proc
  $expectedTime = [datetime]::Parse($ExpectedCreatedAt)
  $actualTime = [datetime]::Parse($actual)
  $diff = [math]::Abs(($actualTime - $expectedTime).TotalSeconds)
  return @{ ok = ($diff -le 1.0); reason = $(if ($diff -le 1.0) { 'match' } else { 'creation_time_mismatch' }); actual = $actual; expected = $ExpectedCreatedAt }
}

function Get-ProcessTreeIds([int]$RootId) {
  $all = Get-CimInstance Win32_Process | Select-Object ProcessId, ParentProcessId
  $children = @{}
  foreach ($p in $all) {
    $parent = [int]$p.ParentProcessId
    if (-not $children.ContainsKey($parent)) { $children[$parent] = @() }
    $children[$parent] += [int]$p.ProcessId
  }
  $queue = [System.Collections.Generic.Queue[int]]::new()
  $queue.Enqueue($RootId)
  $seen = @{}
  $order = @()
  while ($queue.Count -gt 0) {
    $current = $queue.Dequeue()
    if ($seen.ContainsKey($current)) { continue }
    $seen[$current] = $true
    $order += $current
    if ($children.ContainsKey($current)) { foreach ($childPid in $children[$current]) { $queue.Enqueue($childPid) } }
  }
  return $order
}

function Test-PortFree([int]$Port, [object[]]$Snapshot) {
  return -not ($Snapshot | Where-Object { $_.port -eq $Port })
}

function Get-Occupancy([int[]]$Ports, [object[]]$Snapshot) {
  return $Snapshot | Where-Object { $Ports -contains $_.port }
}

function Enter-RunLock([string]$Base) {
  # 并发锁：只挡「同一 base 同时开两个窗口」，不决定数据目录。
  # 锁文件放在 base 的同级（`<base>.lock`），避免把 base 目录提前写成非空、影响原子领取。
  $lock = "$Base.lock"
  $lockDir = Split-Path -Parent $lock
  if ($lockDir -and -not (Test-Path $lockDir)) { New-Item -ItemType Directory -Path $lockDir -Force | Out-Null }
  try {
    $stream = [IO.File]::Open($lock, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    $writer = [IO.StreamWriter]::new($stream)
    $writer.WriteLine((@{ pid = $PID; startedAt = (Get-Date).ToUniversalTime().ToString('o'); script = 'run-p05-sse-window.ps1'; base = $Base } | ConvertTo-Json -Compress))
    $writer.Dispose()
    $stream.Dispose()
  } catch {
    $holder = ''
    try { $holder = Get-Content $lock -Raw -ErrorAction SilentlyContinue } catch {}
    throw "LOCK_HELD: 该 RunRoot 已有窗口持有并发锁：$lock；持有者=$holder"
  }
  $script:RunLockPath = $lock
}

function Exit-RunLock() {
  if ($script:RunLockPath -and (Test-Path $script:RunLockPath)) {
    try { Remove-Item $script:RunLockPath -Force } catch {}
  }
  $script:RunLockPath = $null
}

function Test-RunRootVacant([string]$Path) {
  if (-not (Test-Path -LiteralPath $Path)) { return $true }
  return (Test-Path -LiteralPath $Path -PathType Container) -and
    (@(Get-ChildItem -LiteralPath $Path -Force -ErrorAction Stop).Count -eq 0)
}

function Claim-RunRoot {
  param([string]$Base, [switch]$Exact)
  # 原子领取独立 RunRoot：每次执行（含重试）独占一个新目录，顺序重入不覆盖旧元数据与日志。
  # 原子点 = 在候选目录内 CreateNew 创建 `.run-claim`：并发或顺序的第二个领取者必然失败并换名。
  # 已存在的非空目录一律视为他人产物，不接管（防止旧版目录被覆盖）。
  $attempt = 0
  while ($true) {
    $candidate = $(if ($attempt -eq 0) { $Base } else { "$Base-r$($attempt + 1)" })
    if (-not (Test-RunRootVacant $candidate)) {
      if ($Exact) { throw 'FROZEN_RUNROOT_OCCUPIED' }
      $attempt++
      continue
    }
    if (-not (Test-Path -LiteralPath $candidate)) {
      New-Item -ItemType Directory -Path $candidate -Force | Out-Null
    }
    $claimPath = Join-Path $candidate '.run-claim'
    try {
      $stream = [IO.File]::Open($claimPath, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
      $writer = [IO.StreamWriter]::new($stream)
      $writer.WriteLine((@{ pid = $PID; claimedAt = (Get-Date).ToUniversalTime().ToString('o'); requested = $Base; script = 'run-p05-sse-window.ps1' } | ConvertTo-Json -Compress))
      $writer.Dispose()
      $stream.Dispose()
      return $candidate
    } catch {
      if ($Exact) { throw }
      # 并发另一执行者刚抢到同一候选目录：换名继续领。
      $attempt++
      if ($attempt -gt 64) { throw "RUNROOT_CLAIM_EXHAUSTED: 64 次候选均被占用（base=$Base）" }
    }
  }
}

function Get-ControlledModelApiKey([string]$Path) {
  # 受控回落：与 scripts/observability/jiuwen-bank-artifacts.ps1 的 Get-LocalModelApiKey 同一来源
  #（单点凭据 config/application-local.yml，已 gitignore）。只返回值；调用方不得打印、不得落盘。
  if (-not $Path) { $Path = if ($env:BANK_LOCAL_CONFIG) { $env:BANK_LOCAL_CONFIG } elseif (Test-Path (Join-Path $repoRoot 'demo/mobile-bank-spring-ai/config/application-local.yml')) { Join-Path $repoRoot 'demo/mobile-bank-spring-ai/config/application-local.yml' } else { Join-Path $repoRoot 'config/application-local.yml' } }
  if (-not (Test-Path -LiteralPath $Path)) { return '' }
  foreach ($line in Get-Content -LiteralPath $Path -Encoding utf8) {
    if ($line -match '^\s+api-key:\s*(.+?)\s*$') { return ($Matches[1].Trim().Trim("'").Trim('"')) }
  }
  return ''
}

function Read-ModelEnv([string]$Path) {
  $values = @{}
  if (-not (Test-Path $Path)) { return $values }
  foreach ($line in Get-Content -Path $Path -Encoding utf8) {
    if ($line -match '^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$') {
      $name = $matches[1]
      if ($name -in @('OJ_MODEL_BASE', 'OJ_MODEL_NAME', 'OJ_MODEL_KEY')) {
        $raw = $matches[2].Trim()
        $raw = $raw.Trim("'").Trim('"')
        $values[$name] = $raw
      }
    }
  }
  return $values
}

function Add-V1Segment([string]$Base) {
  $trimmed = $Base.TrimEnd('/')
  if ($trimmed -match '/v1$') { return $trimmed }
  return "$trimmed/v1"
}

function Resolve-ModelSelection([string]$Mode, [string]$EnvFile, [string]$ControlledKeyFile) {
  if ($Mode -eq 'Stub') {
    return [pscustomobject]@{
      mode = 'Stub'; complete = $true; reason = 'explicit_stub'
      base = 'http://127.0.0.1:19309/v1'; name = 'bank-fixture-a'; key = 'fixture-not-a-credential'
      keySource = 'stub-fixture'; realModelQualityClaimed = $false; missing = @()
    }
  }
  $vals = Read-ModelEnv $EnvFile
  $keySource = 'env-file'
  if (-not $vals.ContainsKey('OJ_MODEL_KEY') -or [string]::IsNullOrWhiteSpace($vals['OJ_MODEL_KEY'])) {
    # 仅在缺 OJ_MODEL_KEY 时回落受控来源；仍缺则继续硬失败。
    $controlled = Get-ControlledModelApiKey $ControlledKeyFile
    if ($controlled) { $vals['OJ_MODEL_KEY'] = $controlled; $keySource = 'controlled-local-yml' }
  }
  $missing = @()
  foreach ($name in @('OJ_MODEL_BASE', 'OJ_MODEL_NAME', 'OJ_MODEL_KEY')) {
    if (-not $vals.ContainsKey($name) -or [string]::IsNullOrWhiteSpace($vals[$name])) { $missing += $name }
  }
  if ($missing.Count -gt 0) {
    return [pscustomobject]@{
      mode = 'Real'; complete = $false; reason = 'REAL_MODEL_CONFIG_INCOMPLETE'
      base = $null; name = $null; key = $null; keySource = $null; realModelQualityClaimed = $false; missing = $missing
    }
  }
  return [pscustomobject]@{
    mode = 'Real'; complete = $true; reason = 'real_model_config_present'
    base = (Add-V1Segment $vals['OJ_MODEL_BASE']); name = $vals['OJ_MODEL_NAME']; key = $vals['OJ_MODEL_KEY']
    keySource = $keySource; realModelQualityClaimed = $true; missing = @()
  }
}

function Join-WindowsProcessArguments([string[]]$Arguments) {
  $quoted = foreach ($argument in $Arguments) {
    # Preserve backslashes before embedded quotes and before the closing quote.
    $escaped = [regex]::Replace($argument, '(\\*)"', '$1$1\"')
    $escaped = [regex]::Replace($escaped, '\\+\z', '$0$0')
    '"' + $escaped + '"'
  }
  return $quoted -join ' '
}

function Start-OwnedProcess {
  param(
    [string]$Name, [string]$FilePath, [string[]]$ArgumentList, [string]$WorkingDirectory, [hashtable]$EnvVars, [string]$LogDir,
    # 单线程冷启动（如 394 MB 的 collector）在 JVM 饱和时会被压到极低份额；显式提高其优先级。
    [ValidateSet('Normal', 'AboveNormal', 'High')][string]$PriorityClass = ''
  )
  $saved = @{}
  try {
    if ($EnvVars) {
      foreach ($key in $EnvVars.Keys) {
        $saved[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        $value = if ($null -eq $EnvVars[$key]) { [NullString]::Value } else { [string]$EnvVars[$key] }
        [Environment]::SetEnvironmentVariable($key, $value, 'Process')
      }
    }
    $stdout = Join-Path $LogDir "$Name.out.log"
    $stderr = Join-Path $LogDir "$Name.err.log"
    $proc = Start-Process -FilePath $FilePath -ArgumentList (Join-WindowsProcessArguments $ArgumentList) -WorkingDirectory $WorkingDirectory `
      -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr -WindowStyle Hidden
    # 本机 PowerShell 的 Start-Process 无 -PriorityClass 参数，只能启动后设置。
    if ($PriorityClass) {
      try { $proc.PriorityClass = $PriorityClass } catch { Write-Host "[window] 设置 $Name 优先级失败：$($_.Exception.Message)" }
    }
  } finally {
    foreach ($key in $saved.Keys) {
      $value = if ($null -eq $saved[$key]) { [NullString]::Value } else { $saved[$key] }
      [Environment]::SetEnvironmentVariable($key, $value, 'Process')
    }
  }
  $cim = Get-ProcessInfo $proc.Id
  $record = [pscustomobject]@{
    name = $Name; pid = $proc.Id; createdAt = (Get-CimTime $cim)
    startedAt = (Get-Date).ToUniversalTime().ToString('o'); stdout = $stdout; stderr = $stderr
    priorityClass = $(if ($PriorityClass) { $PriorityClass } else { $null })
  }
  $script:Started += $record
  return $record
}

function Wait-HttpPredicate {
  # -ProcessId>0 时同时盯进程本身：进程已退出立即失败，超时并附 CPU/WS 快照，
  # 用来区分「慢」（仍在消耗 CPU）与「死」（0 CPU、无日志、端口不监听）。
  param([string]$Url, [scriptblock]$Predicate, [int]$TimeoutSec, [string]$Name, [int]$ProcessId = 0)
  $deadline = (Get-Date).AddSeconds($TimeoutSec)
  $last = $null
  while ((Get-Date) -lt $deadline) {
    if ($ProcessId -gt 0 -and -not (Get-ProcessInfo $ProcessId)) {
      return @{ ok = $false; status = $null; error = "process_exited(pid=$ProcessId)"; url = $Url; timeoutSec = $TimeoutSec; exited = $true }
    }
    try {
      $response = Invoke-WebRequest -Uri $Url -TimeoutSec 3 -SkipHttpErrorCheck
      $body = $null
      try { $body = $response.Content | ConvertFrom-Json } catch {}
      if ($response.StatusCode -ge 200 -and $response.StatusCode -lt 300) {
        if (-not $Predicate -or (& $Predicate $body $response)) {
          return @{ ok = $true; status = $response.StatusCode; at = (Get-Date).ToUniversalTime().ToString('o'); url = $Url }
        }
        $last = "status=$($response.StatusCode) predicate_false"
      } else {
        $last = "status=$($response.StatusCode)"
      }
    } catch {
      $last = $_.Exception.Message
    }
    Start-Sleep -Milliseconds 1500
  }
  $processSnapshot = $null
  if ($ProcessId -gt 0) {
    $gp = Get-Process -Id $ProcessId -ErrorAction SilentlyContinue
    if ($gp) {
      $processSnapshot = @{
        pid = $ProcessId; alive = $true
        cpuSeconds = [math]::Round($gp.TotalProcessorTime.TotalSeconds, 2)
        wsMb = [int]($gp.WorkingSet64 / 1MB); threads = $gp.Threads.Count
      }
    }
  }
  return @{ ok = $false; status = $null; error = $last; url = $Url; timeoutSec = $TimeoutSec; process = $processSnapshot }
}

function Wait-TcpPort([int]$Port, [int]$TimeoutSec, [string]$Name) {
  $deadline = (Get-Date).AddSeconds($TimeoutSec)
  while ((Get-Date) -lt $deadline) {
    try {
      $client = [System.Net.Sockets.TcpClient]::new()
      $client.Connect('127.0.0.1', $Port)
      $client.Close()
      return @{ ok = $true; at = (Get-Date).ToUniversalTime().ToString('o') }
    } catch { Start-Sleep -Milliseconds 800 }
  }
  return @{ ok = $false; error = "$Name 端口 $Port 未就绪"; timeoutSec = $TimeoutSec }
}

function Invoke-RedisCommand([int]$Port, [string]$Command) {
  $client = [System.Net.Sockets.TcpClient]::new()
  try {
    $client.Connect('127.0.0.1', $Port)
    $stream = $client.GetStream()
    $writer = [IO.StreamWriter]::new($stream)
    $writer.AutoFlush = $true
    $writer.WriteLine($Command)
    $reader = [IO.StreamReader]::new($stream)
    Start-Sleep -Milliseconds 300
    $text = ''
    while ($stream.DataAvailable) { $text += $reader.ReadLine() }
    return $text
  } finally {
    $client.Close()
  }
}

function Test-ListenerOwned([int]$Port, [int]$RootPid, [object[]]$Snapshot) {
  $listener = $Snapshot | Where-Object { $_.port -eq $Port } | Select-Object -First 1
  if (-not $listener) { return @{ ok = $false; reason = 'no_listener'; port = $Port } }
  $tree = Get-ProcessTreeIds $RootPid
  $owned = $tree -contains $listener.pid
  return @{ ok = $owned; port = $Port; listenerPid = $listener.pid; listenerName = $listener.processName; rootPid = $RootPid; reason = $(if ($owned) { 'owned' } else { 'foreign_listener' }) }
}

function Invoke-Build {
  param([string]$RunDir, [string]$M2Source)
  $result = [ordered]@{ m2 = $null; m2Source = $M2Source; copied = $null; backend = $null; workflow = $null; deps = $null }
  if (-not (Test-Path $M2Source)) { throw "私有 Maven 闭包不存在：$M2Source" }
  # 复制前先核坐标，避免为坏闭包白拷 2.9GB。
  foreach ($coord in @(
      'com/openjiuwen/agent-core-java/0.1.17-obs-bank-consumer-1/agent-core-java-0.1.17-obs-bank-consumer-1.jar',
      'com/openjiuwen/example/bank-acceptance-demo-common/0.1.2/bank-acceptance-demo-common-0.1.2.jar'
    )) {
    if (-not (Test-Path (Join-Path $M2Source $coord))) { throw "闭包缺少坐标：$coord（闭包 $M2Source）" }
  }
  $m2 = Join-Path $RunDir 'm2-repo'
  New-Item -ItemType Directory -Path $m2 -Force | Out-Null
  & robocopy.exe $M2Source $m2 /MIR /NFL /NDL /NJH /NJS /NP /MT:8 | Out-Null
  if ($LASTEXITCODE -ge 8) { throw "robocopy 复制私仓失败：exit=$LASTEXITCODE" }
  $result.copied = @{ at = (Get-Date).ToUniversalTime().ToString('o'); files = @(Get-ChildItem $m2 -Recurse -File).Count }
  $result.m2 = $m2

  $m2Arg = "-Dmaven.repo.local=$($result.m2)"
  $buildDir = Join-Path $RunDir 'build'
  New-Item -ItemType Directory -Path $buildDir -Force | Out-Null
  # mvn 用 Start-Process 重定向落盘：`& mvn ... 2>&1 | Set-Content` 在大输出后会卡住 PowerShell 主线程。
  $mvnExe = (Get-Command mvn.cmd -ErrorAction Stop).Source

  $backendOut = Join-Path $RunDir 'logs/build-backend.log'
  $backendErr = Join-Path $RunDir 'logs/build-backend.err.log'
  $backendProc = Start-Process -FilePath $mvnExe -WorkingDirectory $BACKEND_DIR -NoNewWindow -Wait -PassThru `
    -ArgumentList @('-B', '-q', '-o', "-Dmaven.repo.local=`"$($result.m2)`"", "-Dobservability.build.dir=`"$buildDir/backend`"", '-DskipTests', 'package') `
    -RedirectStandardOutput $backendOut -RedirectStandardError $backendErr
  if ($backendProc.ExitCode -ne 0) { throw "backend 构建失败：exit=$($backendProc.ExitCode)，日志 $backendOut / $backendErr" }
  $backendJar = Get-ChildItem (Join-Path $buildDir 'backend') -Filter 'observability-backend-*.jar' |
    Where-Object { $_.Name -notlike '*sources*' -and $_.Name -notlike '*original*' } | Select-Object -First 1
  if (-not $backendJar) { throw 'backend 构建未产出可执行 jar' }
  $result.backend = @{ jar = $backendJar.FullName; sha256 = (Get-FileHash $backendJar.FullName -Algorithm SHA256).Hash; bytes = $backendJar.Length }

  $srcCopy = Join-Path $buildDir 'workflow-bank-src'
  if (-not (Test-Path $srcCopy)) {
    & robocopy.exe $WORKFLOW_DIR $srcCopy /MIR /XD target logs /NFL /NDL /NJH /NJS /NP /MT:8 | Out-Null
    if ($LASTEXITCODE -ge 8) { throw "workflow-bank 源码复制失败：exit=$LASTEXITCODE" }
  }
  $wfOut = Join-Path $RunDir 'logs/build-workflow-bank.log'
  $wfErr = Join-Path $RunDir 'logs/build-workflow-bank.err.log'
  $wfProc = Start-Process -FilePath $mvnExe -WorkingDirectory $srcCopy -NoNewWindow -Wait -PassThru `
    -ArgumentList @('-B', '-q', '-o', "-Dmaven.repo.local=`"$($result.m2)`"", '-DskipTests', 'package') `
    -RedirectStandardOutput $wfOut -RedirectStandardError $wfErr
  if ($wfProc.ExitCode -ne 0) { throw "workflow-bank 构建失败：exit=$($wfProc.ExitCode)，日志 $wfOut / $wfErr" }
  $wfJar = Get-ChildItem (Join-Path $srcCopy 'target') -Filter 'workflow-bank-*.jar' |
    Where-Object { $_.Name -notlike '*sources*' -and $_.Name -notlike '*original*' } | Select-Object -First 1
  if (-not $wfJar) { throw 'workflow-bank 构建未产出可执行 jar' }
  $result.workflow = @{ jar = $wfJar.FullName; sha256 = (Get-FileHash $wfJar.FullName -Algorithm SHA256).Hash; bytes = $wfJar.Length }

  # 版本摘要：整段捕获再取首行，不用 Select-Object -First 1（对原生命令会挂住管线）。
  $mvnVer = @(& $mvnExe -version 2>&1)
  $javaVer = @(& java -version 2>&1)
  $result.deps = [ordered]@{
    closureSource = $M2Source
    privateRepo = $result.m2
    maven = $(if ($mvnVer.Count -gt 0) { ([string]$mvnVer[0]).Trim() } else { $null })
    java = $(if ($javaVer.Count -gt 0) { ([string]$javaVer[0]).Trim() } else { $null })
    jars = @($result.backend, $result.workflow)
  }
  $result.depsSummary = Join-Path $buildDir 'deps-summary.json'
  Write-JsonFile -Path $result.depsSummary -Object $result.deps
  return $result
}

function Invoke-ChromeFallback {
  param([string]$ArtifactsDir, [int]$CdpPort)
  # 回收判据（定稿）：
  # 1) 进程：以「PID 不存在」为清理完成。身份核验只在进程存活时有意义，pid_not_found 记为已退出、不算残留。
  # 2) 存活中的 PID 必须先核身份（chrome.exe）；核不符（PID 复用/未知进程）不杀，留 skipped 人工处理。
  # 3) profile 目录：以「目录不存在」为独立完成判据，不用进程状态代替。
  # 4) cleanupComplete = 进程不存在 且 profile 不存在 且 CDP 端口无监听。
  $record = [ordered]@{ source = $null; chromePid = $null; profile = $null; identity = $null; killed = $false;
    profileRemoved = $false; processAbsent = $false; profileAbsent = $false; cdpAfter = @(); cleanupComplete = $false }
  $summary = Read-JsonFile (Join-Path $ArtifactsDir 'driver-summary.json')
  if ($summary -and $summary.chromePid) {
    $record.source = 'driver-summary.json'
    $record.chromePid = [int]$summary.chromePid
    $record.profile = $summary.profile
  } else {
    $failure = Read-JsonFile (Join-Path $ArtifactsDir 'driver-failure.json')
    if ($failure -and $failure.ownership -and $failure.ownership.spawnedChromePid) {
      $record.source = 'driver-failure.json'
      $record.chromePid = [int]$failure.ownership.spawnedChromePid
      if ($failure.cleanup -and $failure.cleanup.profile) { $record.profile = $failure.cleanup.profile.dir }
    }
  }
  if ($record.chromePid) {
    $proc = Get-ProcessInfo $record.chromePid
    if ($proc) {
      $record.identity = @{ pid = $record.chromePid; name = $proc.Name; createdAt = (Get-CimTime $proc); verified = ($proc.Name -eq 'chrome.exe') }
      if ($proc.Name -eq 'chrome.exe') {
        $tree = Get-ProcessTreeIds $record.chromePid
        foreach ($treePid in ($tree | Sort-Object -Descending)) {
          Stop-Process -Id $treePid -Force -ErrorAction SilentlyContinue
        }
        Start-Sleep -Seconds 2
        $record.killed = $true
      }
    } else {
      # PID 已不存在：进程清理完成（不核身份），profile 删除结果单独记。
      $record.identity = @{ pid = $record.chromePid; verified = $false; reason = 'pid_not_found' }
      $record.processAbsent = $true
    }
  } else {
    $record.identity = @{ verified = $false; reason = 'no_driver_chrome_record' }
    $record.processAbsent = $true
  }
  if ($record.profile -and $record.profile -like '*p05-sse-chrome-*') {
    try {
      $resolved = [IO.Path]::GetFullPath($record.profile)
      if ($resolved.StartsWith([IO.Path]::GetFullPath($env:TEMP)) -and (Test-Path $resolved)) {
        Remove-Item -Path $resolved -Recurse -Force
        $record.profileRemoved = $true
      }
    } catch {}
    $record.profileAbsent = -not (Test-Path ([IO.Path]::GetFullPath($record.profile)))
  } else {
    $record.profileAbsent = $true
  }
  $record.cdpAfter = @(Get-Listeners @($CdpPort))
  $record.cleanupComplete = ($record.processAbsent -and $record.profileAbsent -and $record.cdpAfter.Count -eq 0)
  return $record
}

function Resolve-CollectorRecorderPlan {
  param([string]$Manifest, [string]$Scope, [string]$RunDir, [string]$RunnerPath,
    [string]$RecorderPath, [string]$CollectorPath, [string]$ConfigPath, [int[]]$UnavailablePorts)
  if ($Scope -ceq 'UNCONFIGURED') {
    if ($Manifest) { throw 'COLLECTOR_RECORDER_SCOPE_REQUIRED' }
    return $null
  }
  if (-not $Manifest) { throw 'COLLECTOR_RECORDER_MANIFEST_REQUIRED' }
  $raw = [IO.File]::ReadAllBytes([IO.Path]::GetFullPath($Manifest))
  $freeze = [Text.Encoding]::UTF8.GetString($raw) | ConvertFrom-Json -AsHashtable
  if ($freeze.runDir -isnot [string] -or -not [IO.Path]::IsPathFullyQualified($freeze.runDir)) {
    throw 'COLLECTOR_RECORDER_MANIFEST_SCOPE_MISMATCH'
  }
  $frozenRunDir = [IO.Path]::GetFullPath($freeze.runDir)
  if ($freeze.scope -cne $Scope -or $frozenRunDir -ine [IO.Path]::GetFullPath($RunDir)) {
    throw 'COLLECTOR_RECORDER_MANIFEST_SCOPE_MISMATCH'
  }
  if ($freeze.port -isnot [long] -or $freeze.port -lt 1 -or $freeze.port -gt 65535 -or $freeze.port -in $UnavailablePorts) {
    throw 'COLLECTOR_RECORDER_MANIFEST_PORT_INVALID'
  }
  $files = @{ runner = $RunnerPath; recorder = $RecorderPath; collector = $CollectorPath; config = $ConfigPath }
  foreach ($role in $files.Keys) {
    $hash = (Get-FileHash -LiteralPath $files[$role] -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($hash -cne $freeze.sha256[$role]) { throw "COLLECTOR_RECORDER_HASH_MISMATCH: $role" }
  }
  $traceSender = $freeze.bankTraceSender
  if ($null -ne $traceSender -and (
      $traceSender.artifactSha256 -cnotmatch '^[0-9a-f]{64}$' -or
      $traceSender.sender -cne 'io.opentelemetry.exporter.sender.grpc.managedchannel.internal.UpstreamGrpcSenderProvider' -or
      $traceSender.peer -cnotmatch '^http://127\.0\.0\.1:[0-9]+$')) {
    throw 'BANK_TRACE_SENDER_FREEZE_INVALID'
  }
  if ($null -ne $traceSender.controlledStop -and (
      $traceSender.controlledStop -isnot [System.Collections.IDictionary] -or
      $traceSender.controlledStop.timeoutMs -isnot [long] -or
      $traceSender.controlledStop.timeoutMs -lt 20 -or $traceSender.controlledStop.timeoutMs -gt 30000)) {
    throw 'BANK_CONTROLLED_STOP_FREEZE_INVALID'
  }
  return @{ port = [int]$freeze.port; scope = $Scope; runDir = $frozenRunDir; bankTraceSender = $traceSender
    freezeSha256 = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($raw)).ToLowerInvariant() }
}

function Start-CollectorRecorder {
  param([hashtable]$Plan, [string]$RunDir, [string]$RecorderPath, [int]$BackendPort, $Backend, [string]$CollectorToken, [string]$PlatformToken)
  if ([string]::IsNullOrWhiteSpace($CollectorToken) -or [string]::IsNullOrWhiteSpace($PlatformToken) `
      -or $CollectorToken -ceq $PlatformToken) {
    throw 'COLLECTOR_RECORDER_DISTINCT_TOKENS_REQUIRED'
  }
  $arguments = @('-B', '-X', 'utf8', $RecorderPath, '--run-dir', $RunDir, '--scope', $Plan.scope,
    '--port', "$($Plan.port)", '--backend-port', "$BackendPort", '--backend-pid', "$($Backend.pid)",
    '--freeze-sha256', $Plan.freezeSha256)
  $python = (Get-Command python.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
  $recorderEnv = @{ P05_RECORDER_INBOUND_TOKEN = $CollectorToken; P05_RECORDER_PLATFORM_TOKEN = $PlatformToken
    OBS_E2E_INGEST_TOKEN = ''; OBS_INGEST_TOKEN = '' }
  $proc = Start-OwnedProcess -Name 'collector-recorder' -FilePath $python -ArgumentList $arguments `
    -WorkingDirectory $RunDir -EnvVars $recorderEnv -LogDir (Join-Path $RunDir 'logs')
  $predicate = { param($body) $body.recorderPid -eq $proc.pid -and $body.freezeSha256 -ceq $Plan.freezeSha256 }.GetNewClosure()
  $ready = Wait-HttpPredicate -Url "http://127.0.0.1:$($Plan.port)/ready" -Predicate $predicate `
    -TimeoutSec 10 -Name 'collector-recorder' -ProcessId $proc.pid
  $listener = Test-ListenerOwned $Plan.port $proc.pid (Get-Listeners @($Plan.port))
  if (-not $ready.ok -or -not $listener.ok) {
    throw "COLLECTOR_RECORDER_NOT_OWNED_OR_READY: $($ready.error), $($listener.reason)"
  }
  return $proc
}

function Set-CollectorRecorderBinding {
  param([hashtable]$Plan, [string]$RunDir, $Recorder, $Collector, $Backend)
  $binding = @{ runId = (Split-Path -Leaf $RunDir); scope = $Plan.scope; freezeSha256 = $Plan.freezeSha256
    recorderPid = $Recorder.pid; collectorPid = $Collector.pid; backendPid = $Backend.pid }
  $path = Join-Path $RunDir 'collector-recorder-binding.json'
  Write-JsonFile "$path.next" $binding
  [IO.File]::Move("$path.next", $path)
  $predicate = { param($body) $body.recorderPid -eq $Recorder.pid -and $body.collectorPid -eq $Collector.pid `
    -and $body.freezeSha256 -ceq $Plan.freezeSha256 }.GetNewClosure()
  $ready = Wait-HttpPredicate -Url "http://127.0.0.1:$($Plan.port)/ready" -Predicate $predicate `
    -TimeoutSec 8 -Name 'collector-recorder-binding' -ProcessId $Recorder.pid
  if (-not $ready.ok) { throw 'COLLECTOR_RECORDER_BINDING_UNVERIFIED' }
  return $binding
}

function Read-CollectorDrainSample([string]$Text) {
  $sample = @{ queue = @{}; inFlight = @{} }
  foreach ($line in ($Text -split '\r?\n')) {
    if ($line -cmatch '^otelcol_exporter_(queue_size|in_flight_requests)\{([^}]+)\}\s+(\d+(?:\.\d+)?)$') {
      $metric = $Matches[1]
      $labels = $Matches[2]
      $value = [double]::Parse($Matches[3], [Globalization.CultureInfo]::InvariantCulture)
      if ($labels -cnotmatch '(?:^|,)exporter="otlp_http/json_backend"(?:,|$)') { continue }
      if ($labels -cnotmatch '(?:^|,)data_type="(logs|metrics|traces)"(?:,|$)') { continue }
      $signal = $Matches[1]
      $bucket = if ($metric -ceq 'queue_size') { $sample.queue } else { $sample.inFlight }
      if ($bucket.ContainsKey($signal)) { throw "Duplicate Collector $metric for $signal" }
      $bucket[$signal] = $value
    }
  }
  return $sample
}

function Read-ScopedDrainProof([string]$RunDir, [string]$Name, [string]$ExpectedScope, [switch]$IncludeRaw) {
  # A window-owned recorder publishes one atomic snapshot derived from raw observations.
  $path = Join-Path $RunDir $Name
  if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { return $null }
  $raw = [IO.File]::ReadAllBytes($path)
  $proof = [Text.Encoding]::UTF8.GetString($raw) | ConvertFrom-Json -AsHashtable
  if ($proof.scope -cne $ExpectedScope -or $ExpectedScope -ceq 'UNCONFIGURED') {
    throw 'PROOF_SCOPE_MISMATCH'
  }
  if ($proof.runId -cne (Split-Path -Leaf $RunDir)) { throw 'PROOF_RUN_MISMATCH' }
  $stream = [IO.MemoryStream]::new($raw)
  try {
    $snapshot = @{ data = $proof; sha256 = (Get-FileHash -InputStream $stream).Hash.ToLowerInvariant() }
    if ($IncludeRaw) { $snapshot.raw = $raw }
    return $snapshot
  }
  finally { $stream.Dispose() }
}

function New-BankTraceJournalBinding {
  param([hashtable]$Plan, [string]$RunDir, [string]$Artifact, $Collector, [int]$CollectorPort)
  if (-not $Plan -or -not $Plan.bankTraceSender) { return $null }
  $frozen = $Plan.bankTraceSender
  $actualPeer = "http://127.0.0.1:$CollectorPort"
  $jar = [IO.Path]::GetFullPath($Artifact)
  $hash = (Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash.ToLowerInvariant()
  if ($hash -cne $frozen.artifactSha256 -or $actualPeer -cne $frozen.peer -or [IO.Path]::GetFullPath($RunDir) -ine $Plan.runDir) {
    throw 'BANK_TRACE_LAUNCH_BINDING_MISMATCH'
  }
  if (-not (Test-PidIdentity $Collector.pid $Collector.createdAt).ok -or
      -not (Test-ListenerOwned $CollectorPort $Collector.pid (Get-Listeners @($CollectorPort))).ok) {
    throw 'BANK_TRACE_COLLECTOR_PEER_UNVERIFIED'
  }
  $journal = Join-Path $RunDir 'workflow-trace-sender.jsonl'
  if (Test-Path -LiteralPath $journal) { throw 'BANK_TRACE_JOURNAL_ALREADY_EXISTS' }
  if ($null -ne $frozen.controlledStop -and (Test-Path -LiteralPath (Join-Path $RunDir 'workflow-bank-stop-receipt.json'))) {
    throw 'BANK_STOP_RECEIPT_ALREADY_EXISTS'
  }
  return @{ runId = (Split-Path -Leaf $RunDir); scope = $Plan.scope; bankPid = $null; peer = $actualPeer
    collectorPid = $Collector.pid; sender = $frozen.sender; journalPath = $journal
    artifact = $jar; artifactSha256 = $hash; freezeSha256 = $Plan.freezeSha256; controlledStop = $frozen.controlledStop }
}

function Read-BankTraceJournal {
  param([string]$RunDir, [string]$ExpectedScope, $BankProcess, [hashtable]$Binding)
  $result = [ordered]@{ status = 'NOT_PROVEN'; reason = 'BANK_TRACE_BINDING_MISSING'; journalSha256 = $null
    expectedBatches = 0; matched = @(); warnings = @(); journalClosed = $false; terminalComplete = $false; closedAtUtc = $null }
  if (-not $Binding -or -not $BankProcess) { return $result }
  try {
    $path = [IO.Path]::GetFullPath($Binding.journalPath)
    if ($Binding.runId -cne (Split-Path -Leaf $RunDir) -or $Binding.scope -cne $ExpectedScope -or
        $Binding.bankPid -ne $BankProcess.pid -or (Split-Path -Parent $path) -ine [IO.Path]::GetFullPath($RunDir) -or
        $Binding.artifactSha256 -cnotmatch '^[0-9a-f]{64}$' -or $Binding.freezeSha256 -cnotmatch '^[0-9a-f]{64}$') {
      $result.reason = 'BANK_TRACE_BINDING_MISMATCH'
      return $result
    }
    $result.reason = 'BANK_TRACE_ARTIFACT_MISMATCH'
    if ((Get-FileHash -LiteralPath $Binding.artifact -Algorithm SHA256).Hash.ToLowerInvariant() -cne $Binding.artifactSha256) {
      return $result
    }
    $result.reason = 'BANK_TRACE_JOURNAL_MISSING'
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { return $result }
    $bytes = [IO.File]::ReadAllBytes($path)
    $result.journalSha256 = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes)).ToLowerInvariant()
    $rows = @(foreach ($line in ([Text.Encoding]::UTF8.GetString($bytes) -split '\r?\n')) {
      if (-not [string]::IsNullOrWhiteSpace($line)) { $line | ConvertFrom-Json -AsHashtable -ErrorAction Stop }
    })
    $result.reason = 'BANK_TRACE_JOURNAL_IDENTITY_MISMATCH'
    if (-not $rows.Count -or @($rows | Where-Object {
      $_.schemaVersion -isnot [long] -or $_.schemaVersion -ne 1 -or $_.runId -cne $Binding.runId -or
      $_.scope -cne $Binding.scope -or $_.bankPid -isnot [long] -or $_.bankPid -ne $Binding.bankPid -or
      $_.sender -cne $Binding.sender -or $_.peer -cne $Binding.peer -or $_.signal -cne 'traces' -or $_.transport -cne 'OTLP_GRPC'
    }).Count) { return $result }
    $closed = @($rows | Where-Object event -ceq 'SENDER_CLOSED')
    $result.journalClosed = $closed.Count -eq 1 -and $rows[-1].event -ceq 'SENDER_CLOSED'
    if ($result.journalClosed) { $result.closedAtUtc = $rows[-1].atUtc }
    $send = @($rows | Where-Object event -ceq 'SEND')
    $result.expectedBatches = $send.Count
    $result.reason = 'BANK_TRACE_JOURNAL_INCOMPLETE'
    if (-not $send.Count -or
        @($send | Where-Object { $_.batch -isnot [long] -or $_.batch -le 0 }).Count -or
        @($send.batch | Sort-Object -Unique).Count -ne $send.Count) { return $result }
    $outcomes = @($rows | Where-Object { $_.event -cnotin @('SEND', 'SENDER_CLOSED') })
    if (@($outcomes | Where-Object { $_.batch -isnot [long] -or $_.batch -cnotin $send.batch }).Count) { return $result }
    $terminalEvents = @('ACKNOWLEDGED', 'PARTIAL_REJECTION', 'MALFORMED_RESPONSE', 'GRPC_ERROR', 'TRANSPORT_ERROR', 'REQUEST_UNVERIFIED')
    $terminalCount = 0
    $result.reason = 'BANK_TRACE_RESPONSE_UNVERIFIED'
    foreach ($batch in $send) {
      $responses = @($outcomes | Where-Object batch -eq $batch.batch)
      if ($responses.Count -ne 1 -or [Array]::IndexOf($rows, $responses[0]) -le [Array]::IndexOf($rows, $batch)) { continue }
      $ack = $responses[0]
      if ($ack.event -cin $terminalEvents) { $terminalCount++ }
      if ($ack.event -cne 'ACKNOWLEDGED' -or $ack.code -isnot [long] -or $ack.code -ne 0 -or
          $ack.requestSha256 -cnotmatch '^[0-9a-f]{64}$' -or $ack.transportAttempt -isnot [long] -or $ack.transportAttempt -le 0 -or
          $ack.responseDecodeSource -cne 'MANAGED_GRPC_UNARY_OTLP_TRACE_RESPONSE' -or
          $ack.rejectedSpans -isnot [long] -or $ack.rejectedSpans -ne 0 -or
          $ack.responseWarning -isnot [bool] -or $ack.responseSha256 -cnotmatch '^[0-9a-f]{64}$') { continue }
      $row = @{ signal = 'traces'; batch = $batch.batch; requestSha256 = $ack.requestSha256; transportAttempt = $ack.transportAttempt
        transport = $ack.transport; code = $ack.code; responseSha256 = $ack.responseSha256; responseWarning = $ack.responseWarning }
      $result.matched += $row
      if ($ack.responseWarning) { $result.warnings += $row }
    }
    $result.terminalComplete = $result.journalClosed -and $rows[-1].batch -is [long] -and
        $rows[-1].batch -eq $send.Count -and $terminalCount -eq $send.Count
    if (-not $result.journalClosed) {
      $result.reason = 'BANK_TRACE_JOURNAL_NOT_SEALED'
    } elseif ($result.matched.Count -eq $send.Count) {
      $result.status = 'MATCHED'
      $result.reason = $null
    }
  } catch {
    $result.reason = 'BANK_TRACE_JOURNAL_UNREADABLE'
    $result.matched = @()
    $result.warnings = @()
  }
  return $result
}


function ConvertFrom-BankStopTime($Value) {
  # ConvertFrom-Json may deserialize an ISO timestamp as DateTime or as text.
  if ($Value -is [datetime] -and $Value.Kind -eq [DateTimeKind]::Utc) { return [datetimeoffset]$Value }
  $stamp = [datetimeoffset]::MinValue
  if ($Value -is [string] -and $Value -cmatch 'Z$' -and
      [datetimeoffset]::TryParse($Value, [Globalization.CultureInfo]::InvariantCulture,
        [Globalization.DateTimeStyles]::RoundtripKind, [ref]$stamp)) { return $stamp }
  return $null
}

function Read-BankControlledStopEvidence {
  param([string]$RunDir, [string]$ExpectedScope, $BankProcess, [hashtable]$Binding, $TraceTransport)
  $result = @{ status = 'NOT_PROVEN'; reason = 'BANK_STOP_RECEIPT_MISSING'; receiptSha256 = $null }
  if (-not $Binding -or $null -eq $Binding.controlledStop -or -not $BankProcess) { return $result }
  try {
    $snapshot = Read-ScopedDrainProof $RunDir 'workflow-bank-stop-receipt.json' $ExpectedScope
    if (-not $snapshot) { return $result }
    $proof = $snapshot.data
    $result.receiptSha256 = $snapshot.sha256
    $result.reason = 'BANK_STOP_RECEIPT_IDENTITY_MISMATCH'
    if ($proof.schemaVersion -isnot [long] -or $proof.schemaVersion -ne 1 -or
        $proof.bankPid -isnot [long] -or $proof.bankPid -ne $BankProcess.pid -or
        $Binding.bankPid -ne $BankProcess.pid -or $proof.runId -cne $Binding.runId -or
        $proof.scope -cne $Binding.scope) { return $result }
    $result.reason = 'BANK_STOP_WORKERS_UNVERIFIED'
    if ($proof.status -cne 'QUIESCED' -or $proof.workerState -cne 'QUIESCED' -or
        $proof.accepted -isnot [long] -or $proof.accepted -le 0 -or
        $proof.completed -isnot [long] -or $proof.completed -ne $proof.accepted -or
        $proof.settled -isnot [long] -or $proof.settled -ne $proof.accepted -or
        $proof.lastInputSha256 -cnotmatch '^[0-9a-f]{64}$' -or
        $proof.lastAcceptedRequestId -isnot [string] -or
        $proof.lastAcceptedRequestId -cnotmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$') { return $result }
    $result.reason = 'BANK_STOP_SENDER_SEAL_UNVERIFIED'
    if (-not $TraceTransport.terminalComplete -or $TraceTransport.expectedBatches -lt 1 -or
        $proof.senderSeal.journalSha256 -cne $TraceTransport.journalSha256 -or
        $proof.senderSeal.batches -isnot [long] -or $proof.senderSeal.batches -ne $TraceTransport.expectedBatches -or
        $proof.senderSeal.closedAtUtc -cne $TraceTransport.closedAtUtc) { return $result }
    $result.reason = 'BANK_STOP_TIME_UNVERIFIED'
    $cutoff = ConvertFrom-BankStopTime $proof.stoppedAtUtc
    $closed = ConvertFrom-BankStopTime $proof.senderSeal.closedAtUtc
    $observed = ConvertFrom-BankStopTime $proof.observedAtUtc
    $processObserved = ConvertFrom-BankStopTime $BankProcess.observedAt
    if (-not $cutoff -or -not $closed -or -not $observed -or -not $processObserved -or
        $cutoff -gt $closed -or $closed -gt $observed -or $observed -gt $processObserved) { return $result }
    $result.status = 'QUIESCED'
    $result.reason = $null
    $result.stoppedAtUtc = $observed.ToUniversalTime().ToString('o')
    $result.inputCutoffAtUtc = $cutoff.ToUniversalTime().ToString('o')
    $result.senderClosedAtUtc = $closed.ToUniversalTime().ToString('o')
    $result.lastInputSha256 = $proof.lastInputSha256
    $result.lastAcceptedRequestId = $proof.lastAcceptedRequestId
    $result.inputHashSource = 'BANK_CAPTURED_HTTP_BODY'
    $result.accepted = $proof.accepted
    $result.completed = $proof.completed
    $result.settled = $proof.settled
  } catch { $result.reason = 'BANK_STOP_RECEIPT_UNREADABLE' }
  return $result
}

function Invoke-BankControlledStop {
  param([string]$RunDir, $BankProcess, [hashtable]$Binding, [int]$BankPort, [string]$Token)
  $result = @{ status = 'NOT_PROVEN'; reason = 'BANK_STOP_LAUNCH_UNVERIFIED'; http = $null; receiptSha256 = $null }
  if (-not $Binding -or $null -eq $Binding.controlledStop -or $Token.Length -lt 32 -or
      $Binding.bankPid -ne $BankProcess.pid -or
      -not (Test-PidIdentity $BankProcess.pid $BankProcess.createdAt).ok -or
      -not (Test-ListenerOwned $BankPort $BankProcess.pid (Get-Listeners @($BankPort))).ok) { return $result }
  try {
    $url = "http://127.0.0.1:$BankPort/internal/workflow-bank/drain"
    # The bank bounds worker stop, delivery-worker close (25s), and provider flush/shutdown (20s).
    $timeout = [int][math]::Ceiling($Binding.controlledStop.timeoutMs / 1000.0) + 50
    $arguments = @{Uri = $url; Method = 'Post'; Body = ''; NoProxy = $true; SkipHttpErrorCheck = $true
      MaximumRedirection = 0; Headers = @{ 'X-Workflow-Drain-Token' = $Token }}
    if ((Get-Command Invoke-WebRequest).Parameters.ContainsKey('OperationTimeoutSeconds')) {
      $arguments.ConnectionTimeoutSeconds = 5
      $arguments.OperationTimeoutSeconds = $timeout
    } else {
      $arguments.TimeoutSec = $timeout
    }
    $response = Invoke-WebRequest @arguments
    $result.http = [int]$response.StatusCode
    $result.reason = 'BANK_STOP_HTTP_UNVERIFIED'
    if ($result.http -ne 200) { return $result }
    $result.reason = 'BANK_STOP_RESPONSE_MISMATCH'
    $snapshot = Read-ScopedDrainProof $RunDir 'workflow-bank-stop-receipt.json' $Binding.scope -IncludeRaw
    if (-not $snapshot) { return $result }
    $body = if ($response.Content -is [byte[]]) { [Text.Encoding]::UTF8.GetString($response.Content) } else { [string]$response.Content }
    $file = [Text.Encoding]::UTF8.GetString($snapshot.raw)
    if ($body.Trim() -cne $file.Trim()) { return $result }
    $result.receiptSha256 = $snapshot.sha256
    $result.status = 'MATCHED'
    $result.reason = $null
  } catch { $result.reason = 'BANK_STOP_CONTROL_FAILED' }
  return $result
}

function Read-BankDrainEvidence([string]$RunDir, [string]$ExpectedScope, $BankProcess, [hashtable]$TraceBinding, [hashtable]$ControlAttempt) {
  $result = [ordered]@{
    stop = @{ status = 'NOT_PROVEN' }; exporterAck = @{ status = 'NOT_PROVEN'; matched = @() }
    sourceSha256 = $null; error = $null; traceTransport = $null
  }
  if (-not $BankProcess -or $ExpectedScope -ceq 'UNCONFIGURED') { return $result }
  $result.traceTransport = Read-BankTraceJournal $RunDir $ExpectedScope $BankProcess $TraceBinding
  if ($null -ne $TraceBinding.controlledStop) {
    $result.stop = Read-BankControlledStopEvidence $RunDir $ExpectedScope $BankProcess $TraceBinding $result.traceTransport
    if ($result.stop.status -ceq 'QUIESCED' -and ($ControlAttempt.status -cne 'MATCHED' -or
        $ControlAttempt.receiptSha256 -cne $result.stop.receiptSha256)) {
      $result.stop.status = 'NOT_PROVEN'
      $result.stop.reason = 'BANK_STOP_CONTROL_UNVERIFIED'
    }
  }
  try {
    $snapshot = Read-ScopedDrainProof $RunDir 'bank-exporter-drain-proof.json' $ExpectedScope
    if (-not $snapshot) { return $result }
    $proof = $snapshot.data
    if ($proof.bankPid -ne $BankProcess.pid) { throw 'BANK_PROOF_PROCESS_MISMATCH' }
    $result.sourceSha256 = $snapshot.sha256
    $sealedAt = [datetimeoffset]::MinValue
    $stopAt = [datetimeoffset]::Parse($BankProcess.observedAt)
    if ($null -eq $TraceBinding.controlledStop -and $proof.stop.lastInputSha256 -cmatch '^[0-9a-f]{64}$' -and
        $proof.stop.receiptSha256 -cmatch '^[0-9a-f]{64}$' -and
        [datetimeoffset]::TryParse([string]$proof.stop.stoppedAtUtc, [ref]$sealedAt) -and $sealedAt -le $stopAt) {
      $result.stop = @{ status = 'QUIESCED'; stoppedAtUtc = $sealedAt.ToUniversalTime().ToString('o')
        lastInputSha256 = $proof.stop.lastInputSha256; receiptSha256 = $proof.stop.receiptSha256 }
    }
    $expected = @($proof.expected | Where-Object { $_ })
    $keys = @(foreach ($batch in $expected) {
      if ($batch.signal -ceq 'traces') { "traces:$($batch.batch)" }
      else { "$($batch.signal):$($batch.requestSha256)" }
    })
    if (@($keys | Sort-Object -Unique).Count -ne $expected.Count) { throw 'DUPLICATE_BANK_BATCH' }
    $traceExpected = @($expected | Where-Object signal -ceq 'traces')
    $traceInventoryComplete = -not $TraceBinding -or ($result.traceTransport.status -ceq 'MATCHED' -and
        $traceExpected.Count -eq $result.traceTransport.expectedBatches)
    $matched = @(foreach ($batch in $expected) {
      if ($batch.signal -cnotin @('logs', 'metrics', 'traces') -or $batch.requestSha256 -cnotmatch '^[0-9a-f]{64}$') {
        throw 'INVALID_BANK_BATCH'
      }
      if ($batch.signal -ceq 'traces') {
        if ($batch.batch -is [long] -and $batch.batch -gt 0 -and $batch.transportAttempt -is [long] -and
            $batch.transportAttempt -gt 0 -and $result.traceTransport.status -ceq 'MATCHED') {
          $result.traceTransport.matched | Where-Object {
            $_.batch -eq $batch.batch -and $_.requestSha256 -ceq $batch.requestSha256 -and $_.transportAttempt -eq $batch.transportAttempt
          } | Select-Object -First 1
        }
        continue
      }
      $ack = $proof.acks | Where-Object {
        $_.signal -ceq $batch.signal -and $_.requestSha256 -ceq $batch.requestSha256 -and $_.code -is [long] -and
        (($_.transport -ceq 'OTLP_HTTP' -and $_.code -eq 200) -or ($_.transport -ceq 'OTLP_GRPC' -and $_.code -eq 0)) -and
        $_.responseSha256 -cmatch '^[0-9a-f]{64}$'
      } | Select-Object -Last 1
      if ($ack) {
        @{ signal = $batch.signal; requestSha256 = $batch.requestSha256; transport = $ack.transport
          code = $ack.code; responseSha256 = $ack.responseSha256 }
      }
    })
    $result.exporterAck = @{
      status = $(if ($traceInventoryComplete -and $expected.Count -gt 0 -and $matched.Count -eq $expected.Count) { 'MATCHED' } else { 'NOT_PROVEN' })
      expectedCount = $expected.Count; matched = $matched; traceInventoryComplete = $traceInventoryComplete
    }
  } catch {
    $result.error = $_.Exception.Message
  }
  return $result
}

function Read-CollectorAckProof([string]$RunDir, [int]$CollectorPid, [int]$BackendPid, [string]$ExpectedScope,
    [int]$RecorderPid, [string]$FreezeSha256) {
  $snapshot = Read-ScopedDrainProof $RunDir 'collector-drain-proof.json' $ExpectedScope
  if (-not $snapshot) { return $null }
  $proof = $snapshot.data
  if ($proof.collectorPid -ne $CollectorPid -or $proof.backendPid -ne $BackendPid -or -not $proof.expected) {
    throw 'COLLECTOR_PROOF_PROCESS_OR_BATCH_MISMATCH'
  }

  if ($RecorderPid -gt 0 -and ($proof.recorderPid -ne $RecorderPid -or $proof.freezeSha256 -cne $FreezeSha256)) {
    throw 'COLLECTOR_PROOF_RECORDER_MISMATCH'
  }
  $batches = @($proof.expected)
  $keys = @($batches | ForEach-Object { "$($_.signal):$($_.bodySha256)" } | Sort-Object -Unique)
  if ($keys.Count -ne $batches.Count) { throw 'Duplicate expected Collector batch' }
  $signals = @($batches | ForEach-Object { $_.signal } | Sort-Object -Unique)
  $matched = foreach ($batch in $batches) {
    if ($batch.signal -cnotin @('logs', 'metrics', 'traces') -or $batch.bodySha256 -cnotmatch '^[0-9a-f]{64}$') {
      throw 'Malformed expected Collector batch'
    }
    $traceBatch = $batch.signal -ceq 'traces'
    if ($traceBatch -and ($batch.recordCount -isnot [long] -or $batch.recordCount -le 0)) {
      throw 'TRACE_EXPECTED_COUNT_UNVERIFIED'
    }
    $ack = @($proof.attempts | Where-Object {
      $_.signal -ceq $batch.signal -and $_.bodySha256 -ceq $batch.bodySha256 -and
      $_.http -is [long] -and $_.http -eq 200 -and $_.appCode -is [long] -and $_.appCode -eq 0 -and
      $_.responseSha256 -cmatch '^[0-9a-f]{64}$' -and
      (-not $traceBatch -or (
        $_.collectorResponseFlushed -is [bool] -and $_.collectorResponseFlushed -and
        $_.parsed -is [long] -and $_.parsed -eq $batch.recordCount -and
        $_.failed -is [long] -and $_.failed -eq 0 -and
        $_.quarantined -is [long] -and $_.quarantined -eq 0 -and
        $_.partial -is [bool] -and -not $_.partial
      ))
    } | Select-Object -Last 1)
    if ($ack) {
      [ordered]@{ signal = $batch.signal; bodySha256 = $batch.bodySha256; http = $ack[0].http
        appCode = $ack[0].appCode; responseSha256 = $ack[0].responseSha256 }
    }
  }
  return [ordered]@{
    scope = $proof.scope; signals = $signals; expectedCount = $batches.Count; matched = @($matched | Where-Object { $_ })
    sourceSha256 = $snapshot.sha256
  }
}

function Wait-CollectorDrain {
  param([string]$RunDir, $Collector, $Backend, $Recorder, [hashtable]$RecorderPlan, [bool]$UpstreamStopped, [int]$TimeoutSec, [int]$MetricsPort, [int]$BackendPort, [string]$ExpectedScope, $BankEvidence)
  $receipt = [ordered]@{
    status = 'NOT_PROVEN'; reason = 'UPSTREAM_STOP_UNVERIFIED'; queueStatus = 'NOT_OBSERVED'
    downstreamAckStatus = 'NOT_PROVEN'; downstreamDrainStatus = 'NOT_PROVEN'; upstreamStopped = $UpstreamStopped
    expectedScope = $ExpectedScope
    startedAt = (Get-Date).ToUniversalTime().ToString('o'); timeoutSec = $TimeoutSec; samples = 0
    lastSample = $null; lastProbeError = $null; proof = $null; platformListening = $false
  }
  $lastMetrics = $null
  try {
    if ($ExpectedScope -ceq 'UNCONFIGURED') { $receipt.reason = 'DRAIN_PROFILE_NOT_FROZEN'; return $receipt }
    if (-not $UpstreamStopped) { return $receipt }
    if (-not $Recorder -or -not $RecorderPlan -or -not (Test-PidIdentity $Recorder.pid $Recorder.createdAt).ok) {
      $receipt.reason = 'DRAIN_RECORDER_OWNERSHIP_UNVERIFIED'
      return $receipt
    }
    $identity = if ($Backend) { Test-PidIdentity $Backend.pid $Backend.createdAt }
    $listeners = @(Get-Listeners @($MetricsPort, $BackendPort, $RecorderPlan.port))
    $recorderListener = Test-ListenerOwned $RecorderPlan.port $Recorder.pid $listeners
    $backendListener = Test-ListenerOwned $BackendPort $Backend.pid $listeners
    $collectorListener = Test-ListenerOwned $MetricsPort $Collector.pid $listeners
    $receipt.initialOwnership = @{ backendIdentity = $identity; backend = $backendListener; collector = $collectorListener; recorder = $recorderListener; snapshot = $listeners }
    if (-not $identity.ok -or -not $backendListener.ok -or -not $collectorListener.ok -or -not $recorderListener.ok) {
      $receipt.reason = 'DRAIN_ENDPOINT_OWNERSHIP_UNVERIFIED'
      return $receipt
    }
    $receipt.platformListening = $true
    $watch = [Diagnostics.Stopwatch]::StartNew()
    do {
      $receipt.reason = 'DRAIN_TIMEOUT'
      $receipt.lastProbeError = $null
      try {
        $reply = Invoke-WebRequest -Uri "http://127.0.0.1:$($MetricsPort)/metrics" -TimeoutSec 1 -NoProxy
        $lastMetrics = $reply.Content
        $sample = Read-CollectorDrainSample $lastMetrics
        $receipt.proof = $null
        $receipt.downstreamAckStatus = 'NOT_PROVEN'
        $receipt.samples++
        $receipt.lastSample = $sample
        try { $receipt.proof = Read-CollectorAckProof $RunDir $Collector.pid $Backend.pid $ExpectedScope $Recorder.pid $RecorderPlan.freezeSha256 }
        catch { $receipt.lastProbeError = $_.Exception.Message }
        $signals = @($receipt.proof.signals)
        $missingQueue = @(@('logs', 'metrics', 'traces') | Where-Object { -not $sample.queue.ContainsKey($_) })
        $nonzero = @($sample.queue.Values | Where-Object { $_ -gt 0 }) + @($sample.inFlight.Values | Where-Object { $_ -gt 0 })
        $missingFlight = @($signals | Where-Object { $_ -and -not $sample.inFlight.ContainsKey($_) })
        $receipt.queueStatus = if ($nonzero.Count) { 'PENDING' } elseif ($missingQueue.Count -or $missingFlight.Count -or -not $receipt.proof) {
          'INCOMPLETE'
        } else { 'ZERO' }
        $receipt.downstreamAckStatus = if ($receipt.proof -and $receipt.proof.matched.Count -eq $receipt.proof.expectedCount) {
          'MATCHED'
        } else { 'NOT_PROVEN' }
        if ($receipt.queueStatus -eq 'ZERO' -and $receipt.downstreamAckStatus -eq 'MATCHED') {
          $listeners = @(Get-Listeners @($MetricsPort, $BackendPort, $RecorderPlan.port))
          $receipt.platformListening = (Test-ListenerOwned $BackendPort $Backend.pid $listeners).ok
          if ($receipt.platformListening -and (Test-ListenerOwned $MetricsPort $Collector.pid $listeners).ok `
              -and (Test-ListenerOwned $RecorderPlan.port $Recorder.pid $listeners).ok `
              -and (Test-PidIdentity $Recorder.pid $Recorder.createdAt).ok) {
            $receipt.downstreamDrainStatus = 'DRAINED'
            if ($BankEvidence.stop.status -ceq 'QUIESCED') {
              $receipt.status = 'DRAINED'
              $receipt.reason = $null
            } else {
              $receipt.reason = 'BANK_QUIESCENCE_UNVERIFIED'
            }
          } else {
            $receipt.reason = 'DRAIN_ENDPOINT_LOST'
          }
          return $receipt
        }
      } catch {
        $receipt.lastProbeError = $_.Exception.Message
      }
      if ($watch.Elapsed.TotalSeconds -lt $TimeoutSec) { Start-Sleep -Milliseconds 250 }
    } while ($watch.Elapsed.TotalSeconds -lt $TimeoutSec)
    $listeners = @(Get-Listeners @($BackendPort))
    $receipt.platformListening = (Test-ListenerOwned $BackendPort $Backend.pid $listeners).ok
    if ($receipt.lastProbeError -ceq 'PROOF_SCOPE_MISMATCH') { $receipt.reason = 'PROOF_SCOPE_MISMATCH' }
    elseif ($receipt.queueStatus -eq 'ZERO') { $receipt.reason = 'DOWNSTREAM_ACK_UNVERIFIED' }
    return $receipt
  } finally {
    if ($null -ne $lastMetrics) {
      $path = Join-Path $RunDir 'collector-drain-last-metrics.txt'
      Set-Content -LiteralPath $path -Value $lastMetrics -Encoding utf8 -NoNewline
      $receipt.lastMetrics = @{ path = $path; sha256 = (Get-FileHash -LiteralPath $path).Hash.ToLowerInvariant() }
    }
    $receipt.endedAt = (Get-Date).ToUniversalTime().ToString('o')
  }
}

function Invoke-Recycle {
  param([string]$RunDir, [Alias('Ports')][int[]]$OwnedPorts)
  $receipt = [ordered]@{
    startedAt = (Get-Date).ToUniversalTime().ToString('o')
    order = @('ui', 'workflow-bank', 'stub-model', 'collector', 'collector-recorder', 'backend', 'redis')
    stopped = @(); skipped = @(); portsAfter = @(); pidsAfter = @(); chrome = $null; verified = $false
    collectorDrain = @{ status = 'NOT_PROVEN'; reason = 'COLLECTOR_NOT_OWNED_OR_NOT_RUNNING' }
    controlledBankStop = $null
    bankProcess = $null; bankEvidence = $null
  }
  foreach ($name in $receipt.order) {
    $entries = @($script:Started | Where-Object { $_.name -eq $name })
    foreach ($entry in $entries) {
      $identity = Test-PidIdentity $entry.pid $entry.createdAt
      if ($identity.reason -eq 'pid_not_found') {
        # 组件自行退出：不是残留，也不属于身份不符；单独记录，不阻断 verified。
        $receipt.stopped += [ordered]@{ name = $name; pid = $entry.pid; alreadyExited = $true; stopMode = 'ALREADY_EXITED'; observedAt = (Get-Date).ToUniversalTime().ToString('o') }
        continue
      }
      if (-not $identity.ok) {
        $receipt.skipped += [ordered]@{ name = $name; pid = $entry.pid; reason = "IDENTITY_MISMATCH: $($identity.reason)"; expected = $identity.expected; actual = $identity.actual }
        continue
      }
      if ($name -eq 'collector') {
        $bank = @($script:Started | Where-Object name -eq 'workflow-bank')
        $upstream = @($receipt.stopped | Where-Object { $_.name -in @('ui', 'workflow-bank') })
        $bankStopped = $bank.Count -eq 1 -and $upstream.pid -contains $bank[0].pid
        $upstreamUnverified = @($upstream | Where-Object { $_.aliveAfter -or $_.treePidsAfter.Count }).Count -gt 0 -or
          @($receipt.skipped | Where-Object { $_.name -in @('ui', 'workflow-bank') }).Count -gt 0
        $receipt.bankProcess = $upstream | Where-Object name -eq 'workflow-bank' | Select-Object -First 1
        $receipt.bankEvidence = Read-BankDrainEvidence $RunDir $script:CollectorDrainScope $receipt.bankProcess $script:BankTraceJournalBinding $receipt.controlledBankStop
        $backend = $script:Started | Where-Object name -eq 'backend' | Select-Object -First 1
        $recorder = $script:Started | Where-Object name -eq 'collector-recorder' | Select-Object -First 1
        try {
          $receipt.collectorDrain = Wait-CollectorDrain -RunDir $RunDir -Collector $entry -Backend $backend `
            -Recorder $recorder -RecorderPlan $script:CollectorRecorderPlan -UpstreamStopped ($bankStopped -and -not $upstreamUnverified) -TimeoutSec $CollectorDrainTimeoutSec -MetricsPort $script:PORTS.prometheus -BackendPort $script:PORTS.backend -ExpectedScope $script:CollectorDrainScope -BankEvidence $receipt.bankEvidence
        } catch {
          $receipt.collectorDrain = @{ status = 'NOT_PROVEN'; reason = 'DRAIN_PROBE_FAILED'; error = $_.Exception.Message }
        }
        $identity = Test-PidIdentity $entry.pid $entry.createdAt
        if (-not $identity.ok) {
          if ($identity.reason -eq 'pid_not_found') {
            $receipt.stopped += [ordered]@{ name = $name; pid = $entry.pid; alreadyExited = $true; stopMode = 'ALREADY_EXITED'; observedAt = (Get-Date).ToUniversalTime().ToString('o') }
          } else {
            $receipt.skipped += [ordered]@{ name = $name; pid = $entry.pid; reason = "IDENTITY_MISMATCH_AFTER_DRAIN: $($identity.reason)" }
          }
          continue
        }
      }
      if ($name -ceq 'workflow-bank' -and $null -ne $script:BankTraceJournalBinding.controlledStop) {
        $stopArguments = @{RunDir = $RunDir; BankProcess = $entry; Binding = $script:BankTraceJournalBinding
          BankPort = $script:PORTS.java; Token = $script:BankControlledStopToken}
        $receipt.controlledBankStop = Invoke-BankControlledStop @stopArguments
        $identity = Test-PidIdentity $entry.pid $entry.createdAt
        if (-not $identity.ok) {
          if ($identity.reason -ceq 'pid_not_found') {
            $receipt.stopped += [ordered]@{name = $name; pid = $entry.pid; alreadyExited = $true
              stopMode = 'ALREADY_EXITED'; observedAt = (Get-Date).ToUniversalTime().ToString('o')}
          } else {
            $receipt.skipped += [ordered]@{name = $name; pid = $entry.pid; reason = "IDENTITY_MISMATCH_AFTER_BANK_CONTROL: $($identity.reason)"}
          }
          continue
        }
      }
      $tree = @(Get-ProcessTreeIds $entry.pid)
      $forceAt = (Get-Date).ToUniversalTime().ToString('o')
      foreach ($treePid in ($tree | Sort-Object -Descending)) {
        Stop-Process -Id $treePid -Force -ErrorAction SilentlyContinue
      }
      $stoppedAt = (Get-Date).ToUniversalTime().ToString('o')
      $stillAlive = [bool](Get-ProcessInfo $entry.pid)
      if ($stillAlive) {
        Stop-Process -Id $entry.pid -Force -ErrorAction SilentlyContinue
        Start-Sleep -Milliseconds 500
      }
      $receipt.stopped += [ordered]@{
        name = $name; pid = $entry.pid; startedAt = $entry.startedAt; stoppedAt = $stoppedAt
        stopMode = 'FORCE_REQUESTED'; observedAt = $forceAt
        treeSize = $tree.Count; aliveAfter = [bool](Get-ProcessInfo $entry.pid)
        treePidsAfter = @($tree | Where-Object { $_ -ne $entry.pid -and (Get-ProcessInfo $_) })
      }
    }
  }
  $artifactDir = Get-ChildItem (Join-Path $RunDir 'artifacts') -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($artifactDir) { $receipt.chrome = Invoke-ChromeFallback -ArtifactsDir $artifactDir.FullName -CdpPort $PORTS.cdp }

  $deadline = (Get-Date).AddSeconds(30)
  do {
    $snapshot = Get-Listeners $OwnedPorts
    if (-not ($snapshot | Where-Object { $_.port -ne $SHARED_REDIS_PORT })) { break }
    Start-Sleep -Seconds 2
  } while ((Get-Date) -lt $deadline)
  $snapshot = Get-Listeners $OwnedPorts
  foreach ($entry in $script:Started) {
    $receipt.pidsAfter += [ordered]@{ name = $entry.name; pid = $entry.pid; alive = [bool](Get-ProcessInfo $entry.pid) }
  }
  $receipt.portsAfter = @($OwnedPorts | ForEach-Object {
      $portValue = $_
      $mine = $snapshot | Where-Object { $_.port -eq $portValue }
      [ordered]@{ port = $portValue; listening = [bool]$mine; owners = @($mine) }
    })
  $residuePorts = @($receipt.portsAfter | Where-Object { $_.listening })
  $residuePids = @($receipt.pidsAfter | Where-Object { $_.alive })
  $receipt.verified = ($residuePorts.Count -eq 0 -and $residuePids.Count -eq 0 -and $receipt.skipped.Count -eq 0)
  $receipt.endedAt = (Get-Date).ToUniversalTime().ToString('o')
  return $receipt
}

function Get-RepoModifiedFiles([string]$Dir) {
  $lines = & git -C $Dir status --porcelain 2>$null
  $entries = @()
  foreach ($line in $lines) {
    if ($line.Length -lt 4) { continue }
    $entries += [ordered]@{ status = $line.Substring(0, 2).Trim(); path = $line.Substring(3).Trim() }
  }
  return $entries
}

function Get-RepoSnapshot([string]$Dir) {
  $sha = (& git -C $Dir rev-parse HEAD 2>$null)
  $modified = Get-RepoModifiedFiles $Dir
  $counts = [ordered]@{
    total = $modified.Count
    byStatus = @{}
    paths = @($modified | Select-Object -First 40)
  }
  foreach ($entry in $modified) {
    if (-not $counts.byStatus.ContainsKey($entry.status)) { $counts.byStatus[$entry.status] = 0 }
    $counts.byStatus[$entry.status] += 1
  }
  return [ordered]@{ dir = $Dir; sha = $sha; modifiedFiles = $counts }
}

function Read-DriverScenarioLayers([string]$ArtifactsDir) {
  $rows = @()
  foreach ($file in Get-ChildItem $ArtifactsDir -Filter 'scenario-*.json' -ErrorAction SilentlyContinue) {
    $doc = Read-JsonFile $file.FullName
    if (-not $doc) { continue }
    $layers = [ordered]@{}
    if ($doc.layers) {
      foreach ($prop in $doc.layers.PSObject.Properties) { $layers[$prop.Name] = $prop.Value.status }
    }
    $rows += [ordered]@{
      scenario = $doc.scenario; status = $doc.status; routingVerified = $doc.routing.verified
      routeStatus = $doc.routing.status; routeContentType = $doc.routing.contentType
      sseEventCount = $doc.sse.eventCount; verdict = $doc.verdict.overall
      layers = $layers; screenshot = $doc.screenshot.file
    }
  }
  return $rows
}

function Invoke-WindowRun {
  param(
    [string]$RunDir, [object]$Selection, [int]$Index,
    [object]$SwitchFrom = $null, [string]$ReuseBuild = ''
  )
  $meta = [ordered]@{
    runDir = $RunDir; runRootRequested = $RunDir; runRootPolicy = 'atomic-claim-per-execution'
    runIndex = $Index; startedAt = $null; endedAt = $null
    source = @{ demo = (Get-RepoSnapshot $repoRoot); ui = (Get-RepoSnapshot $UiRoot) }
    model = [ordered]@{
      mode = $Selection.mode; name = $Selection.name; baseHostOnly = $(if ($Selection.base) { (([uri]$Selection.base).Host) } else { $null })
      realModelQualityClaimed = $Selection.realModelQualityClaimed; complete = $Selection.complete; reason = $Selection.reason
      keySource = $Selection.keySource; keyPresent = [bool]$Selection.key
      missing = $Selection.missing; switch = $SwitchFrom
    }
    components = @(); readiness = @(); build = $null; driver = $null
    readinessTimeouts = @{ backend = $BackendReadyTimeoutSec; java = $JavaReadyTimeoutSec; ui = $UiReadyTimeoutSec; collector = $CollectorReadyTimeoutSec }
    scenarios = $effectiveScenarios
    foregroundWindow = [bool]$ForegroundWindow
    layerAccounting = [ordered]@{
      root_decision = 'FOUND/MISSING 由驱动逐请求给出；多请求场景摘要为 PER_REQUEST'
      ui_arrival = 'FOUND/MISSING 由驱动逐请求给出；多请求场景摘要为 PER_REQUEST'
      ui_render = 'FOUND/MISSING 由驱动逐请求给出；多请求场景摘要为 PER_REQUEST'
      gateway_write = @{ status = 'NOT_RUN'; class = 'chain-excluded'; reason = 'UI 直连 18411；本轮链上无 gateway' }
      attempt_id = @{ status = 'MISSING_SOURCE'; class = 'local_identity' }
      model_stream_end = @{ status = 'MISSING_SOURCE'; class = 'external_model' }
    }
    platformQuery = @{ status = 'NOT_RUN'; reason = 'no_platform_auth' }
    overall = 'UNDECIDED'
  }
  $state = @{ failedAt = $null; failure = $null; exitCode = 0 }
  $effectiveScenarios = @(
    if ($Scenario.Count) { $Scenario } else { $FIXED_SCENARIOS | ForEach-Object { "$($_.name)=$($_.text)" } }
  )
  $components = @()
  $stubAudit = $null
  $failed = $false
  $runClaimed = $false
  $script:BankTraceJournalBinding = $null
  $script:BankControlledStopToken = $null
  $script:Started = @()   # 每次 run 只回收本 run 启动的 PID，不复用上一轮记录

  try {
    $meta.startedAt = (Get-Date).ToUniversalTime().ToString('o')
    # 窗口期阻止 Modern Standby：Standby 会挂起/压缩桌面进程，collector 会「活着但不绑定端口」。
    $meta.keepAwake = Enter-ObservabilityKeepAwake -Reason 'p05-sse-window'

    Write-Step "preflight：核 $($FROZEN_PORTS -join ',')；6379 只观察"
    $snapshot = Get-Listeners ([int[]]($FROZEN_PORTS + $SHARED_REDIS_PORT))
    $occupied = Get-Occupancy ([int[]]$FROZEN_PORTS) $snapshot
    if ($occupied) {
      foreach ($owner in $occupied) { Write-Host "[preflight] 占用 $($owner.port)：PID=$($owner.pid) 进程=$($owner.processName) 启动=$($owner.createdAt)" }
      $state.failedAt = 'preflight'
      $state.failure = 'PORT_OCCUPIED'
      $state.blocked = $true
      throw 'PORT_OCCUPIED'
    }

    $state.failedAt = 'preflight'
    Enter-RunLock $RunDir
    $requestedRunDir = $RunDir
    $RunDir = Claim-RunRoot $RunDir -Exact:([bool]$script:CollectorRecorderPlan)
    $runClaimed = $true
    $state.failedAt = $null
    $meta.runDir = $RunDir
    if ($RunDir -ne $requestedRunDir) { Write-Step "请求的 RunRoot 已被占用，本次原子领取：$RunDir" }
    foreach ($dir in @('db', 'redis', 'workflow-bank-data', 'p05-evidence', 'logs', 'artifacts')) {
      New-Item -ItemType Directory -Path (Join-Path $RunDir $dir) -Force | Out-Null
    }
    Write-JsonFile (Join-Path $RunDir 'preflight.json') ([ordered]@{
        at = (Get-Date).ToUniversalTime().ToString('o'); checkedPorts = $FROZEN_PORTS
        sharedRedisObserved = @($snapshot | Where-Object { $_.port -eq $SHARED_REDIS_PORT }); occupied = @(); result = 'FREE'
      })

    if (-not $Selection.complete) {
      $state.failedAt = 'model-selection'
      $state.failure = 'REAL_MODEL_CONFIG_INCOMPLETE'
      throw "真实模型配置不完整：缺 $($Selection.missing -join ',')"
    }

    if (-not (Test-Path $TOKEN_FILE)) { throw "ingest token 权威文件不存在：$TOKEN_FILE" }
    $token = (Get-Content $TOKEN_FILE -Raw).Trim()

    if ($ReuseBuild) {
      $depsSummaryFile = Join-Path $ReuseBuild 'deps-summary.json'
      $deps = Read-JsonFile $depsSummaryFile
      if (-not $deps) { throw "复用构建清单缺失或无效：$depsSummaryFile" }
      $jars = @()
      foreach ($jar in @($deps.jars)) {
        $exists = $jar -and $jar.jar -and (Test-Path $jar.jar)
        $actualSha = $(if ($exists) { (Get-FileHash $jar.jar -Algorithm SHA256).Hash } else { $null })
        $actualBytes = $(if ($exists) { (Get-Item $jar.jar).Length } else { $null })
        $jars += [ordered]@{
          jar = $jar.jar; exists = [bool]$exists
          recordedSha256 = $jar.sha256; actualSha256 = $actualSha
          recordedBytes = $jar.bytes; actualBytes = $actualBytes
          matches = [bool]($exists -and $actualSha -eq $jar.sha256 -and $actualBytes -eq $jar.bytes)
        }
      }
      $m2Path = $deps.privateRepo
      $m2Exists = [bool]($m2Path -and (Test-Path $m2Path))
      $complete = $m2Exists -and ($jars.Count -eq 2) -and (@($jars | Where-Object { -not $_.matches }).Count -eq 0)
      if (-not $complete) { throw "复用构建不完整：$ReuseBuild（私仓存在=$m2Exists，jar 校验见 build.jars）" }
      # deps-summary.json 旧格式固定为平台、Workflow 两项。摘要匹配后再核制品的实际启动类。
      if (-not (Test-BootJarRole $jars[0].jar 'com.observability.ObservabilityBackendApplication')) {
        throw "复用构建角色不符：首项须为平台 JAR：$($jars[0].jar)"
      }
      if (-not (Test-BootJarRole $jars[1].jar 'com.bankdemo.jiuwen.workflow.WorkflowBankApplication')) {
        throw "复用构建角色不符：第二项须为 Workflow JAR：$($jars[1].jar)"
      }
      Write-Step "复用已构建产物：$ReuseBuild（complete=$complete）"
      $build = [ordered]@{
        reusedFrom = $ReuseBuild
        reuseSourceRun = Split-Path -Parent $ReuseBuild
        depsSummaryDir = $ReuseBuild
        depsSummaryFile = $depsSummaryFile
        closureSource = $deps.closureSource
        privateRepo = $m2Path
        privateRepoExists = $m2Exists
        deps = $deps
        jars = $jars
        complete = $complete
        backend = @{ jar = $jars[0].jar; sha256 = $jars[0].recordedSha256; bytes = $jars[0].recordedBytes }
        workflow = @{ jar = $jars[1].jar; sha256 = $jars[1].recordedSha256; bytes = $jars[1].recordedBytes }
      }
    } else {
      Write-Step '构建（私有 Maven 仓 + 隔离输出）'
      $build = Invoke-Build -RunDir $RunDir -M2Source $ClosureRepo
      $build.depsSummaryDir = Split-Path -Parent $build.depsSummary
      $build.depsSummaryFile = $build.depsSummary
      $build.privateRepo = $build.m2
      $build.privateRepoExists = (Test-Path $build.m2)
      $build.jars = @(
        [ordered]@{ jar = $build.backend.jar; exists = (Test-Path $build.backend.jar); recordedSha256 = $build.backend.sha256; actualSha256 = $build.backend.sha256; recordedBytes = $build.backend.bytes; actualBytes = $build.backend.bytes; matches = $true },
        [ordered]@{ jar = $build.workflow.jar; exists = (Test-Path $build.workflow.jar); recordedSha256 = $build.workflow.sha256; actualSha256 = $build.workflow.sha256; recordedBytes = $build.workflow.bytes; actualBytes = $build.workflow.bytes; matches = $true }
      )
      $build.complete = $build.privateRepoExists -and (@($build.jars | Where-Object { -not $_.exists }).Count -eq 0)
    }
    $meta.build = $build
    Write-JsonFile (Join-Path $RunDir 'deps-summary.json') $build.deps

    # 1. 私有 Redis
    Write-Step '启动 Redis(16389)'
    $redisDir = Join-Path $RunDir 'redis'
    $redisLog = Join-Path $RunDir 'logs/redis.log'
    $redisConf = Join-Path $redisDir 'redis.conf'
    @"
port $($PORTS.redis)
bind 127.0.0.1
protected-mode yes
dir "$redisDir"
appendonly no
save ""
logfile "$redisLog"
databases 16
"@ | Set-Content -Path $redisConf -Encoding utf8
    $redisProc = Start-OwnedProcess -Name 'redis' -FilePath $REDIS_SERVER -ArgumentList @($redisConf) -WorkingDirectory $redisDir -LogDir (Join-Path $RunDir 'logs')
    $redisTcp = Wait-TcpPort $PORTS.redis 30 'redis'
    # 与其余五层同一判据：监听 PID 必须属于本次启动的 redis（PID + CreationDate）。
    $redisOwn = if ($redisTcp.ok) { Test-ListenerOwned $PORTS.redis $redisProc.pid (Get-Listeners @($PORTS.redis)) } else { @{ ok = $false; reason = 'tcp_not_ready' } }
    $redisPing = if ($redisTcp.ok) { Invoke-RedisCommand $PORTS.redis 'PING' } else { '' }
    $redisReady = $redisTcp.ok -and $redisOwn.ok -and ($redisPing -match 'PONG')
    $components += [ordered]@{ name = 'redis'; pid = $redisProc.pid; port = $PORTS.redis; startedAt = $redisProc.startedAt; ready = $redisReady; probe = @{ tcp = $redisTcp; listener = $redisOwn; ping = $redisPing.Trim() } }
    if (-not $redisReady) { $state.failedAt = 'redis'; throw 'Redis 未就绪' }

    # 2. backend（显式绑定 16389）
    Write-Step '启动 backend(19080/19081)'
    $dbPath = ((Join-Path $RunDir 'db/observability') -replace '\\', '/')
    # 新库必须先登记载体系统/生产者（见 fixtures/p05-window-system-registration.sql）。
    # backend 的 spring.sql.init.mode=always 会重跑 schema.sql（幂等），所以先离线建表再登记，避免二次启停。
    $h2Jar = Join-Path $build.privateRepo 'com/h2database/h2/2.3.232/h2-2.3.232.jar'
    if (-not (Test-Path $h2Jar)) { $state.failedAt = 'backend'; throw "隔离仓缺 H2 工具 jar：$h2Jar" }
    $h2Url = "jdbc:h2:file:$dbPath;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
    $seedScripts = @(
      (Join-Path $repoRoot 'observability/backend/src/main/resources/schema.sql'),
      (Join-Path $repoRoot 'test/observability/fixtures/p05-window-system-registration.sql')
    )
    foreach ($seedScript in $seedScripts) {
      $h2Arguments = @('-cp', $h2Jar, 'org.h2.tools.RunScript', '-url', $h2Url, '-user', 'SA', '-script', $seedScript, '-options', "CHARSET 'UTF-8'")
      & {
        $PSNativeCommandArgumentPassing = 'Standard'
        $PSNativeCommandUseErrorActionPreference = $false
        & java.exe @h2Arguments
      }
      $h2Exit = $LASTEXITCODE
      if ($h2Exit -ne 0) { $state.failedAt = 'backend'; throw "H2 预置失败（exit=$h2Exit）：$seedScript" }
    }
    Write-Host "[window] 已预置系统登记：mobile-bank-jiuwen-java（schema + registration）"
    $backendEnv = @{
      OBS_REDIS_HOST = '127.0.0.1'; OBS_REDIS_PORT = "$($PORTS.redis)"; OBS_REDIS_DATABASE = '0'
      OBS_INGEST_TOKEN = $token; OBS_METRIC_QUERY_SOURCE = 'sql'
      # 空库启动必须给 bootstrap 管理员种子；本轮只建库、不登录，凭据仅用于种子。
      OBS_BOOTSTRAP_ADMIN_USERNAME = $(if ($env:OBS_BOOTSTRAP_ADMIN_USERNAME) { $env:OBS_BOOTSTRAP_ADMIN_USERNAME } else { 'p05-window-admin' })
      OBS_BOOTSTRAP_ADMIN_PASSWORD = $(if ($env:OBS_BOOTSTRAP_ADMIN_PASSWORD) { $env:OBS_BOOTSTRAP_ADMIN_PASSWORD } else {
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try {
          $seedBytes = [byte[]]::new(20)
          $rng.GetBytes($seedBytes)
          'P5!a' + [BitConverter]::ToString($seedBytes).Replace('-', '')
        } finally { $rng.Dispose() }
      })
    }
    $backendArgs = @(
      '-jar', $build.backend.jar,
      "--server.port=$($PORTS.backend)", "--management.server.port=$($PORTS.management)",
      "--spring.datasource.url=jdbc:h2:file:$dbPath;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
      '--spring.sql.init.mode=always'
    )
    $backendProc = Start-OwnedProcess -Name 'backend' -FilePath 'java' -ArgumentList $backendArgs -WorkingDirectory $RunDir -EnvVars $backendEnv -LogDir (Join-Path $RunDir 'logs')
    if ($FaultInjection -eq 'timeout') { $BackendReadyTimeoutSec = 1 }
    # /health 返回 ApiResponse 包装：data.status=UP；裸 status=UP 也接受。
    $backendReady = Wait-HttpPredicate -Url "http://127.0.0.1:$($PORTS.backend)/health" `
      -Predicate { param($body) $body -and ((@($body.status) + @($body.data.status)) -contains 'UP') } `
      -TimeoutSec $BackendReadyTimeoutSec -Name 'backend'
    $backendOwn = if ($backendReady.ok) { Test-ListenerOwned $PORTS.backend $backendProc.pid (Get-Listeners @($PORTS.backend)) } else { @{ ok = $false; reason = 'http_not_ready' } }
    $components += [ordered]@{ name = 'backend'; pid = $backendProc.pid; port = $PORTS.backend; startedAt = $backendProc.startedAt; ready = ($backendReady.ok -and $backendOwn.ok); probe = @{ http = $backendReady; listener = $backendOwn } }
    if (-not ($backendReady.ok -and $backendOwn.ok)) { $state.failedAt = 'backend'; throw "backend 未就绪：$($backendReady.error)" }
    $clientList = Invoke-RedisCommand $PORTS.redis 'CLIENT LIST'
    $redisConfig = [ordered]@{
      at = (Get-Date).ToUniversalTime().ToString('o'); configured = @{ host = '127.0.0.1'; port = $PORTS.redis; database = 0 }
      backendEnv = @{ OBS_REDIS_HOST = '127.0.0.1'; OBS_REDIS_PORT = "$($PORTS.redis)"; OBS_REDIS_DATABASE = '0' }
      redisConf = @{ dir = $redisDir; dbfilename = 'dump.rdb'; appendonly = 'no'; configFile = $redisConf }
      clientCount = ([regex]::Matches($clientList, 'cmd=')).Count
      sharedRedis = @($snapshot | Where-Object { $_.port -eq $SHARED_REDIS_PORT })
    }
    Write-JsonFile (Join-Path $RunDir 'redis-config.json') $redisConfig

    if ($FaultInjection -eq 'exception') { throw 'INJECTED_EXCEPTION' }

    # 3. collector
    Write-Step '启动 collector(19318/19320)'
    $collectorEnv = @{ OBS_NATIVE_PLATFORM_URL = "http://127.0.0.1:$($PORTS.backend)"; OBS_E2E_INGEST_TOKEN = $token }
    $recorderProc = $null
    if ($script:CollectorRecorderPlan) {
      $state.failedAt = 'collector-recorder'
      $recorderToken = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
      $recorderProc = Start-CollectorRecorder -Plan $script:CollectorRecorderPlan -RunDir $RunDir `
        -RecorderPath $COLLECTOR_RECORDER -BackendPort $PORTS.backend -Backend $backendProc `
        -CollectorToken $recorderToken -PlatformToken $token
      $collectorEnv.OBS_NATIVE_PLATFORM_URL = "http://127.0.0.1:$($script:CollectorRecorderPlan.port)"
      $collectorEnv.OBS_E2E_INGEST_TOKEN = $recorderToken
      $collectorEnv.OBS_INGEST_TOKEN = ''
      $collectorEnv.P05_RECORDER_INBOUND_TOKEN = ''
      $collectorEnv.P05_RECORDER_PLATFORM_TOKEN = ''
    }
    $collectorProc = Start-OwnedProcess -Name 'collector' -FilePath $COLLECTOR_EXE -ArgumentList @('--config', $COLLECTOR_CFG) -WorkingDirectory $repoRoot -EnvVars $collectorEnv -LogDir (Join-Path $RunDir 'logs') -PriorityClass 'High'
    $collectorReady = Wait-HttpPredicate -Url "http://127.0.0.1:$($PORTS.prometheus)/metrics" -Predicate { param($body, $response) $response.StatusCode -eq 200 } -TimeoutSec $CollectorReadyTimeoutSec -Name 'collector' -ProcessId $collectorProc.pid
    $collectorOwn = Test-ListenerOwned $PORTS.prometheus $collectorProc.pid (Get-Listeners @($PORTS.prometheus, $PORTS.otlp))
    $components += [ordered]@{ name = 'collector'; pid = $collectorProc.pid; port = $PORTS.prometheus; startedAt = $collectorProc.startedAt; priorityClass = $collectorProc.priorityClass; ready = ($collectorReady.ok -and $collectorOwn.ok); probe = @{ http = $collectorReady; listener = $collectorOwn } }
    if (-not ($collectorReady.ok -and $collectorOwn.ok)) {
      $state.failedAt = 'collector'
      # 失败归因快照：命令全文、日志体积、进程 CPU/WS、电源请求与 Standby 重叠。
      # 现场口径与 P06 的 collector-cmd.json / collector-diag.jsonl 对齐；token 只记变量名，不落值。
      $meta.collectorFailure = [ordered]@{
        commandLine = ('{0} --config {1}' -f $COLLECTOR_EXE, $COLLECTOR_CFG)
        workingDirectory = $repoRoot
        envNames = @($collectorEnv.Keys)
        pid = $collectorProc.pid
        startedAt = $collectorProc.startedAt
        priorityClass = $collectorProc.priorityClass
        stdoutBytes = $(if (Test-Path -LiteralPath $collectorProc.stdout) { (Get-Item -LiteralPath $collectorProc.stdout).Length } else { -1 })
        stderrBytes = $(if (Test-Path -LiteralPath $collectorProc.stderr) { (Get-Item -LiteralPath $collectorProc.stderr).Length } else { -1 })
        httpProbe = $collectorReady
        process = $collectorReady.process
        listener = $collectorOwn
        # 快照而非引用：finally 里的 Exit 会把共享对象的 held 改回 false。
        keepAwake = [ordered]@{
          held = $script:ObsKeepAwake.held; enteredAt = $script:ObsKeepAwake.enteredAt
          apiReturn = $script:ObsKeepAwake.apiReturn; error = $script:ObsKeepAwake.error
        }
        standby = Get-ObservabilityStandbyOverlaps -Since ([datetime]$meta.startedAt) -Until (Get-Date)
      }
      throw "collector 未就绪：$($collectorReady.error)"
    }

    if ($FaultInjection -eq 'step-fail') { throw 'INJECTED_STEP_FAIL' }

    if ($recorderProc) {
      $state.failedAt = 'collector-recorder-binding'
      $meta.collectorRecorder = Set-CollectorRecorderBinding -Plan $script:CollectorRecorderPlan `
        -RunDir $RunDir -Recorder $recorderProc -Collector $collectorProc -Backend $backendProc
      $state.failedAt = $null
    }

    # 4. 桩模型（仅桩轮）
    if ($Selection.mode -eq 'Stub') {
      Write-Step '启动桩模型(19309)'
      # 原始响应摘要（状态码/错误码/工具名/输入类别，不含 prompt）落盘，供 422 取证。
      $stubAudit = Join-Path $RunDir 'logs/stub-model-audit.ndjson'
      $meta.stubAudit = $stubAudit
      $stubProc = Start-OwnedProcess -Name 'stub-model' -FilePath 'python' -ArgumentList @($STUB_MODEL, '--port', "$($PORTS.stub)", "--audit-file=$stubAudit") -WorkingDirectory (Split-Path $STUB_MODEL) -LogDir (Join-Path $RunDir 'logs')
      $stubReady = Wait-TcpPort $PORTS.stub 30 'stub-model'
      $stubOwn = Test-ListenerOwned $PORTS.stub $stubProc.pid (Get-Listeners @($PORTS.stub))
      $components += [ordered]@{ name = 'stub-model'; pid = $stubProc.pid; port = $PORTS.stub; startedAt = $stubProc.startedAt; ready = ($stubReady.ok -and $stubOwn.ok); probe = @{ tcp = $stubReady; listener = $stubOwn } }
      if (-not ($stubReady.ok -and $stubOwn.ok)) { $state.failedAt = 'stub-model'; throw '桩模型未就绪' }
    }

    # 5. workflow-bank
    Write-Step '启动 workflow-bank(18411)'
    $wfEnv = @{
      SPRING_APPLICATION_JSON = (@{ 'workflow.bank.ingest-token' = $token; 'workflow.bank.model.api-key' = $Selection.key } | ConvertTo-Json -Compress)
      WORKFLOW_BANK_TRACE_SENDER_JOURNAL = ''
      WORKFLOW_BANK_TRACE_SENDER_RUN = ''
      WORKFLOW_BANK_TRACE_SENDER_SCOPE = ''
      WORKFLOW_BANK_DRAIN_TOKEN = $null
      WORKFLOW_BANK_DRAIN_TIMEOUT_MS = $null
    }
    $wfArgs = @(
      '-jar', $build.workflow.jar,
      "--server.port=$($PORTS.java)", '--workflow.bank.owner-registered=true',
      "--workflow.bank.data-dir=$(Join-Path $RunDir 'workflow-bank-data')",
      "--workflow.bank.p05-evidence-dir=$(Join-Path $RunDir 'p05-evidence')",
      # 19319 = collector 的 OTLP/gRPC 入口（19318 只接 OTLP/HTTP，gRPC 到那里必失败）。
      "--workflow.bank.otlp.endpoint=http://127.0.0.1:$($PORTS.otlpGrpc)",
      "--workflow.bank.platform-base-url=http://127.0.0.1:$($PORTS.backend)",
      '--workflow.bank.execution-mode=agent', '--workflow.bank.trace.sample-rate=1.0',
      "--workflow.bank.model.api-base=$($Selection.base)", "--workflow.bank.model.name=$($Selection.name)"
    )
    $state.failedAt = 'workflow-bank'
    $bankTraceBinding = New-BankTraceJournalBinding -Plan $script:CollectorRecorderPlan -RunDir $RunDir `
      -Artifact $build.workflow.jar -Collector $collectorProc -CollectorPort $PORTS.otlpGrpc
    if ($bankTraceBinding) {
      $wfEnv.WORKFLOW_BANK_TRACE_SENDER_JOURNAL = $bankTraceBinding.journalPath
      $wfEnv.WORKFLOW_BANK_TRACE_SENDER_RUN = $bankTraceBinding.runId
      $wfEnv.WORKFLOW_BANK_TRACE_SENDER_SCOPE = $bankTraceBinding.scope
      if ($null -ne $bankTraceBinding.controlledStop) {
        $script:BankControlledStopToken = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
        $wfEnv.WORKFLOW_BANK_DRAIN_TOKEN = $script:BankControlledStopToken
        $wfEnv.WORKFLOW_BANK_DRAIN_TIMEOUT_MS = [string]$bankTraceBinding.controlledStop.timeoutMs
      }
    }
    $wfProc = Start-OwnedProcess -Name 'workflow-bank' -FilePath 'java' -ArgumentList $wfArgs -WorkingDirectory $RunDir -EnvVars $wfEnv -LogDir (Join-Path $RunDir 'logs')
    if ($bankTraceBinding) {
      $bankTraceBinding.bankPid = $wfProc.pid
      $script:BankTraceJournalBinding = $bankTraceBinding
      $meta.bankTraceJournal = $bankTraceBinding
    }
    $wfReady = Wait-HttpPredicate -Url "http://127.0.0.1:$($PORTS.java)/api/jiuwen/workflow-bank/runtime-info" -Predicate { param($body) $body -and $body.ready -eq $true -and $body.execution_mode -eq 'agent' } -TimeoutSec $JavaReadyTimeoutSec -Name 'workflow-bank'
    $wfOwn = if ($wfReady.ok) { Test-ListenerOwned $PORTS.java $wfProc.pid (Get-Listeners @($PORTS.java)) } else { @{ ok = $false; reason = 'http_not_ready' } }
    $components += [ordered]@{ name = 'workflow-bank'; pid = $wfProc.pid; port = $PORTS.java; startedAt = $wfProc.startedAt; ready = ($wfReady.ok -and $wfOwn.ok); probe = @{ http = $wfReady; listener = $wfOwn } }
    if (-not ($wfReady.ok -and $wfOwn.ok)) { $state.failedAt = 'workflow-bank'; throw "workflow-bank 未就绪：$($wfReady.error)" }

    # 6. UI（直连 18411，不经 gateway）
    Write-Step '启动 UI(18477)，代理目标 18411'
    $uiEnv = @{
      VITE_BACKEND_HOST = '127.0.0.1'; VITE_BACKEND_PORT = "$($PORTS.java)"
      VITE_API_PATH = $CHAT_PATH; VITE_OBS_TARGET = "http://127.0.0.1:$($PORTS.backend)"
    }
    $uiScript = Join-Path $UiRoot 'node_modules/vite/bin/vite.js'
    if (-not (Test-Path $uiScript)) { throw "UI 依赖缺失：$uiScript（未安装 node_modules）" }
    $uiProc = Start-OwnedProcess -Name 'ui' -FilePath 'node' -ArgumentList @($uiScript, '--host', '127.0.0.1', '--port', "$($PORTS.ui)") -WorkingDirectory $UiRoot -EnvVars $uiEnv -LogDir (Join-Path $RunDir 'logs')
    $uiReady = Wait-HttpPredicate -Url "http://127.0.0.1:$($PORTS.ui)/" -Predicate { param($body, $response) $response.StatusCode -eq 200 } -TimeoutSec $UiReadyTimeoutSec -Name 'ui'
    $uiOwn = if ($uiReady.ok) { Test-ListenerOwned $PORTS.ui $uiProc.pid (Get-Listeners @($PORTS.ui)) } else { @{ ok = $false; reason = 'http_not_ready' } }
    $components += [ordered]@{ name = 'ui'; pid = $uiProc.pid; port = $PORTS.ui; startedAt = $uiProc.startedAt; ready = ($uiReady.ok -and $uiOwn.ok); probe = @{ http = $uiReady; listener = $uiOwn } }
    if (-not ($uiReady.ok -and $uiOwn.ok)) { $state.failedAt = 'ui'; throw "UI 未就绪：$($uiReady.error)" }
    $meta.components = $components

    # 7. 驱动
    if ($FaultInjection -eq 'interrupt-sim') { throw 'INJECTED_INTERRUPT' }
    Write-Step '运行驱动（只读用例）'
    $execId = "p05-$((Get-Date).ToString('yyyyMMddHHmmss'))-r$Index"
    $driverArgs = @(
      $DriverPath, '--run', $RunDir,
      '--app-url', "http://127.0.0.1:$($PORTS.ui)", '--chat-path', $CHAT_PATH,
      '--evidence-dir', (Join-Path $RunDir 'p05-evidence'), '--artifacts-dir', (Join-Path $RunDir 'artifacts'),
      '--execution-id', $execId, '--platform-url', "http://127.0.0.1:$($PORTS.backend)",
      '--debug-port', "$($PORTS.cdp)", '--hidden-text', $HIDDEN_TEXT,
      '--hidden-text-supported', $HIDDEN_TEXT_SUPPORTED,
      '--outbox-db', (Join-Path $RunDir 'workflow-bank-data/wf-session-events.db'),
      '--service-ports', (($PORTS.Values) -join ','), '--gateway-mode', 'chain-excluded', '--chrome', $Chrome
    )
    if ($ForegroundWindow) { $driverArgs += '--foreground-window' }
    foreach ($item in $effectiveScenarios) { $driverArgs += @('--scenario', $item) }
    foreach ($chain in $Steps) { $driverArgs += @('--steps', $chain) }
    $driverOut = Join-Path $RunDir 'logs/driver.out.log'
    $driverErr = Join-Path $RunDir 'logs/driver.err.log'
    # 桩审计按本次驱动执行切片，避免同 RunRoot 多次执行时把前一次的 422 混进本次证据。
    $script:StubAuditOffset = $(if ($stubAudit -and (Test-Path $stubAudit)) { @(Get-Content $stubAudit -Encoding utf8).Count } else { 0 })
    $driverProc = Start-Process -FilePath 'node' -ArgumentList (Join-WindowsProcessArguments $driverArgs) -WorkingDirectory $repoRoot -PassThru -RedirectStandardOutput $driverOut -RedirectStandardError $driverErr -WindowStyle Hidden
    $deadline = (Get-Date).AddSeconds($DriverTimeoutSec)
    while ($true) {
      $alive = Get-ProcessInfo $driverProc.Id
      if (-not $alive) { break }
      if ((Get-Date) -ge $deadline) {
        Stop-Process -Id $driverProc.Id -Force -ErrorAction SilentlyContinue
        $state.failure = 'DRIVER_TIMEOUT'
        break
      }
      Start-Sleep -Seconds 3
    }
    $driverProc.Refresh()
    $driverExit = $driverProc.ExitCode
    $artifactsDir = Join-Path $RunDir "artifacts/$execId"
    if ($PostDriverPauseSec -gt 0) {
      Write-Host "[window] 驱动结束（exit=$driverExit），保留组件 $PostDriverPauseSec 秒供平台查询：$artifactsDir"
      Start-Sleep -Seconds $PostDriverPauseSec
    }
    if ($stubAudit -and (Test-Path $stubAudit) -and (Test-Path $artifactsDir)) {
      $fresh = @(Get-Content $stubAudit -Encoding utf8) | Select-Object -Skip $script:StubAuditOffset
      if ($fresh) { $fresh | Set-Content -Path (Join-Path $artifactsDir 'stub-audit.ndjson') -Encoding utf8 }
    }
    $scenarioRows = Read-DriverScenarioLayers $artifactsDir
    $meta.driver = [ordered]@{ executionId = $execId; exitCode = $driverExit; artifactsDir = $artifactsDir; scenarios = $scenarioRows; timeout = ($state.failure -eq 'DRIVER_TIMEOUT') }
    if ($driverExit -ne 0 -or $state.failure -eq 'DRIVER_TIMEOUT') {
      $state.failedAt = 'driver'
      if (-not $state.failure) { $state.failure = "DRIVER_EXIT_$driverExit" }
    }
  } catch {
    if (-not $runClaimed) { $state.blocked = $true }
    if (-not $state.failedAt) { $state.failedAt = 'exception' }
    if (-not $state.failure) { $state.failure = $_.Exception.Message }
    Write-Host "[window] 失败于 $($state.failedAt)：$($state.failure)"
  } finally {
    if ($meta.keepAwake) {
      $meta.hostStandbyOverlaps = Get-ObservabilityStandbyOverlaps -Since ([datetime]$meta.startedAt) -Until (Get-Date)
      $meta.keepAwake = Exit-ObservabilityKeepAwake
    }
    if (-not $runClaimed) {
      Exit-RunLock
      $meta.endedAt = (Get-Date).ToUniversalTime().ToString('o')
      $meta.failedAt = $state.failedAt
      $meta.failure = $state.failure
      $meta.exitCode = 2
      $meta.components = @()
      Write-Step 'preflight 阻断：未启动任何组件，未创建 run 目录，无回收动作'
    } else {
      Write-Step '回收（UI → workflow-bank(+桩) → Collector 排空采样 → collector → backend → Redis）'
      try { $meta.components = $components } catch {}
      $recycle = Invoke-Recycle -RunDir $RunDir -Ports ([int[]]$FROZEN_PORTS)
      Write-JsonFile (Join-Path $RunDir 'recycle-receipt.json') $recycle
      Exit-RunLock
      $meta.endedAt = (Get-Date).ToUniversalTime().ToString('o')
      $meta.failedAt = $state.failedAt
      $meta.failure = $state.failure
      $meta.collectorDrainScope = $CollectorDrainScope
      $meta.recycle = $recycle
      $meta.exitCode = $(if ($state.failedAt) { 1 } else { 0 })
      Write-JsonFile (Join-Path $RunDir 'run-meta.json') $meta
    }
  }

  return [pscustomobject]@{
    runDir = $RunDir; failedAt = $state.failedAt; failure = $state.failure; blocked = [bool]$state.blocked
    driverExit = $(if ($meta.driver) { $meta.driver.exitCode } else { $null })
    recycleOk = $(if ($meta.recycle) { $meta.recycle.verified } else { $null }); meta = $meta
    buildDir = $(if ($meta.build) { $meta.build.depsSummaryDir } else { '' })
  }
}

function Invoke-PreflightOnly {
  $snapshot = Get-Listeners ([int[]]($FROZEN_PORTS + $SHARED_REDIS_PORT))
  $occupied = Get-Occupancy ([int[]]$FROZEN_PORTS) $snapshot
  if ($occupied) {
    foreach ($owner in $occupied) { Write-Host "[preflight] 占用 $($owner.port)：PID=$($owner.pid) 进程=$($owner.processName) 启动=$($owner.createdAt)" }
    Write-Host '[preflight] BLOCKED：不启动任何组件'
    $script:ResultCode = 2
    return
  }
  try {
    Enter-RunLock $RunRoot
    if ($script:CollectorRecorderPlan) {
      if (-not (Test-RunRootVacant $RunRoot)) {
        Write-Host '[preflight] BLOCKED：FROZEN_RUNROOT_OCCUPIED'
        $script:ResultCode = 2
        return
      }
      [ordered]@{
        at = (Get-Date).ToUniversalTime().ToString('o'); checkedPorts = $FROZEN_PORTS; result = 'FREE'
        runRootRequested = $RunRoot; runRootClaimed = $false; freezeSha256 = $script:CollectorRecorderPlan.freezeSha256
        sharedRedisObserved = @($snapshot | Where-Object { $_.port -eq $SHARED_REDIS_PORT })
      } | ConvertTo-Json -Depth 8
      $script:ResultCode = 0
      return
    }
    $claimed = Claim-RunRoot $RunRoot
    Write-JsonFile (Join-Path $claimed 'preflight.json') ([ordered]@{
        at = (Get-Date).ToUniversalTime().ToString('o'); checkedPorts = $FROZEN_PORTS; result = 'FREE'
        runRootRequested = $RunRoot
        sharedRedisObserved = @($snapshot | Where-Object { $_.port -eq $SHARED_REDIS_PORT })
      })
    Write-Host "[preflight] FREE：十口全空；6379 仅观察"
    Write-Host "[preflight] runDir=$claimed"
  } catch {
    if (-not $script:CollectorRecorderPlan -or $_.Exception.Message -notlike 'LOCK_HELD:*') { throw }
    Write-Host '[preflight] BLOCKED：LOCK_HELD'
    $script:ResultCode = 2
    return
  } finally { Exit-RunLock }
  $script:ResultCode = 0
}

function Invoke-DryRunPlan {
  $selection = Resolve-ModelSelection $ModelMode $ModelEnvFile
  $plan = [ordered]@{
    mode = 'dry-run'; runRoot = $RunRoot; uiRoot = $UiRoot
    runRootPolicy = 'atomic-claim-per-execution：请求 base，实际领取 base 或 base-rN；重试另建'
    ports = [ordered]@{ frozen = $FROZEN_PORTS; sharedRedisObservedOnly = $SHARED_REDIS_PORT }
    preflightSnapshot = @(Get-Listeners ([int[]]($FROZEN_PORTS + $SHARED_REDIS_PORT)))
    model = [ordered]@{
      requested = $ModelMode; resolved = $selection.mode; complete = $selection.complete; reason = $selection.reason
      missing = $selection.missing; name = $selection.name
      baseHostOnly = $(if ($selection.base) { (([uri]$selection.base).Host) } else { $null })
      keySource = $selection.keySource; keyPresent = [bool]$selection.key
      realModelQualityClaimed = $selection.realModelQualityClaimed
    }
    scenarios = @(
      if ($Scenario.Count) { $Scenario } else { $FIXED_SCENARIOS | ForEach-Object { "$($_.name)=$($_.text)" } }
    )
    foregroundWindow = [bool]$ForegroundWindow
    hiddenText = $HIDDEN_TEXT
    proxy = @{ uiPort = $PORTS.ui; target = "http://127.0.0.1:$($PORTS.java)"; chatPath = $CHAT_PATH; gatewayStarts = $false; gatewayReason = 'protocol_mismatch/chain-excluded' }
    startupOrder = @('redis', 'backend', 'collector', 'stub-model(仅桩轮)', 'workflow-bank', 'ui')
    recycleOrder = @('ui', 'workflow-bank', 'stub-model', 'collector-drain', 'collector', 'backend', 'redis')
    collectorDrain = @{ scope = $CollectorDrainScope; timeoutSec = $CollectorDrainTimeoutSec; downstreamProof = 'collector-drain-proof.json'; bankProof = 'bank-exporter-drain-proof.json' }
    build = @{ privateRepoSource = $ClosureRepo; backendOutput = 'pom property observability.build.dir'; workflowOutput = 'module copy + target' }
    pathsExist = [ordered]@{
      driver = (Test-Path $DriverPath); uiRoot = (Test-Path $UiRoot); chrome = (Test-Path $Chrome)
      collector = (Test-Path $COLLECTOR_EXE); redis = (Test-Path $REDIS_SERVER); tokenFile = (Test-Path $TOKEN_FILE)
      closureRepo = (Test-Path $ClosureRepo); workflowDir = (Test-Path $WORKFLOW_DIR)
    }
  }
  $plan | ConvertTo-Json -Depth 10
}

function Invoke-SelfTest {
  $failures = @()
  $results = @()

  # 1) 并发锁（只挡并发，不决定目录）
  $tempRun = Join-Path $repoRoot ('tmp/test/p05-window-selftest-' + (Get-Date -Format 'HHmmss'))
  New-Item -ItemType Directory -Path $tempRun -Force | Out-Null
  $lock = "$tempRun.lock"
  '{ "holder": "selftest" }' | Set-Content -Path $lock -Encoding utf8
  try {
    Enter-RunLock $tempRun
    $results += [ordered]@{ check = 'lock-concurrency'; expected = 'LOCK_HELD'; actual = 'acquired'; pass = $false }
    Exit-RunLock
  } catch {
    $results += [ordered]@{ check = 'lock-concurrency'; expected = 'LOCK_HELD'; actual = $_.Exception.Message; pass = ($_.Exception.Message -like 'LOCK_HELD*') }
  }
  Remove-Item $lock -Force -ErrorAction SilentlyContinue

  # 2) RunRoot 顺序重入：第二次执行必须领到新目录，且旧元数据与日志字节保持原样
  $claimBase = Join-Path $repoRoot ('tmp/test/p05-claim-selftest-' + (Get-Date -Format 'HHmmss'))
  $oldDir = Claim-RunRoot $claimBase
  $oldMeta = Join-Path $oldDir 'run-meta.json'
  $oldLog = Join-Path $oldDir 'logs/driver.out.log'
  New-Item -ItemType Directory -Path (Join-Path $oldDir 'logs') -Force | Out-Null
  '{"sentinel":"first-run","bytes":1234}' | Set-Content -Path $oldMeta -Encoding utf8
  "sentinel-line-1`nsentinel-line-2" | Set-Content -Path $oldLog -Encoding utf8
  $metaHashBefore = (Get-FileHash $oldMeta -Algorithm SHA256).Hash
  $logHashBefore = (Get-FileHash $oldLog -Algorithm SHA256).Hash
  $metaBytesBefore = (Get-Item $oldMeta).Length
  $logBytesBefore = (Get-Item $oldLog).Length
  $newDir = Claim-RunRoot $claimBase
  $metaHashAfter = (Get-FileHash $oldMeta -Algorithm SHA256).Hash
  $logHashAfter = (Get-FileHash $oldLog -Algorithm SHA256).Hash
  $oldClaimExists = Test-Path (Join-Path $oldDir '.run-claim')
  $newDistinct = ($newDir -ne $oldDir) -and (Test-Path $newDir) -and (Test-Path (Join-Path $newDir '.run-claim'))
  $results += [ordered]@{
    check = 'runroot-sequential-reentry'; expected = 'new dir + old bytes unchanged'
    actual = [ordered]@{ oldDir = $oldDir; newDir = $newDir; oldClaimExists = $oldClaimExists; metaShaBefore = $metaHashBefore; metaShaAfter = $metaHashAfter; logShaBefore = $logHashBefore; logShaAfter = $logHashAfter }
    pass = ($newDistinct -and $oldClaimExists -and $metaHashBefore -eq $metaHashAfter -and $logHashBefore -eq $logHashAfter -and $metaBytesBefore -eq (Get-Item $oldMeta).Length -and $logBytesBefore -eq (Get-Item $oldLog).Length)
  }

  # 3) 非空目录不接管（旧版遗留目录不覆盖）
  $legacyBase = Join-Path $repoRoot ('tmp/test/p05-claim-legacy-' + (Get-Date -Format 'HHmmss'))
  New-Item -ItemType Directory -Path $legacyBase -Force | Out-Null
  'legacy-content' | Set-Content -Path (Join-Path $legacyBase 'run-meta.json') -Encoding utf8
  $legacyShaBefore = (Get-FileHash (Join-Path $legacyBase 'run-meta.json') -Algorithm SHA256).Hash
  $legacyClaimed = Claim-RunRoot $legacyBase
  $legacyShaAfter = (Get-FileHash (Join-Path $legacyBase 'run-meta.json') -Algorithm SHA256).Hash
  $results += [ordered]@{
    check = 'runroot-legacy-not-adopted'; expected = 'claim outside non-empty dir'
    actual = [ordered]@{ legacyDir = $legacyBase; claimed = $legacyClaimed; legacyMetaShaBefore = $legacyShaBefore; legacyMetaShaAfter = $legacyShaAfter }
    pass = ($legacyClaimed -ne $legacyBase -and $legacyShaBefore -eq $legacyShaAfter)
  }

  # 4) OJ_MODEL_KEY 受控回落：无来源仍硬失败；有来源可解析；摘要不含 key 值
  $stamp = Get-Date -Format 'HHmmss'
  $envNoKey = Join-Path $repoRoot "tmp/test/p05-model-env-$stamp.sh"
  $fakeYml = Join-Path $repoRoot "tmp/test/p05-model-env-$stamp.yml"
  $missingYml = Join-Path $repoRoot "tmp/test/p05-model-env-$stamp-missing.yml"
  $fakeKey = 'SELFTEST-NOT-A-CREDENTIAL-4B1F9C'
  @('export OJ_MODEL_BASE=http://127.0.0.1:1/v1', 'export OJ_MODEL_NAME=selftest-model') | Set-Content -Path $envNoKey -Encoding utf8
  @('spring:', '  ai:', "    api-key: $fakeKey") | Set-Content -Path $fakeYml -Encoding utf8
  $noSource = Resolve-ModelSelection 'Real' $envNoKey $missingYml
  $results += [ordered]@{
    check = 'model-key-no-source'; expected = 'REAL_MODEL_CONFIG_INCOMPLETE'
    actual = [ordered]@{ complete = $noSource.complete; reason = $noSource.reason; missing = $noSource.missing }
    pass = ($noSource.complete -eq $false -and $noSource.reason -eq 'REAL_MODEL_CONFIG_INCOMPLETE' -and $noSource.missing -contains 'OJ_MODEL_KEY')
  }
  $withSource = Resolve-ModelSelection 'Real' $envNoKey $fakeYml
  $summaryText = ([ordered]@{ keySource = $withSource.keySource; keyPresent = [bool]$withSource.key } | ConvertTo-Json -Compress)
  $results += [ordered]@{
    check = 'model-key-fallback'; expected = 'controlled-local-yml；摘要不含 key 值'
    actual = [ordered]@{ complete = $withSource.complete; keySource = $withSource.keySource; keyValueInSummary = ($summaryText -like "*$fakeKey*"); envFileKeyStillWins = $false }
    pass = ($withSource.complete -eq $true -and $withSource.keySource -eq 'controlled-local-yml' -and -not ($summaryText -like "*$fakeKey*"))
  }

  # 5) 回收身份不符
  $probe = Start-Process -FilePath 'pwsh.exe' -ArgumentList @('-NoProfile', '-Command', 'Start-Sleep -Seconds 20') -PassThru -WindowStyle Hidden
  Start-Sleep -Milliseconds 600
  $identity = Test-PidIdentity $probe.Id '2000-01-01T00:00:00.0000000Z'
  $results += [ordered]@{ check = 'identity-mismatch'; expected = 'creation_time_mismatch'; actual = $identity.reason; pass = (-not $identity.ok -and $identity.reason -eq 'creation_time_mismatch') }
  $real = Get-CimTime (Get-ProcessInfo $probe.Id)
  $match = Test-PidIdentity $probe.Id $real
  $results += [ordered]@{ check = 'identity-match'; expected = 'match'; actual = $match.reason; pass = $match.ok }
  Stop-Process -Id $probe.Id -Force -ErrorAction SilentlyContinue

  # 6) 预占端口
  $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 19400)
  $listener.Start()
  $snap = Get-Listeners @(19400)
  $occupied = Get-Occupancy @(19400) $snap
  $results += [ordered]@{ check = 'port-occupied'; expected = 'occupied_by_self'; actual = ($occupied | Select-Object -First 1); pass = ($occupied.Count -ge 1 -and $occupied[0].pid -eq $PID) }
  $listener.Stop()

  foreach ($r in $results) { if (-not $r.pass) { $failures += $r.check } }
  $report = [ordered]@{ at = (Get-Date).ToUniversalTime().ToString('o'); pid = $PID; results = $results; failures = $failures; pass = ($failures.Count -eq 0) }
  $report | ConvertTo-Json -Depth 8
  try {
    foreach ($path in @($tempRun, $claimBase, $oldDir, $newDir, $legacyBase, $legacyClaimed)) {
      if ($path -and (Test-Path $path)) { Remove-Item -Path $path -Recurse -Force -ErrorAction SilentlyContinue }
    }
    foreach ($path in @("$tempRun.lock", "$claimBase.lock", "$legacyBase.lock", $envNoKey, $fakeYml, $missingYml)) {
      if (Test-Path $path) { Remove-Item -Path $path -Force -ErrorAction SilentlyContinue }
    }
  } catch {}
  $script:ResultCode = $(if ($failures.Count -gt 0) { 1 } else { 0 })
}

# ---- 入口 ----
$script:CollectorRecorderPlan = Resolve-CollectorRecorderPlan -Manifest $CollectorDrainManifest -Scope $CollectorDrainScope `
  -RunDir $RunRoot -RunnerPath $PSCommandPath -RecorderPath $COLLECTOR_RECORDER -CollectorPath $COLLECTOR_EXE `
  -ConfigPath $COLLECTOR_CFG -UnavailablePorts ([int[]]($FROZEN_PORTS + $SHARED_REDIS_PORT))
if ($script:CollectorRecorderPlan) {
  $PORTS['collectorRecorder'] = $script:CollectorRecorderPlan.port
  $FROZEN_PORTS = @($PORTS.Values)
}
if ($SelfTest) { Invoke-SelfTest; exit $script:ResultCode }
if ($DryRun) { Invoke-DryRunPlan; exit $script:ResultCode }
if ($PreflightOnly) { Invoke-PreflightOnly; exit $script:ResultCode }

Write-Step "runRoot=$RunRoot modelMode=$ModelMode faultInjection=$FaultInjection"
$selection = Resolve-ModelSelection $ModelMode $ModelEnvFile
if (-not $selection.complete) { Write-Step "真实模型不可用：$($selection.reason)，缺 $($selection.missing -join ',')；保留失败 run，另建桩轮" }

$run1 = Invoke-WindowRun -RunDir $RunRoot -Selection $selection -Index 1 -ReuseBuild $ReuseBuildDir
$resultRuns = @($run1)
$run2 = $null
if ($run1.failedAt -and -not $run1.blocked -and $ModelMode -eq 'Auto' -and -not $script:CollectorRecorderPlan) {
  $stubDir = "$RunRoot-stub"
  $stubSelection = Resolve-ModelSelection 'Stub' $ModelEnvFile
  Write-Step "真实轮失败（$($run1.failedAt)/$($run1.failure)），另建桩轮：$stubDir"
  $switch = [ordered]@{
    fromRunDir = $run1.runDir; fromStep = $run1.failedAt; reason = $run1.failure
    newRunDir = $stubDir; at = (Get-Date).ToUniversalTime().ToString('o')
  }
  # 真实轮若在建模步骤之前失败则没有 buildDir，退回命令行指定的复用目录；调用方需保证同一工作树同一 HEAD。
  $reuseForStub = $(if ($run1.buildDir) { $run1.buildDir } else { $ReuseBuildDir })
  $run2 = Invoke-WindowRun -RunDir $stubDir -Selection $stubSelection -Index 2 -SwitchFrom $switch -ReuseBuild $reuseForStub
  $resultRuns += $run2
}

$final = $resultRuns[-1]
$overallExit = $(if ($final.blocked) { 2 } elseif ($final.failedAt) { 1 } else { 0 })
[ordered]@{
  mode = 'window'; overallExit = $overallExit; runs = $resultRuns; modelMode = $ModelMode
  overallVerdict = 'UNDECIDED'; note = '缺源诊断：不预许 PASS；gateway_write=NOT_RUN/chain-excluded'
} | ConvertTo-Json -Depth 10
exit $overallExit
