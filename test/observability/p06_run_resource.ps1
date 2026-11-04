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
    [object]$Cleanup = $null
  )
  [pscustomobject]@{
    Verdict = $Verdict
    Reason = $Reason
    Detail = $Detail
    RunDirectory = $RunDirectory
    Records = @($Records)
    Owners = @($Owners)
    Cleanup = $Cleanup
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

function Initialize-P06RunDirectory {
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [Parameter(Mandatory)][string]$AllowedRoot,
    [int[]]$Ports = @()
  )
  $full = Resolve-P06RunPath -RunDirectory $RunDirectory -AllowedRoot $AllowedRoot
  foreach ($port in @($Ports)) {
    try {
      $owners = @(Get-P06ListenOwners -Port $port)
    } catch {
      return (New-P06Result -Verdict 'RED' -Reason 'port-check-failed' -Detail $_.Exception.Message -RunDirectory $full)
    }
    if ($owners.Count -gt 0) {
      return (New-P06Result -Verdict 'RED' -Reason 'port-occupied' -Detail "port $port" -RunDirectory $full -Owners $owners)
    }
  }
  if (Test-Path -LiteralPath $full) {
    return (New-P06Result -Verdict 'RED' -Reason 'path-exists' -Detail $full -RunDirectory $full)
  }
  $parent = [System.IO.Path]::GetDirectoryName($full)
  if (-not (Test-Path -LiteralPath $parent -PathType Container)) {
    return (New-P06Result -Verdict 'RED' -Reason 'parent-missing' -Detail $parent -RunDirectory $full)
  }
  try {
    $created = New-Item -ItemType Directory -Path $full -ErrorAction Stop
  } catch {
    return (New-P06Result -Verdict 'RED' -Reason 'path-exists' -Detail $_.Exception.Message -RunDirectory $full)
  }
  $marker = Join-Path $created.FullName 'evidence-marker.txt'
  [System.IO.File]::WriteAllText($marker, "created`n", [System.Text.UTF8Encoding]::new($false))
  return (New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $created.FullName)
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
    [Parameter(Mandatory)][object[]]$Records
  )
  $items = @($Records | ForEach-Object {
    [ordered]@{ name = $_.Name; pid = $_.Pid; path = $_.Path; startUtc = $_.StartUtc }
  })
  $json = ConvertTo-Json -InputObject @($items) -Depth 4 -AsArray
  $path = Join-Path $RunDirectory 'ownership.json'
  $stream = [System.IO.File]::Open($path, [System.IO.FileMode]::CreateNew, [System.IO.FileAccess]::Write)
  $writer = New-Object System.IO.StreamWriter($stream, [System.Text.UTF8Encoding]::new($false))
  try {
    $writer.Write($json)
  } finally {
    $writer.Dispose()
  }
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

function Invoke-P06StartSequence {
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [Parameter(Mandatory)][string]$AllowedRoot,
    [int[]]$Ports = @(),
    [scriptblock[]]$Starters = @()
  )
  $initialized = Initialize-P06RunDirectory -RunDirectory $RunDirectory -Ports $Ports -AllowedRoot $AllowedRoot
  if ($initialized.Verdict -ne 'PASS') { return $initialized }
  $records = New-Object System.Collections.Generic.List[object]
  $index = 0
  foreach ($starter in @($Starters)) {
    $index++
    try {
      $process = & $starter $initialized.RunDirectory
    } catch {
      $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
      return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $_.Exception.Message -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup)
    }
    $registered = Register-P06StartedProcess -Process $process -Name ("owned-{0}" -f $index)
    if ($registered.Verdict -ne 'PASS') {
      $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
      return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $registered.Detail -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup)
    }
    $records.Add($registered.Records[0]) | Out-Null
  }
  try {
    Save-P06Ownership -RunDirectory $initialized.RunDirectory -Records @($records.ToArray())
  } catch {
    $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
    return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $_.Exception.Message -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup)
  }
  return (New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()))
}

if ($MyInvocation.InvocationName -ne '.') {
  Write-Output 'p06_run_resource.ps1 is a library. Dot-source it. It does not start a stack.'
  exit 2
}
