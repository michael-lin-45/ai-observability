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
  [int]$BackendReadyTimeoutSec = 240,
  [int]$JavaReadyTimeoutSec = 180,
  [int]$UiReadyTimeoutSec = 90,
  [int]$DriverTimeoutSec = 480
)

$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))

# ---- 冻结配置：端口、路径、用例、身份来源 ----
$PORTS = [ordered]@{
  ui = 18477; gateway = 18410; java = 18411; backend = 19080; management = 19081
  redis = 16389; otlp = 19318; prometheus = 19320; stub = 19309; cdp = 9333
}
$FROZEN_PORTS = @($PORTS.Values)
$SHARED_REDIS_PORT = 6379
$GATEWAY_PORT = $PORTS.gateway
$CHAT_PATH = '/api/jiuwen/workflow-bank/chat'

# 固定用例：两轮完全相同；第一项为负控（桩拒绝），第二项为正控（真实/桩共同支持）。
$FIXED_SCENARIOS = @(
  @{ name = 'balance'; text = '查一下余额' },
  @{ name = 'balance-supported'; text = '查询余额' }
)
$HIDDEN_TEXT = '查一下余额'

if (-not $RunRoot) { $RunRoot = Join-Path $repoRoot ('tmp/test/p05-sse-' + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
$RunRoot = [IO.Path]::GetFullPath($RunRoot)
if ($ReuseBuildDir) { $ReuseBuildDir = [IO.Path]::GetFullPath($ReuseBuildDir) }
if (-not $ModelEnvFile) { $ModelEnvFile = Join-Path $repoRoot 'tmp/test/jiuwen-model/env.sh' }
if (-not $DriverPath) { $DriverPath = Join-Path $repoRoot 'test/observability/p05-sse-window-driver.mjs' }
if (-not $UiRoot) { $UiRoot = 'D:\GitHub\worktrees\mobile-ai-bank-ui-observation-1102' }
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
$REDIS_SERVER = 'D:\Tools\Redis\bin\redis-server.exe'
$STUB_MODEL = Join-Path $repoRoot 'demo/mobile-bank-jiuwen-java/adapter/testing/deterministic_model.py'
$TOKEN_FILE = Join-Path $BACKEND_DIR 'data/obs-ingest-token.txt'

$script:Started = @()
$script:RunLockPath = $null
$script:Events = @()
$script:ResultCode = 0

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

function Enter-RunLock([string]$RunDir) {
  $lock = Join-Path $RunDir '.window.lock'
  if (-not (Test-Path $RunDir)) { New-Item -ItemType Directory -Path $RunDir -Force | Out-Null }
  try {
    $stream = [IO.File]::Open($lock, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    $writer = [IO.StreamWriter]::new($stream)
    $writer.WriteLine((@{ pid = $PID; startedAt = (Get-Date).ToUniversalTime().ToString('o'); script = 'run-p05-sse-window.ps1' } | ConvertTo-Json -Compress))
    $writer.Dispose()
    $stream.Dispose()
  } catch {
    $holder = ''
    try { $holder = Get-Content $lock -Raw -ErrorAction SilentlyContinue } catch {}
    throw "LOCK_HELD: 该 run 目录已有窗口持有锁：$lock；持有者=$holder"
  }
  $script:RunLockPath = $lock
}

function Exit-RunLock() {
  if ($script:RunLockPath -and (Test-Path $script:RunLockPath)) {
    try { Remove-Item $script:RunLockPath -Force } catch {}
  }
  $script:RunLockPath = $null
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

function Resolve-ModelSelection([string]$Mode, [string]$EnvFile) {
  if ($Mode -eq 'Stub') {
    return [pscustomobject]@{
      mode = 'Stub'; complete = $true; reason = 'explicit_stub'
      base = 'http://127.0.0.1:19309/v1'; name = 'bank-fixture-a'; key = 'fixture-not-a-credential'
      realModelQualityClaimed = $false; missing = @()
    }
  }
  $vals = Read-ModelEnv $EnvFile
  $missing = @()
  foreach ($name in @('OJ_MODEL_BASE', 'OJ_MODEL_NAME', 'OJ_MODEL_KEY')) {
    if (-not $vals.ContainsKey($name) -or [string]::IsNullOrWhiteSpace($vals[$name])) { $missing += $name }
  }
  if ($missing.Count -gt 0) {
    return [pscustomobject]@{
      mode = 'Real'; complete = $false; reason = 'REAL_MODEL_CONFIG_INCOMPLETE'
      base = $null; name = $null; key = $null; realModelQualityClaimed = $false; missing = $missing
    }
  }
  return [pscustomobject]@{
    mode = 'Real'; complete = $true; reason = 'real_model_config_present'
    base = (Add-V1Segment $vals['OJ_MODEL_BASE']); name = $vals['OJ_MODEL_NAME']; key = $vals['OJ_MODEL_KEY']
    realModelQualityClaimed = $true; missing = @()
  }
}

function Start-OwnedProcess {
  param([string]$Name, [string]$FilePath, [string[]]$ArgumentList, [string]$WorkingDirectory, [hashtable]$EnvVars, [string]$LogDir)
  $saved = @{}
  try {
    if ($EnvVars) {
      foreach ($key in $EnvVars.Keys) {
        $saved[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        [Environment]::SetEnvironmentVariable($key, [string]$EnvVars[$key], 'Process')
      }
    }
    $stdout = Join-Path $LogDir "$Name.out.log"
    $stderr = Join-Path $LogDir "$Name.err.log"
    $proc = Start-Process -FilePath $FilePath -ArgumentList $ArgumentList -WorkingDirectory $WorkingDirectory `
      -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr -WindowStyle Hidden
  } finally {
    foreach ($key in $saved.Keys) { [Environment]::SetEnvironmentVariable($key, $saved[$key], 'Process') }
  }
  $cim = Get-ProcessInfo $proc.Id
  $record = [pscustomobject]@{
    name = $Name; pid = $proc.Id; createdAt = (Get-CimTime $cim)
    startedAt = (Get-Date).ToUniversalTime().ToString('o'); stdout = $stdout; stderr = $stderr
  }
  $script:Started += $record
  return $record
}

function Wait-HttpPredicate {
  param([string]$Url, [scriptblock]$Predicate, [int]$TimeoutSec, [string]$Name)
  $deadline = (Get-Date).AddSeconds($TimeoutSec)
  $last = $null
  while ((Get-Date) -lt $deadline) {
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
  return @{ ok = $false; status = $null; error = $last; url = $Url; timeoutSec = $TimeoutSec }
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
  param([string]$RunDir, [string]$M2Source, [string]$M2Existing)
  $result = [ordered]@{ m2 = $null; m2Source = $M2Source; copied = $null; backend = $null; workflow = $null; deps = $null }
  if ($M2Existing -and (Test-Path $M2Existing)) {
    $result.m2 = $M2Existing
    $result.m2Source = 'reused_from_previous_run'
  } else {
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
  }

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
  $record = [ordered]@{ source = $null; chromePid = $null; profile = $null; identity = $null; killed = $false; profileRemoved = $false; cdpAfter = @() }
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
      $record.identity = @{ pid = $record.chromePid; verified = $false; reason = 'pid_not_found' }
    }
  } else {
    $record.identity = @{ verified = $false; reason = 'no_driver_chrome_record' }
  }
  if ($record.profile -and $record.profile -like '*p05-sse-chrome-*') {
    try {
      $resolved = [IO.Path]::GetFullPath($record.profile)
      if ($resolved.StartsWith([IO.Path]::GetFullPath($env:TEMP)) -and (Test-Path $resolved)) {
        Remove-Item -Path $resolved -Recurse -Force
        $record.profileRemoved = $true
      }
    } catch {}
  }
  $record.cdpAfter = Get-Listeners @($CdpPort)
  return $record
}

function Invoke-Recycle {
  param([string]$RunDir, [int[]]$Ports)
  $receipt = [ordered]@{
    startedAt = (Get-Date).ToUniversalTime().ToString('o')
    order = @('ui', 'workflow-bank', 'stub-model', 'collector', 'backend', 'redis')
    stopped = @(); skipped = @(); portsAfter = @(); pidsAfter = @(); chrome = $null; verified = $false
  }
  foreach ($name in $receipt.order) {
    $entries = @($script:Started | Where-Object { $_.name -eq $name })
    foreach ($entry in $entries) {
      $identity = Test-PidIdentity $entry.pid $entry.createdAt
      if ($identity.reason -eq 'pid_not_found') {
        # 组件自行退出：不是残留，也不属于身份不符；单独记录，不阻断 verified。
        $receipt.stopped += [ordered]@{ name = $name; pid = $entry.pid; alreadyExited = $true }
        continue
      }
      if (-not $identity.ok) {
        $receipt.skipped += [ordered]@{ name = $name; pid = $entry.pid; reason = "IDENTITY_MISMATCH: $($identity.reason)"; expected = $identity.expected; actual = $identity.actual }
        continue
      }
      $tree = @(Get-ProcessTreeIds $entry.pid)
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
        treeSize = $tree.Count; aliveAfter = [bool](Get-ProcessInfo $entry.pid)
      }
    }
  }
  $artifactDir = Get-ChildItem (Join-Path $RunDir 'artifacts') -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($artifactDir) { $receipt.chrome = Invoke-ChromeFallback -ArtifactsDir $artifactDir.FullName -CdpPort $PORTS.cdp }

  $deadline = (Get-Date).AddSeconds(30)
  do {
    $snapshot = Get-Listeners $Ports
    if (-not ($snapshot | Where-Object { $_.port -ne $SHARED_REDIS_PORT })) { break }
    Start-Sleep -Seconds 2
  } while ((Get-Date) -lt $deadline)
  $snapshot = Get-Listeners $Ports
  foreach ($entry in $script:Started) {
    $receipt.pidsAfter += [ordered]@{ name = $entry.name; pid = $entry.pid; alive = [bool](Get-ProcessInfo $entry.pid) }
  }
  $receipt.portsAfter = @($Ports | ForEach-Object {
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
    runDir = $RunDir; runIndex = $Index; startedAt = $null; endedAt = $null
    source = @{ demo = (Get-RepoSnapshot $repoRoot); ui = (Get-RepoSnapshot $UiRoot) }
    model = [ordered]@{
      mode = $Selection.mode; name = $Selection.name; baseHostOnly = $(if ($Selection.base) { (([uri]$Selection.base).Host) } else { $null })
      realModelQualityClaimed = $Selection.realModelQualityClaimed; complete = $Selection.complete; reason = $Selection.reason
      missing = $Selection.missing; switch = $SwitchFrom
    }
    components = @(); readiness = @(); build = $null; driver = $null
    layerAccounting = [ordered]@{
      root_decision = 'FOUND/MISSING 由驱动逐场景给出'
      ui_arrival = 'FOUND/MISSING 由驱动逐场景给出'
      ui_render = 'FOUND/MISSING 由驱动逐场景给出'
      gateway_write = @{ status = 'NOT_RUN'; class = 'chain-excluded'; reason = 'UI 直连 18411；本轮链上无 gateway' }
      attempt_id = @{ status = 'MISSING_SOURCE'; class = 'local_identity' }
      model_stream_end = @{ status = 'MISSING_SOURCE'; class = 'external_model' }
    }
    platformQuery = @{ status = 'NOT_RUN'; reason = 'no_platform_auth' }
    overall = 'UNDECIDED'
  }
  $state = @{ failedAt = $null; failure = $null; exitCode = 0 }
  $components = @()
  $stubAudit = $null
  $failed = $false
  $script:Started = @()   # 每次 run 只回收本 run 启动的 PID，不复用上一轮记录

  try {
    $meta.startedAt = (Get-Date).ToUniversalTime().ToString('o')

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

    Enter-RunLock $RunDir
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

    if ($ReuseBuildDir -and (Test-Path (Join-Path $ReuseBuildDir 'deps-summary.json'))) {
      $deps = Read-JsonFile (Join-Path $ReuseBuildDir 'deps-summary.json')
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
      $complete = $m2Exists -and ($jars.Count -ge 2) -and (@($jars | Where-Object { -not $_.matches }).Count -eq 0)
      $build = [ordered]@{
        reusedFrom = $ReuseBuildDir
        reuseSourceRun = Split-Path -Parent $ReuseBuildDir
        depsSummaryDir = $ReuseBuildDir
        depsSummaryFile = (Join-Path $ReuseBuildDir 'deps-summary.json')
        closureSource = $deps.closureSource
        privateRepo = $m2Path
        privateRepoExists = $m2Exists
        deps = $deps
        jars = $jars
        complete = $complete
        backend = @{ jar = $jars[0].jar; sha256 = $jars[0].recordedSha256; bytes = $jars[0].recordedBytes }
        workflow = @{ jar = $jars[1].jar; sha256 = $jars[1].recordedSha256; bytes = $jars[1].recordedBytes }
      }
      Write-Step "复用已构建产物：$ReuseBuildDir（complete=$complete）"
      if (-not $complete) { throw "复用构建不完整：$ReuseBuildDir（私仓存在=$m2Exists，jar 校验见 build.jars）" }
    } else {
      Write-Step '构建（私有 Maven 仓 + 隔离输出）'
      $build = Invoke-Build -RunDir $RunDir -M2Source $ClosureRepo -M2Existing $ReuseBuild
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
    $backendEnv = @{
      OBS_REDIS_HOST = '127.0.0.1'; OBS_REDIS_PORT = "$($PORTS.redis)"; OBS_REDIS_DATABASE = '0'
      OBS_INGEST_TOKEN = $token; OBS_METRIC_QUERY_SOURCE = 'sql'
      # 空库启动必须给 bootstrap 管理员种子；本轮只建库、不登录，凭据仅用于种子。
      OBS_BOOTSTRAP_ADMIN_USERNAME = $(if ($env:OBS_BOOTSTRAP_ADMIN_USERNAME) { $env:OBS_BOOTSTRAP_ADMIN_USERNAME } else { 'p05-window-admin' })
      OBS_BOOTSTRAP_ADMIN_PASSWORD = $(if ($env:OBS_BOOTSTRAP_ADMIN_PASSWORD) { $env:OBS_BOOTSTRAP_ADMIN_PASSWORD } else { 'P05-window-2026' })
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
    $collectorProc = Start-OwnedProcess -Name 'collector' -FilePath $COLLECTOR_EXE -ArgumentList @('--config', $COLLECTOR_CFG) -WorkingDirectory $repoRoot -EnvVars $collectorEnv -LogDir (Join-Path $RunDir 'logs')
    $collectorReady = Wait-HttpPredicate -Url "http://127.0.0.1:$($PORTS.prometheus)/metrics" -Predicate { param($body, $response) $response.StatusCode -eq 200 } -TimeoutSec 60 -Name 'collector'
    $collectorOwn = Test-ListenerOwned $PORTS.prometheus $collectorProc.pid (Get-Listeners @($PORTS.prometheus, $PORTS.otlp))
    $components += [ordered]@{ name = 'collector'; pid = $collectorProc.pid; port = $PORTS.prometheus; startedAt = $collectorProc.startedAt; ready = ($collectorReady.ok -and $collectorOwn.ok); probe = @{ http = $collectorReady; listener = $collectorOwn } }
    if (-not ($collectorReady.ok -and $collectorOwn.ok)) { $state.failedAt = 'collector'; throw "collector 未就绪：$($collectorReady.error)" }

    if ($FaultInjection -eq 'step-fail') { throw 'INJECTED_STEP_FAIL' }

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
    $wfEnv = @{ SPRING_APPLICATION_JSON = (@{ 'workflow.bank.ingest-token' = $token; 'workflow.bank.model.api-key' = $Selection.key } | ConvertTo-Json -Compress) }
    $wfArgs = @(
      '-jar', $build.workflow.jar,
      "--server.port=$($PORTS.java)", '--workflow.bank.owner-registered=true',
      "--workflow.bank.data-dir=$(Join-Path $RunDir 'workflow-bank-data')",
      "--workflow.bank.p05-evidence-dir=$(Join-Path $RunDir 'p05-evidence')",
      "--workflow.bank.otlp.endpoint=http://127.0.0.1:$($PORTS.otlp)",
      "--workflow.bank.platform-base-url=http://127.0.0.1:$($PORTS.backend)",
      '--workflow.bank.execution-mode=agent', '--workflow.bank.trace.sample-rate=1.0',
      "--workflow.bank.model.api-base=$($Selection.base)", "--workflow.bank.model.name=$($Selection.name)"
    )
    $wfProc = Start-OwnedProcess -Name 'workflow-bank' -FilePath 'java' -ArgumentList $wfArgs -WorkingDirectory $RunDir -EnvVars $wfEnv -LogDir (Join-Path $RunDir 'logs')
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
      '--service-ports', (($PORTS.Values) -join ','), '--gateway-mode', 'chain-excluded', '--chrome', $Chrome
    )
    foreach ($scenario in $FIXED_SCENARIOS) { $driverArgs += @('--scenario', "$($scenario.name)=$($scenario.text)") }
    $driverOut = Join-Path $RunDir 'logs/driver.out.log'
    $driverErr = Join-Path $RunDir 'logs/driver.err.log'
    # 桩审计按本次驱动执行切片，避免同 RunRoot 多次执行时把前一次的 422 混进本次证据。
    $script:StubAuditOffset = $(if ($stubAudit -and (Test-Path $stubAudit)) { @(Get-Content $stubAudit -Encoding utf8).Count } else { 0 })
    $driverProc = Start-Process -FilePath 'node' -ArgumentList $driverArgs -WorkingDirectory $repoRoot -PassThru -RedirectStandardOutput $driverOut -RedirectStandardError $driverErr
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
    if (-not $state.failedAt) { $state.failedAt = 'exception' }
    if (-not $state.failure) { $state.failure = $_.Exception.Message }
    Write-Host "[window] 失败于 $($state.failedAt)：$($state.failure)"
  } finally {
    if ($state.blocked) {
      $meta.endedAt = (Get-Date).ToUniversalTime().ToString('o')
      $meta.failedAt = $state.failedAt
      $meta.failure = $state.failure
      $meta.exitCode = 2
      $meta.components = @()
      Write-Step 'preflight 阻断：未启动任何组件，未创建 run 目录，无回收动作'
    } else {
      Write-Step '回收（UI → workflow-bank(+桩) → collector → backend → Redis）'
      try { $meta.components = $components } catch {}
      $recycle = Invoke-Recycle -RunDir $RunDir -Ports ([int[]]$FROZEN_PORTS)
      Write-JsonFile (Join-Path $RunDir 'recycle-receipt.json') $recycle
      Exit-RunLock
      $meta.endedAt = (Get-Date).ToUniversalTime().ToString('o')
      $meta.failedAt = $state.failedAt
      $meta.failure = $state.failure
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
  New-Item -ItemType Directory -Path $RunRoot -Force | Out-Null
  Write-JsonFile (Join-Path $RunRoot 'preflight.json') ([ordered]@{
      at = (Get-Date).ToUniversalTime().ToString('o'); checkedPorts = $FROZEN_PORTS; result = 'FREE'
      sharedRedisObserved = @($snapshot | Where-Object { $_.port -eq $SHARED_REDIS_PORT })
    })
  Write-Host '[preflight] FREE：十口全空；6379 仅观察'
  $script:ResultCode = 0
}

function Invoke-DryRunPlan {
  $selection = Resolve-ModelSelection $ModelMode $ModelEnvFile
  $plan = [ordered]@{
    mode = 'dry-run'; runRoot = $RunRoot
    ports = [ordered]@{ frozen = $FROZEN_PORTS; sharedRedisObservedOnly = $SHARED_REDIS_PORT }
    preflightSnapshot = @(Get-Listeners ([int[]]($FROZEN_PORTS + $SHARED_REDIS_PORT)))
    model = [ordered]@{
      requested = $ModelMode; resolved = $selection.mode; complete = $selection.complete; reason = $selection.reason
      missing = $selection.missing; name = $selection.name
      baseHostOnly = $(if ($selection.base) { (([uri]$selection.base).Host) } else { $null })
      realModelQualityClaimed = $selection.realModelQualityClaimed
    }
    scenarios = @($FIXED_SCENARIOS | ForEach-Object { "$($_.name)=$($_.text)" })
    hiddenText = $HIDDEN_TEXT
    proxy = @{ uiPort = $PORTS.ui; target = "http://127.0.0.1:$($PORTS.java)"; chatPath = $CHAT_PATH; gatewayStarts = $false; gatewayReason = 'protocol_mismatch/chain-excluded' }
    startupOrder = @('redis', 'backend', 'collector', 'stub-model(仅桩轮)', 'workflow-bank', 'ui')
    recycleOrder = @('ui', 'workflow-bank', 'stub-model', 'collector', 'backend', 'redis')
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

  # 1) 同 run 重入
  $tempRun = Join-Path $repoRoot ('tmp/test/p05-window-selftest-' + (Get-Date -Format 'HHmmss'))
  New-Item -ItemType Directory -Path $tempRun -Force | Out-Null
  $lock = Join-Path $tempRun '.window.lock'
  '{ "holder": "selftest" }' | Set-Content -Path $lock -Encoding utf8
  try {
    Enter-RunLock $tempRun
    $results += [ordered]@{ check = 'lock-reentry'; expected = 'LOCK_HELD'; actual = 'acquired'; pass = $false }
    Exit-RunLock
  } catch {
    $results += [ordered]@{ check = 'lock-reentry'; expected = 'LOCK_HELD'; actual = $_.Exception.Message; pass = ($_.Exception.Message -like 'LOCK_HELD*') }
  }
  Remove-Item $lock -Force -ErrorAction SilentlyContinue

  # 2) 回收身份不符
  $probe = Start-Process -FilePath 'pwsh.exe' -ArgumentList @('-NoProfile', '-Command', 'Start-Sleep -Seconds 20') -PassThru -WindowStyle Hidden
  Start-Sleep -Milliseconds 600
  $identity = Test-PidIdentity $probe.Id '2000-01-01T00:00:00.0000000Z'
  $results += [ordered]@{ check = 'identity-mismatch'; expected = 'creation_time_mismatch'; actual = $identity.reason; pass = (-not $identity.ok -and $identity.reason -eq 'creation_time_mismatch') }
  $real = Get-CimTime (Get-ProcessInfo $probe.Id)
  $match = Test-PidIdentity $probe.Id $real
  $results += [ordered]@{ check = 'identity-match'; expected = 'match'; actual = $match.reason; pass = $match.ok }
  Stop-Process -Id $probe.Id -Force -ErrorAction SilentlyContinue

  # 3) 预占端口
  $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 19400)
  $listener.Start()
  $snap = Get-Listeners @(19400)
  $occupied = Get-Occupancy @(19400) $snap
  $results += [ordered]@{ check = 'port-occupied'; expected = 'occupied_by_self'; actual = ($occupied | Select-Object -First 1); pass = ($occupied.Count -ge 1 -and $occupied[0].pid -eq $PID) }
  $listener.Stop()

  foreach ($r in $results) { if (-not $r.pass) { $failures += $r.check } }
  $report = [ordered]@{ at = (Get-Date).ToUniversalTime().ToString('o'); pid = $PID; results = $results; failures = $failures; pass = ($failures.Count -eq 0) }
  $report | ConvertTo-Json -Depth 8
  try { Remove-Item $tempRun -Recurse -Force -ErrorAction SilentlyContinue } catch {}
  $script:ResultCode = $(if ($failures.Count -gt 0) { 1 } else { 0 })
}

# ---- 入口 ----
if ($SelfTest) { Invoke-SelfTest; exit $script:ResultCode }
if ($DryRun) { Invoke-DryRunPlan; exit $script:ResultCode }
if ($PreflightOnly) { Invoke-PreflightOnly; exit $script:ResultCode }

Write-Step "runRoot=$RunRoot modelMode=$ModelMode faultInjection=$FaultInjection"
$selection = Resolve-ModelSelection $ModelMode $ModelEnvFile
if (-not $selection.complete) { Write-Step "真实模型不可用：$($selection.reason)，缺 $($selection.missing -join ',')；保留失败 run，另建桩轮" }

$run1 = Invoke-WindowRun -RunDir $RunRoot -Selection $selection -Index 1 -ReuseBuild $ReuseBuildDir
$resultRuns = @($run1)
$run2 = $null
if ($run1.failedAt -and -not $run1.blocked -and $ModelMode -eq 'Auto') {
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
