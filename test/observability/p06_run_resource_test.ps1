# Direct contract tests for p06_run_resource.ps1.
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$lib = Join-Path $repo 'test/observability/p06_run_resource.ps1'
. $lib

$parent = 'D:/GitHub/closures/r37-closure70-1103-cache/p06-res-1103'
if (-not (Test-Path -LiteralPath $parent)) {
  New-Item -ItemType Directory -Path $parent | Out-Null
}
$root = Join-Path $parent ('direct-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null

$started = Get-Date
$cases = New-Object System.Collections.Generic.List[object]
$fixtures = New-Object System.Collections.Generic.List[object]
$failed = $false

function Add-Case {
  param([string]$Id, [bool]$Ok, [string]$Detail)
  $script:cases.Add([pscustomobject]@{ id = $Id; ok = $Ok; detail = $Detail }) | Out-Null
  if ($Ok) { Write-Output "PASS $Id $Detail" }
  else {
    $script:failed = $true
    Write-Output "FAIL $Id $Detail"
  }
}

function Test-Alive {
  param([int]$ProcessId)
  $null -ne (Get-Process -Id $ProcessId -ErrorAction SilentlyContinue)
}

function Start-Sleeper {
  param([string]$Directory)
  Start-Process -FilePath 'pwsh' -PassThru -WindowStyle Hidden -WorkingDirectory $Directory -ArgumentList @(
    '-NoProfile', '-Command', 'Start-Sleep -Seconds 180'
  )
}

$listenerScript = Join-Path $root 'loopback-listener.ps1'
@(
  'param([Parameter(Mandatory)][string]$ReadyFile)'
  '$listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)'
  '$listener.Start()'
  '$port = ([System.Net.IPEndPoint]$listener.LocalEndpoint).Port'
  '[System.IO.File]::WriteAllText($ReadyFile, [string]$port)'
  'while ($true) { Start-Sleep -Seconds 2 }'
) | Set-Content -LiteralPath $listenerScript -Encoding ascii

$readyFile = Join-Path $root 'listener-port.txt'
$listener = Start-Process -FilePath 'pwsh' -PassThru -WindowStyle Hidden -ArgumentList @(
  '-NoProfile', '-File', $listenerScript, '-ReadyFile', $readyFile
)
$listenerRecord = $null

try {
  $deadline = (Get-Date).AddSeconds(10)
  while (-not (Test-Path -LiteralPath $readyFile) -and (Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 100
  }
  if (-not (Test-Path -LiteralPath $readyFile)) { throw 'listener did not publish a port' }
  $occupiedPort = [int]([System.IO.File]::ReadAllText($readyFile).Trim())
  $seen = $false
  $deadline = (Get-Date).AddSeconds(10)
  while ((Get-Date) -lt $deadline) {
    $owners = @(Get-P06ListenOwners -Port $occupiedPort)
    if ($owners -contains $listener.Id) { $seen = $true; break }
    Start-Sleep -Milliseconds 100
  }
  if (-not $seen) { throw "precondition failed: listener pid $($listener.Id) is not visible on port $occupiedPort" }
  $registeredListener = Register-P06StartedProcess -Process $listener -Name 'fixture-listener'
  if ($registeredListener.Verdict -ne 'PASS') { throw $registeredListener.Detail }
  $listenerRecord = $registeredListener.Records[0]

  # P06-RES-01 existing path, bytes unchanged.
  $dir01 = Join-Path $root 'res01-exists'
  New-Item -ItemType Directory -Path $dir01 | Out-Null
  $keep = Join-Path $dir01 'keep.txt'
  [System.IO.File]::WriteAllText($keep, 'original-bytes')
  $hashBefore = (Get-FileHash -Algorithm SHA256 -LiteralPath $keep).Hash
  $res01 = Initialize-P06RunDirectory -RunDirectory $dir01 -AllowedRoot $root -Ports @()
  $hashAfter = (Get-FileHash -Algorithm SHA256 -LiteralPath $keep).Hash
  $ok01 = $res01.Verdict -eq 'RED' -and $res01.Reason -eq 'path-exists' -and $hashBefore -eq $hashAfter `
    -and -not (Test-Path -LiteralPath (Join-Path $dir01 'evidence-marker.txt')) `
    -and -not (Test-Path -LiteralPath (Join-Path $dir01 'ownership.json'))
  Add-Case -Id 'P06-RES-01' -Ok $ok01 -Detail ("verdict={0} reason={1} hashSame={2}" -f $res01.Verdict, $res01.Reason, ($hashBefore -eq $hashAfter))

  # P06-RES-02 occupied port, directory not created.
  $dir02 = Join-Path $root 'res02-port'
  $res02 = Initialize-P06RunDirectory -RunDirectory $dir02 -AllowedRoot $root -Ports @($occupiedPort)
  $ok02 = $res02.Verdict -eq 'RED' -and $res02.Reason -eq 'port-occupied' `
    -and (@($res02.Owners) -contains $listener.Id) `
    -and (Test-Alive -ProcessId $listener.Id) `
    -and -not (Test-Path -LiteralPath $dir02)
  Add-Case -Id 'P06-RES-02' -Ok $ok02 -Detail ("verdict={0} reason={1} owners={2} alive={3} dirExists={4}" -f $res02.Verdict, $res02.Reason, ($res02.Owners -join ','), (Test-Alive -ProcessId $listener.Id), (Test-Path -LiteralPath $dir02))

  # P06-RES-03 second starter throws after one owned process exists.
  $dir03 = Join-Path $root 'res03-start'
  $res03 = Invoke-P06StartSequence -RunDirectory $dir03 -AllowedRoot $root -Ports @() -Starters @(
    { param($Directory) Start-Sleeper -Directory $Directory },
    { param($Directory) throw 'injected-start-failure' }
  )
  $startedPid = 0
  if (@($res03.Records).Count -gt 0) { $startedPid = [int]$res03.Records[0].Pid }
  $aliveAfter = if ($startedPid -gt 0) { Test-Alive -ProcessId $startedPid } else { $true }
  $ok03 = $res03.Verdict -eq 'RED' -and $res03.Reason -eq 'startup-failed' `
    -and $startedPid -gt 0 -and -not $aliveAfter `
    -and (Test-Path -LiteralPath (Join-Path $dir03 'evidence-marker.txt')) `
    -and -not (Test-Path -LiteralPath (Join-Path $dir03 'ownership.json')) `
    -and (Test-Alive -ProcessId $listener.Id)
  if ($aliveAfter -and $startedPid -gt 0) { $fixtures.Add($res03.Records[0]) | Out-Null }
  Add-Case -Id 'P06-RES-03' -Ok $ok03 -Detail ("verdict={0} reason={1} pid={2} stillAlive={3} detail={4}" -f $res03.Verdict, $res03.Reason, $startedPid, $aliveAfter, $res03.Detail)

  # P06-RES-04 first cleanup error leaves both owned processes running.
  $dir04 = Join-Path $root 'res04-cleanup'
  $res04 = Invoke-P06StartSequence -RunDirectory $dir04 -AllowedRoot $root -Ports @() -Starters @(
    { param($Directory) Start-Sleeper -Directory $Directory },
    { param($Directory) Start-Sleeper -Directory $Directory }
  )
  if ($res04.Verdict -ne 'PASS') { throw "P06-RES-04 setup failed: $($res04.Reason) $($res04.Detail)" }
  foreach ($record in @($res04.Records)) { $fixtures.Add($record) | Out-Null }
  $marker04 = Join-Path $dir04 'evidence-marker.txt'
  $markerHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $marker04).Hash
  $cleanup04 = Invoke-P06OwnedCleanup -Records @($res04.Records) -StopAction {
    param($Live, $Record)
    throw "cleanup-injected:$($Record.Name)"
  }
  $bothAlive = $true
  foreach ($record in @($res04.Records)) {
    if (-not (Test-Alive -ProcessId ([int]$record.Pid))) { $bothAlive = $false }
  }
  $ok04 = $cleanup04.Verdict -eq 'RED' -and $cleanup04.Reason -eq 'cleanup-first-error' `
    -and $cleanup04.Detail -like 'cleanup-injected:*' `
    -and $bothAlive `
    -and ((Get-FileHash -Algorithm SHA256 -LiteralPath $marker04).Hash -eq $markerHash)
  Add-Case -Id 'P06-RES-04' -Ok $ok04 -Detail ("verdict={0} reason={1} bothAlive={2} detail={3}" -f $cleanup04.Verdict, $cleanup04.Reason, $bothAlive, $cleanup04.Detail)

  # P06-RES-05 wrong birth refuses the stop.
  $dir05 = Join-Path $root 'res05-birth'
  $res05 = Invoke-P06StartSequence -RunDirectory $dir05 -AllowedRoot $root -Ports @() -Starters @(
    { param($Directory) Start-Sleeper -Directory $Directory }
  )
  if ($res05.Verdict -ne 'PASS') { throw "P06-RES-05 setup failed: $($res05.Reason) $($res05.Detail)" }
  $real05 = $res05.Records[0]
  $fixtures.Add($real05) | Out-Null
  $fake = [pscustomobject]@{
    Name = $real05.Name
    Pid = $real05.Pid
    Path = $real05.Path
    StartUtc = '1999-01-01T00:00:00.0000000Z'
    Process = $real05.Process
  }
  $cleanup05 = Invoke-P06OwnedCleanup -Records @($fake)
  $ok05 = $cleanup05.Verdict -eq 'RED' -and $cleanup05.Reason -eq 'identity-mismatch' `
    -and (Test-Alive -ProcessId ([int]$real05.Pid))
  Add-Case -Id 'P06-RES-05' -Ok $ok05 -Detail ("verdict={0} reason={1} alive={2}" -f $cleanup05.Verdict, $cleanup05.Reason, (Test-Alive -ProcessId ([int]$real05.Pid)))

  # P06-RES-06 positive: free port, new directory, owned stop, foreign listener remains.
  $hint = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
  $hint.Start()
  $freePort = ([System.Net.IPEndPoint]$hint.LocalEndpoint).Port
  $hint.Stop()
  Start-Sleep -Milliseconds 200
  $dir06 = Join-Path $root 'res06-ok'
  $res06 = Invoke-P06StartSequence -RunDirectory $dir06 -AllowedRoot $root -Ports @($freePort) -Starters @(
    { param($Directory) Start-Sleeper -Directory $Directory }
  )
  $ok06 = $false
  if ($res06.Verdict -eq 'PASS') {
    $owned06 = $res06.Records[0]
    $cleanup06 = Invoke-P06OwnedCleanup -Records @($owned06)
    $marker06 = Test-Path -LiteralPath (Join-Path $dir06 'evidence-marker.txt')
    $ownerFile = Test-Path -LiteralPath (Join-Path $dir06 'ownership.json')
    $ok06 = $cleanup06.Verdict -eq 'PASS' -and $cleanup06.Reason -eq 'ok' `
      -and -not (Test-Alive -ProcessId ([int]$owned06.Pid)) `
      -and $marker06 -and $ownerFile `
      -and (Test-Alive -ProcessId $listener.Id)
    if (Test-Alive -ProcessId ([int]$owned06.Pid)) { $fixtures.Add($owned06) | Out-Null }
    Add-Case -Id 'P06-RES-06' -Ok $ok06 -Detail ("start={0} cleanup={1} sleeperAlive={2} listenerAlive={3}" -f $res06.Reason, $cleanup06.Reason, (Test-Alive -ProcessId ([int]$owned06.Pid)), (Test-Alive -ProcessId $listener.Id))
  } else {
    Add-Case -Id 'P06-RES-06' -Ok $false -Detail ("verdict={0} reason={1} detail={2}" -f $res06.Verdict, $res06.Reason, $res06.Detail)
  }

  # P06-RES-07 static source constraints.
  $source = [System.IO.File]::ReadAllText($lib)
  $stopCount = [regex]::Matches($source, 'Stop-Process').Count
  $near = [regex]::IsMatch($source, 'OwningProcess[\s\S]{0,240}Stop-Process')
  $ok07 = $stopCount -eq 1 `
    -and $source -notmatch 'Remove-Item' `
    -and $source -notmatch 'taskkill' `
    -and $source -notmatch 'Clear-Content' `
    -and -not $near
  Add-Case -Id 'P06-RES-07' -Ok $ok07 -Detail ("stopCount={0} portNearStop={1}" -f $stopCount, $near)

  # P06-RES-08 direct execution does not start a stack.
  $directOut = Join-Path $root 'direct-exec.txt'
  $direct = Start-Process -FilePath 'pwsh' -PassThru -Wait -WindowStyle Hidden `
    -RedirectStandardOutput $directOut -RedirectStandardError (Join-Path $root 'direct-exec.err') `
    -ArgumentList @('-NoProfile', '-File', $lib)
  $directText = [System.IO.File]::ReadAllText($directOut)
  $ok08 = $direct.ExitCode -eq 2 -and $directText -match 'is a library'
  Add-Case -Id 'P06-RES-08' -Ok $ok08 -Detail ("exit={0}" -f $direct.ExitCode)
} catch {
  $script:failed = $true
  Write-Output ("FAIL HARNESS " + $_.Exception.Message)
  $cases.Add([pscustomobject]@{ id = 'HARNESS'; ok = $false; detail = $_.Exception.Message }) | Out-Null
} finally {
  if ($listenerRecord) { $fixtures.Add($listenerRecord) | Out-Null }
  if ($fixtures.Count -gt 0) {
    Invoke-P06OwnedCleanup -Records @($fixtures.ToArray()) | Out-Null
  }
  if ($listener -and -not $listener.HasExited) {
    try { Stop-P06HeldProcess -Process $listener -ExpectedPid ([int]$listener.Id) } catch { }
  }
  $elapsed = [math]::Round(((Get-Date) - $started).TotalSeconds, 3)
  $caseRows = New-Object System.Collections.Generic.List[object]
  for ($index = 0; $index -lt $cases.Count; $index++) {
    $case = $cases[$index]
    $caseRows.Add([pscustomobject]@{ id = [string]$case.id; ok = [bool]$case.ok; detail = [string]$case.detail }) | Out-Null
  }
  $summary = [pscustomobject]@{
    runDirectory = [string]$root
    elapsedSeconds = $elapsed
    failed = [bool]$failed
    cases = $caseRows.ToArray()
  }
  $json = ConvertTo-Json -InputObject $summary -Depth 6
  [System.IO.File]::WriteAllText((Join-Path $root 'direct-result.json'), $json, [System.Text.UTF8Encoding]::new($false))
  Write-Output "RUN_DIRECTORY=$root"
  Write-Output "ELAPSED_SECONDS=$elapsed"
}

if ($failed) { exit 1 }
exit 0
