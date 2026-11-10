# 窗口所有权/回收公共函数（P10 与既有窗口共用同一套判据）。
#
# 来源：以下函数体逐字取自 scripts/observability/run-p05-sse-window.ps1
#   103-114 Write-Step / Write-JsonFile / Read-JsonFile
#   116-142 Get-ProcessInfo / Get-CimTime / Get-Listeners
#   144-183 Test-PidIdentity / Get-ProcessTreeIds / Test-PortFree / Get-Occupancy
#   185-240 Enter-RunLock / Exit-RunLock / Claim-RunRoot
#   307-340 Start-OwnedProcess
#   342-394 Wait-HttpPredicate / Wait-TcpPort
#   414-420 Test-ListenerOwned
#
# 约束：本文件只做「抽取」，不改语义。要改判据必须同批改 P05 原文件与使用方，
# 否则两套窗口口径会漂移。P05 原脚本保持自包含，不引用本文件。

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

function Enter-RunLock([string]$Base, [string]$ScriptName) {
  # 并发锁：只挡「同一 base 同时开两个窗口」，不决定数据目录。
  # 锁文件放在 base 的同级（`<base>.lock`），避免把 base 目录提前写成非空、影响原子领取。
  $lock = "$Base.lock"
  $lockDir = Split-Path -Parent $lock
  if ($lockDir -and -not (Test-Path $lockDir)) { New-Item -ItemType Directory -Path $lockDir -Force | Out-Null }
  try {
    $stream = [IO.File]::Open($lock, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    $writer = [IO.StreamWriter]::new($stream)
    $writer.WriteLine((@{ pid = $PID; startedAt = (Get-Date).ToUniversalTime().ToString('o'); script = $ScriptName; base = $Base } | ConvertTo-Json -Compress))
    $writer.Dispose()
    $stream.Dispose()
  } catch {
    $holder = ''
    try { $holder = Get-Content $lock -Raw -ErrorAction SilentlyContinue } catch {}
    throw "LOCK_HELD: 该 RunRoot 已有窗口持有并发锁：$lock；持有者=$holder"
  }
  return $lock
}

function Exit-RunLock([string]$LockPath) {
  if ($LockPath -and (Test-Path $LockPath)) {
    try { Remove-Item $LockPath -Force } catch {}
  }
}

function Claim-RunRoot([string]$Base, [string]$ScriptName) {
  # 原子领取独立 RunRoot：每次执行（含重试）独占一个新目录，顺序重入不覆盖旧元数据与日志。
  # 原子点 = 在候选目录内 CreateNew 创建 `.run-claim`：并发或顺序的第二个领取者必然失败并换名。
  # 已存在的非空目录一律视为他人产物，不接管（防止旧版目录被覆盖）。
  $attempt = 0
  while ($true) {
    $candidate = $(if ($attempt -eq 0) { $Base } else { "$Base-r$($attempt + 1)" })
    $exists = Test-Path $candidate
    if ($exists) {
      $entries = @(Get-ChildItem -Path $candidate -Force -ErrorAction SilentlyContinue)
      if ($entries.Count -gt 0) { $attempt++; continue }
    } else {
      New-Item -ItemType Directory -Path $candidate -Force | Out-Null
    }
    $claimPath = Join-Path $candidate '.run-claim'
    try {
      $stream = [IO.File]::Open($claimPath, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
      $writer = [IO.StreamWriter]::new($stream)
      $writer.WriteLine((@{ pid = $PID; claimedAt = (Get-Date).ToUniversalTime().ToString('o'); requested = $Base; script = $ScriptName } | ConvertTo-Json -Compress))
      $writer.Dispose()
      $stream.Dispose()
      return $candidate
    } catch {
      # 并发另一执行者刚抢到同一候选目录：换名继续领。
      $attempt++
      if ($attempt -gt 64) { throw "RUNROOT_CLAIM_EXHAUSTED: 64 次候选均被占用（base=$Base）" }
    }
  }
}

function Start-OwnedProcess {
  param(
    [string]$Name, [string]$FilePath, [string[]]$ArgumentList, [string]$WorkingDirectory, [hashtable]$EnvVars, [string]$LogDir,
    [ValidateSet('Normal', 'AboveNormal', 'High')][string]$PriorityClass = '',
    # 归属信息：哪个栈、声明端口。P10 要求逐进程记录，P05 传空即保持原记录形状。
    [string]$Stack = '', [int[]]$Ports = @()
  )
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
    # 本机 PowerShell 的 Start-Process 无 -PriorityClass 参数，只能启动后设置。
    if ($PriorityClass) {
      try { $proc.PriorityClass = $PriorityClass } catch { Write-Host "[window] 设置 $Name 优先级失败：$($_.Exception.Message)" }
    }
  } finally {
    foreach ($key in $saved.Keys) { [Environment]::SetEnvironmentVariable($key, $saved[$key], 'Process') }
  }
  $cim = Get-ProcessInfo $proc.Id
  $record = [pscustomobject]@{
    name = $Name; pid = $proc.Id; createdAt = (Get-CimTime $cim)
    startedAt = (Get-Date).ToUniversalTime().ToString('o'); stdout = $stdout; stderr = $stderr
    priorityClass = $(if ($PriorityClass) { $PriorityClass } else { $null })
    stack = $(if ($Stack) { $Stack } else { $null })
    ports = @($Ports)
    commandLine = (@($FilePath) + @($ArgumentList) -join ' ')
  }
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

function Test-ListenerOwned([int]$Port, [int]$RootPid, [object[]]$Snapshot) {
  $listener = $Snapshot | Where-Object { $_.port -eq $Port } | Select-Object -First 1
  if (-not $listener) { return @{ ok = $false; reason = 'no_listener'; port = $Port } }
  $tree = Get-ProcessTreeIds $RootPid
  $owned = $tree -contains $listener.pid
  return @{ ok = $owned; port = $Port; listenerPid = $listener.pid; listenerName = $listener.processName; rootPid = $RootPid; reason = $(if ($owned) { 'owned' } else { 'foreign_listener' }) }
}
