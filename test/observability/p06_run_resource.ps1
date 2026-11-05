# P06 run resource contract.
# Dot-source this file. Running it directly does not start a stack.

$script:P06ResourceLibrary = $true

function New-P06Result {
  param(
    [Parameter(Mandatory)][string]$Verdict,
    [Parameter(Mandatory)][string]$Reason,
    [string]$Detail = '',
    [string]$RunDirectory = '',
    [object[]]$Records = @(),
    [int[]]$Owners = @(),
    [object]$Cleanup = $null,
    [string]$LockEvent = '',
    [object]$Lock = $null
  )
  [pscustomobject]@{
    Verdict = $Verdict
    Reason = $Reason
    Detail = $Detail
    RunDirectory = $RunDirectory
    Records = @($Records)
    Owners = @($Owners)
    Cleanup = $Cleanup
    LockEvent = $LockEvent
    Lock = $Lock
  }
}

function Get-P06ListenOwners {
  param([Parameter(Mandatory)][int]$Port)
  # A failed query must not look like an empty port.
  try {
    $rows = @(Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction Stop)
  } catch {
    # This cmdlet reports an empty result as a not-found error. That is zero listeners.
    # Any other failure stays a failure so a free port cannot be assumed.
    if ($_.Exception.Message -like '*No matching MSFT_NetTCPConnection*') {
      return @()
    }
    throw
  }
  $owners = New-Object System.Collections.Generic.List[int]
  foreach ($row in $rows) {
    $pidValue = [int]$row.OwningProcess
    if (-not $owners.Contains($pidValue)) { $owners.Add($pidValue) }
  }
  return @($owners)
}

function Resolve-P06RunPath {
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [Parameter(Mandatory)][string]$AllowedRoot
  )
  $root = [System.IO.Path]::GetFullPath($AllowedRoot)
  $full = [System.IO.Path]::GetFullPath($RunDirectory)
  $prefix = $root.TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
  if (-not $full.StartsWith($prefix, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw "run path is not inside the allowed root"
  }
  $cursor = $full
  while ($cursor -and $cursor.Length -ge $root.Length) {
    if (Test-Path -LiteralPath $cursor) {
      $item = Get-Item -Force -LiteralPath $cursor
      if ($item.Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
        throw "reparse point inside allowed root: $cursor"
      }
    }
    if ($cursor.Equals($root, [System.StringComparison]::OrdinalIgnoreCase)) { break }
    $parent = [System.IO.Path]::GetDirectoryName($cursor)
    if (-not $parent -or $parent -eq $cursor) { break }
    $cursor = $parent
  }
  return $full
}

function Test-P06PortsFree {
  param(
    [int[]]$Ports = @(),
    [string]$RunDirectory = ''
  )
  foreach ($port in @($Ports)) {
    try {
      $owners = @(Get-P06ListenOwners -Port $port)
    } catch {
      return (New-P06Result -Verdict 'RED' -Reason 'port-check-failed' -Detail $_.Exception.Message -RunDirectory $RunDirectory)
    }
    if ($owners.Count -gt 0) {
      return (New-P06Result -Verdict 'RED' -Reason 'port-occupied' -Detail "port $port" -RunDirectory $RunDirectory -Owners $owners)
    }
  }
  return (New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $RunDirectory)
}

function Initialize-P06RunDirectory {
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [Parameter(Mandatory)][string]$AllowedRoot,
    [int[]]$Ports = @(),
    [switch]$HoldLock
  )
  try {
    $full = Resolve-P06RunPath -RunDirectory $RunDirectory -AllowedRoot $AllowedRoot
  } catch {
    $message = $_.Exception.Message
    if ($message -like '*not inside the allowed root*') {
      return (New-P06Result -Verdict 'RED' -Reason 'path-outside-root' -Detail $message)
    }
    if ($message -like '*reparse point inside allowed root*') {
      return (New-P06Result -Verdict 'RED' -Reason 'path-escape' -Detail $message)
    }
    throw
  }
  $parent = [System.IO.Path]::GetDirectoryName($full)
  if (-not (Test-Path -LiteralPath $parent -PathType Container)) {
    return (New-P06Result -Verdict 'RED' -Reason 'parent-missing' -Detail $parent -RunDirectory $full)
  }
  $portsFree = Test-P06PortsFree -Ports $Ports -RunDirectory $full
  if ($portsFree.Verdict -ne 'PASS') { return $portsFree }
  # One run lifecycle lock for initial start, resume, the real launcher and the C driver.
  # It is taken before the directory is created so an initial starter cannot create a
  # window while a resumer still holds the same run.
  $lock = $null
  $lockEvent = ''
  if ($HoldLock) {
    $entered = Enter-P06RunLock -RunDirectory $full
    if ($entered.Result.Verdict -ne 'PASS') { return $entered.Result }
    $lock = $entered
    $lockEvent = [string]$entered.Result.LockEvent
  }
  if (Test-Path -LiteralPath $full) {
    if ($lock) { Exit-P06RunLock -Lock $lock -Outcome 'released' -Verdict 'RED' -Reason 'path-exists' }
    return (New-P06Result -Verdict 'RED' -Reason 'path-exists' -Detail $full -RunDirectory $full)
  }
  try {
    $created = New-Item -ItemType Directory -Path $full -ErrorAction Stop
  } catch {
    if ($lock) { Exit-P06RunLock -Lock $lock -Outcome 'released' -Verdict 'RED' -Reason 'path-exists' }
    return (New-P06Result -Verdict 'RED' -Reason 'path-exists' -Detail $_.Exception.Message -RunDirectory $full)
  }
  $marker = Join-Path $created.FullName 'evidence-marker.txt'
  [System.IO.File]::WriteAllText($marker, "created`n", [System.Text.UTF8Encoding]::new($false))
  return (New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $created.FullName -Lock $lock -LockEvent $lockEvent)
}

function Stop-P06HeldProcess {
  param(
    [Parameter(Mandatory)]$Process,
    [Parameter(Mandatory)][int]$ExpectedPid
  )
  $Process.Refresh()
  if ($Process.HasExited) { return }
  if ([int]$Process.Id -ne $ExpectedPid) { throw "held process pid is not the registered pid" }
  Stop-Process -Id $Process.Id -Force
}

function Test-P06OwnedIdentity {
  param($Record)
  if (-not $Record -or -not $Record.Pid -or -not $Record.Path -or -not $Record.StartUtc) {
    return @{ Status = 'mismatch'; Detail = 'incomplete ownership record' }
  }
  $held = $Record.Process
  if ($held) {
    try { $held.Refresh() } catch { return @{ Status = 'mismatch'; Detail = 'held process cannot be refreshed' } }
    if ($held.HasExited) { return @{ Status = 'gone'; Detail = 'held process already exited' } }
    if ([int]$held.Id -ne [int]$Record.Pid) {
      return @{ Status = 'mismatch'; Detail = 'held pid differs from record' }
    }
  }
  $live = Get-Process -Id ([int]$Record.Pid) -ErrorAction SilentlyContinue
  if (-not $live) { return @{ Status = 'gone'; Detail = 'pid not present' } }
  $recorded = if ($Record.StartUtc -is [datetime]) {
    $Record.StartUtc.ToUniversalTime().ToString('o')
  } else { [string]$Record.StartUtc }
  $liveStart = $live.StartTime.ToUniversalTime().ToString('o')
  $sameStart = $liveStart -eq $recorded
  $samePath = [string]::Equals([string]$live.Path, [string]$Record.Path, [System.StringComparison]::OrdinalIgnoreCase)
  if (-not $sameStart -or -not $samePath) {
    return @{ Status = 'mismatch'; Detail = "birth or path mismatch liveStart=$liveStart recorded=$recorded" }
  }
  return @{ Status = 'live'; Live = $live; Detail = '' }
}

function Register-P06StartedProcess {
  param(
    [Parameter(Mandatory)]$Process,
    [Parameter(Mandatory)][string]$Name
  )
  if (-not $Process) {
    return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail 'starter returned no process')
  }
  $deadline = (Get-Date).AddSeconds(2)
  $identity = $null
  do {
    try { $Process.Refresh() } catch { }
    if ($Process.HasExited) {
      return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail 'process exited before identity was recorded')
    }
    $identity = Get-Process -Id $Process.Id -ErrorAction SilentlyContinue
    if ($identity -and $identity.Path -and $identity.StartTime) { break }
    Start-Sleep -Milliseconds 50
  } while ((Get-Date) -lt $deadline)
  if (-not $identity -or -not $identity.Path) {
    try { Stop-P06HeldProcess -Process $Process -ExpectedPid ([int]$Process.Id) } catch { }
    return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail 'process identity incomplete; held process stop attempted')
  }
  $record = [pscustomobject]@{
    Name = $Name
    Pid = [int]$identity.Id
    Path = [string]$identity.Path
    StartUtc = $identity.StartTime.ToUniversalTime().ToString('o')
    Process = $Process
  }
  return (New-P06Result -Verdict 'PASS' -Reason 'ok' -Records @($record))
}

function Save-P06Ownership {
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [object[]]$Records = @()
  )
  $items = @($Records | ForEach-Object {
    [ordered]@{ name = $_.Name; pid = $_.Pid; path = $_.Path; startUtc = $_.StartUtc }
  })
  $json = ConvertTo-Json -InputObject @($items) -Depth 4 -AsArray
  $path = Join-Path $RunDirectory 'ownership.json'
  if (Test-Path -LiteralPath $path) {
    return (New-P06Result -Verdict 'RED' -Reason 'ownership-exists' -Detail $path -RunDirectory $RunDirectory)
  }
  try {
    $stream = [System.IO.File]::Open($path, [System.IO.FileMode]::CreateNew, [System.IO.FileAccess]::Write)
  } catch {
    if (Test-Path -LiteralPath $path) {
      return (New-P06Result -Verdict 'RED' -Reason 'ownership-exists' -Detail $path -RunDirectory $RunDirectory)
    }
    throw
  }
  $writer = New-Object System.IO.StreamWriter($stream, [System.Text.UTF8Encoding]::new($false))
  try {
    $writer.Write($json)
  } finally {
    $writer.Dispose()
  }
  return (New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $RunDirectory)
}

function Invoke-P06OwnedCleanup {
  param(
    [object[]]$Records = @(),
    [scriptblock]$StopAction = $null
  )
  $list = @($Records)
  foreach ($record in $list) {
    $identity = Test-P06OwnedIdentity $record
    if ($identity.Status -eq 'mismatch') {
      return (New-P06Result -Verdict 'RED' -Reason 'identity-mismatch' -Detail $identity.Detail -Records $list)
    }
  }
  foreach ($record in $list) {
    $identity = Test-P06OwnedIdentity $record
    if ($identity.Status -eq 'gone') { continue }
    if ($identity.Status -ne 'live') {
      return (New-P06Result -Verdict 'RED' -Reason 'identity-mismatch' -Detail $identity.Detail -Records $list)
    }
    try {
      if ($StopAction) {
        & $StopAction $identity.Live $record
      } elseif ($record.Process) {
        Stop-P06HeldProcess -Process $record.Process -ExpectedPid ([int]$record.Pid)
      } else {
        Stop-P06HeldProcess -Process $identity.Live -ExpectedPid ([int]$record.Pid)
      }
    } catch {
      return (New-P06Result -Verdict 'RED' -Reason 'cleanup-first-error' -Detail $_.Exception.Message -Records $list)
    }
  }
  return (New-P06Result -Verdict 'PASS' -Reason 'ok' -Records $list)
}

function Get-P06SelfIdentity {
  $live = Get-Process -Id $PID -ErrorAction Stop
  return [ordered]@{
    pid = [int]$live.Id
    path = [string]$live.Path
    startUtc = $live.StartTime.ToUniversalTime().ToString('o')
    commandLine = [string][System.Environment]::CommandLine
  }
}

function Read-P06StreamText {
  param([Parameter(Mandatory)]$Stream)
  $Stream.Position = 0
  $reader = [System.IO.StreamReader]::new($Stream, [System.Text.UTF8Encoding]::new($false), $false, 8192, $true)
  try { return $reader.ReadToEnd() } finally { $reader.Dispose() }
}

function Write-P06StreamText {
  param([Parameter(Mandatory)]$Stream, [Parameter(Mandatory)][string]$Text)
  $bytes = [System.Text.Encoding]::UTF8.GetBytes($Text)
  $Stream.Position = 0
  $Stream.SetLength(0)
  $Stream.Write($bytes, 0, $bytes.Length)
  $Stream.Flush()
}

function Get-P06RunLockPath {
  # The lock lives next to the run directory, not inside it: an initial starter must
  # take it before the directory exists, and a resumer must take the same file.
  param([Parameter(Mandatory)][string]$RunDirectory)
  $full = [System.IO.Path]::GetFullPath($RunDirectory)
  $parent = [System.IO.Path]::GetDirectoryName($full)
  return (Join-Path $parent ([System.IO.Path]::GetFileName($full) + '.run-lock.json'))
}

function Enter-P06RunLock {
  param([Parameter(Mandatory)][string]$RunDirectory)
  $path = Get-P06RunLockPath -RunDirectory $RunDirectory
  try {
    # FileShare.None is an operating-system handle: the holder keeps it open for the
    # whole round, and a crashed holder releases it without leaving a re-usable guess.
    $stream = [System.IO.File]::Open($path, [System.IO.FileMode]::OpenOrCreate, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
  } catch {
    return @{ Result = (New-P06Result -Verdict 'RED' -Reason 'resume-busy' -Detail $_.Exception.Message -RunDirectory $RunDirectory -LockEvent 'resume-busy'); Stream = $null }
  }
  $previous = $null
  try {
    $text = Read-P06StreamText -Stream $stream
    if (-not [string]::IsNullOrWhiteSpace($text)) {
      $previous = ConvertFrom-Json -InputObject $text -ErrorAction Stop
    }
  } catch {
    $stream.Dispose()
    return @{ Result = (New-P06Result -Verdict 'RED' -Reason 'lock-holder-unconfirmed' -Detail 'unreadable lock record; manual inspection required' -RunDirectory $RunDirectory -LockEvent 'lock-holder-unconfirmed'); Stream = $null }
  }
  $event = 'lock-acquired'
  if ($previous -and $previous.status -eq 'held' -and $previous.holder) {
    $previousPid = [int]$previous.holder.pid
    $previousPath = [string]$previous.holder.path
    $previousStartRaw = $previous.holder.startUtc
    # ConvertFrom-Json may turn the ISO string into a DateTime; normalize both sides
    # to UTC ticks so the comparison is stable either way.
    $previousStartUtc = if ($previousStartRaw -is [datetime]) {
      $previousStartRaw.ToUniversalTime()
    } else {
      ([datetime]::Parse([string]$previousStartRaw, [System.Globalization.CultureInfo]::InvariantCulture, [System.Globalization.DateTimeStyles]::RoundtripKind)).ToUniversalTime()
    }
    $live = Get-Process -Id $previousPid -ErrorAction SilentlyContinue
    $sameHolderAlive = $false
    if ($live) {
      $sameHolderAlive = ($live.StartTime.ToUniversalTime().Ticks -eq $previousStartUtc.Ticks) -and [string]::Equals([string]$live.Path, $previousPath, [System.StringComparison]::OrdinalIgnoreCase)
    }
    if ($sameHolderAlive) {
      # The exclusive handle is free but the record names a live process with the same
      # birth and image. That is not provably stale, so it must not be taken over.
      $stream.Dispose()
      return @{ Result = (New-P06Result -Verdict 'RED' -Reason 'lock-holder-unconfirmed' -Detail ("holder pid={0} alive with the recorded identity; manual confirmation required" -f $previousPid) -RunDirectory $RunDirectory -LockEvent 'lock-holder-unconfirmed'); Stream = $null }
    }
    $event = 'lock-stale-taken-over'
  }
  $record = [ordered]@{
    event = $event
    status = 'held'
    acquiredUtc = (Get-Date).ToUniversalTime().ToString('o')
    holder = (Get-P06SelfIdentity)
    previousHolder = if ($previous -and $previous.holder) { $previous.holder } else { $null }
  }
  Write-P06StreamText -Stream $stream -Text (ConvertTo-Json -InputObject $record -Depth 6)
  return @{ Result = (New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $RunDirectory -LockEvent $event); Stream = $stream; Event = $event; Path = $path }
}

function Exit-P06RunLock {
  param($Lock, [string]$Outcome = 'released', [string]$Verdict = '', [string]$Reason = '')
  if (-not $Lock -or -not $Lock.Stream) { return }
  try {
    $record = [ordered]@{
      event = [string]$Lock.Event
      status = $Outcome
      releasedUtc = (Get-Date).ToUniversalTime().ToString('o')
      holder = (Get-P06SelfIdentity)
      outcome = [ordered]@{ verdict = $Verdict; reason = $Reason }
    }
    Write-P06StreamText -Stream $Lock.Stream -Text (ConvertTo-Json -InputObject $record -Depth 6)
  } finally {
    $Lock.Stream.Dispose()
    # Idempotent: a second release must not touch a disposed handle.
    $Lock.Stream = $null
  }
}

function Invoke-P06RoundTail {
  # The run lifecycle lock covers post-run verification, the persist export and the final
  # verdict, not only the running stack. The tail runs under the handle and the lock is
  # released only after it returns, so a resumer entering in between gets resume-busy
  # instead of a second stack next to a round that is still deciding its verdict.
  param(
    [Parameter(Mandatory)]$Lock,
    [Parameter(Mandatory)][scriptblock]$Tail,
    [string]$RunDirectory = ''
  )
  if (-not $Lock -or -not $Lock.Stream) {
    # No handle means no coverage claim: refuse instead of running the tail unprotected.
    return (New-P06Result -Verdict 'RED' -Reason 'lock-holder-unconfirmed' -Detail 'round tail requires the held run lock' -RunDirectory $RunDirectory)
  }
  $outcome = $null
  try {
    $tailOutput = @(& $Tail)
  } catch {
    Exit-P06RunLock -Lock $Lock -Outcome 'released' -Verdict 'RED' -Reason 'round-tail-error'
    throw
  }
  # The tail's verdict is the last dictionary it emits; its diagnostics stay on stdout.
  $outcome = $tailOutput | Where-Object { $_ -is [System.Collections.IDictionary] } | Select-Object -Last 1
  foreach ($line in @($tailOutput)) {
    if ($line -is [System.Collections.IDictionary]) { continue }
    Write-Output $line
  }
  $verdict = ''
  $reason = ''
  if ($outcome -is [System.Collections.IDictionary]) {
    if ($outcome.Contains('verdict')) { $verdict = [string]$outcome['verdict'] }
    if ($outcome.Contains('reason')) { $reason = [string]$outcome['reason'] }
  }
  Exit-P06RunLock -Lock $Lock -Outcome 'released' -Verdict $verdict -Reason ('round-tail:' + $reason)
  return $outcome
}

function Invoke-P06StartSequence {
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [Parameter(Mandatory)][string]$AllowedRoot,
    [int[]]$Ports = @(),
    [scriptblock[]]$Starters = @(),
    [switch]$Resume
  )
  $resumeLock = $null
  $releaseLock = $true
  $lockEvent = ''
  $finalVerdict = 'RED'
  $finalReason = 'startup-failed'
  try {
    if ($Resume) {
      # The only resume entry. A completed round already owns the window, so it is refused.
      try {
        $full = Resolve-P06RunPath -RunDirectory $RunDirectory -AllowedRoot $AllowedRoot
      } catch {
        $message = $_.Exception.Message
        if ($message -like '*not inside the allowed root*') {
          return (New-P06Result -Verdict 'RED' -Reason 'path-outside-root' -Detail $message)
        }
        if ($message -like '*reparse point inside allowed root*') {
          return (New-P06Result -Verdict 'RED' -Reason 'path-escape' -Detail $message)
        }
        throw
      }
      if (-not (Test-Path -LiteralPath $full -PathType Container)) {
        return (New-P06Result -Verdict 'RED' -Reason 'run-missing' -Detail $full -RunDirectory $full)
      }
      $ownershipPath = Join-Path $full 'ownership.json'
      $markerPath = Join-Path $full 'evidence-marker.txt'
      if (-not (Test-Path -LiteralPath $markerPath -PathType Leaf)) {
        return (New-P06Result -Verdict 'RED' -Reason 'marker-missing' -Detail $markerPath -RunDirectory $full)
      }
      # Directory plus marker is not ownership. The resumer has to take the run-level
      # exclusive handle before it repeats any port check or starts anything.
      $entered = Enter-P06RunLock -RunDirectory $full
      $resumeLock = $entered
      $locked = $entered.Result
      if ($locked.Verdict -ne 'PASS') {
        $finalVerdict = $locked.Verdict
        $finalReason = $locked.Reason
        return $locked
      }
      $lockEvent = [string]$locked.LockEvent
      # A round that completes while this resumer waits writes ownership.json. Re-check
      # under the handle so a late resumer cannot start a second set of layers.
      if (Test-Path -LiteralPath $ownershipPath) {
        $finalReason = 'ownership-exists'
        return (New-P06Result -Verdict 'RED' -Reason 'ownership-exists' -Detail $ownershipPath -RunDirectory $full -LockEvent $lockEvent)
      }
      # Resume re-runs the port precheck: the window may have been taken over after it opened.
      $portsFree = Test-P06PortsFree -Ports $Ports -RunDirectory $full
      if ($portsFree.Verdict -ne 'PASS') {
        $portsFree.LockEvent = $lockEvent
        $finalVerdict = $portsFree.Verdict
        $finalReason = $portsFree.Reason
        return $portsFree
      }
      $initialized = New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $full
    } else {
      # The initial start takes the same run lifecycle lock before creating the directory.
      $initialized = Initialize-P06RunDirectory -RunDirectory $RunDirectory -Ports $Ports -AllowedRoot $AllowedRoot -HoldLock
      if ($initialized.Verdict -eq 'PASS') {
        $resumeLock = $initialized.Lock
        $lockEvent = [string]$initialized.LockEvent
      }
    }
    if ($initialized.Verdict -ne 'PASS') {
      $finalVerdict = $initialized.Verdict
      $finalReason = $initialized.Reason
      return $initialized
    }

    $records = New-Object System.Collections.Generic.List[object]
    $index = 0
    foreach ($starter in @($Starters)) {
      $index++
      try {
        $process = & $starter $initialized.RunDirectory
      } catch {
        $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
        $finalReason = 'startup-failed'
        return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $_.Exception.Message -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup -LockEvent $lockEvent)
      }
      $registered = Register-P06StartedProcess -Process $process -Name ("owned-{0}" -f $index)
      if ($registered.Verdict -ne 'PASS') {
        $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
        $finalReason = 'startup-failed'
        return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $registered.Detail -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup -LockEvent $lockEvent)
      }
      $records.Add($registered.Records[0]) | Out-Null
    }
    $saved = Save-P06Ownership -RunDirectory $initialized.RunDirectory -Records @($records.ToArray())
    if ($saved.Verdict -ne 'PASS') {
      $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
      $failed = New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail ("ownership save rejected: {0} {1}" -f $saved.Reason, $saved.Detail) -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup -LockEvent $lockEvent
      $finalReason = 'startup-failed'
      return $failed
    }
    $finalVerdict = 'PASS'
    $finalReason = 'ok'
    # The lock stays held across the round. The caller owns the returned handle and
    # must release it only after this round has recycled its own processes.
    $releaseLock = $false
    return (New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -LockEvent $lockEvent -Lock $resumeLock)
  } finally {
    if ($resumeLock -and $releaseLock) {
      Exit-P06RunLock -Lock $resumeLock -Outcome 'released' -Verdict $finalVerdict -Reason $finalReason
    }
  }
}

if ($MyInvocation.InvocationName -ne '.') {
  Write-Output 'p06_run_resource.ps1 is a library. Dot-source it. It does not start a stack.'
  exit 2
}
