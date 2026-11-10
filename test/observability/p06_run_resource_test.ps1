# Direct contract tests for p06_run_resource.ps1.
param([string]$OutputRoot = '')
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$lib = Join-Path $repo 'test/observability/p06_run_resource.ps1'
$pwshPath = (Get-Process -Id $PID).Path
. $lib

$parent = if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
  Join-Path $repo 'tmp/test/p06-res'
} else {
  $OutputRoot
}
if (-not (Test-Path -LiteralPath $parent)) {
  New-Item -ItemType Directory -Path $parent | Out-Null
}
$root = Join-Path $parent ('direct-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null

$started = Get-Date
$cases = New-Object System.Collections.Generic.List[object]
$fixtures = New-Object System.Collections.Generic.List[object]
$runLocks = New-Object System.Collections.Generic.List[object]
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
  $deadline = (Get-Date).AddSeconds(45)
  while (-not (Test-Path -LiteralPath $readyFile) -and (Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 100
  }
  if (-not (Test-Path -LiteralPath $readyFile)) { throw 'listener did not publish a port' }
  $occupiedPort = [int]([System.IO.File]::ReadAllText($readyFile).Trim())
  $seen = $false
  $deadline = (Get-Date).AddSeconds(30)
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
  if ($res04.Lock) { $runLocks.Add($res04.Lock) }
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
  if ($res05.Lock) { $runLocks.Add($res05.Lock) }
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
    if ($res06.Lock) { $runLocks.Add($res06.Lock) }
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

  # P06-RES-09 a failed port query is not an empty port.
  $dir09 = Join-Path $root 'res09-query-fail'
  function Get-NetTCPConnection { throw 'injected-port-query-failure' }
  try {
    $res09 = Initialize-P06RunDirectory -RunDirectory $dir09 -AllowedRoot $root -Ports @($occupiedPort)
  } finally {
    Remove-Item Function:\Get-NetTCPConnection -ErrorAction SilentlyContinue
  }
  $recovered09 = @(Get-P06ListenOwners -Port $occupiedPort)
  $green09 = Initialize-P06RunDirectory -RunDirectory (Join-Path $root 'res09-green') -AllowedRoot $root
  $ok09 = $res09.Verdict -eq 'RED' -and $res09.Reason -eq 'port-check-failed' `
    -and -not (Test-Path -LiteralPath $dir09) `
    -and -not (Test-Path -LiteralPath (Join-Path $dir09 'evidence-marker.txt')) `
    -and -not (Test-Path -LiteralPath (Join-Path $dir09 'ownership.json')) `
    -and (Test-Alive -ProcessId $listener.Id) -and ($recovered09 -contains $listener.Id) `
    -and $green09.Verdict -eq 'PASS'
  Add-Case -Id 'P06-RES-09' -Ok $ok09 -Detail ("verdict={0} reason={1} dirExists={2} listenerAlive={3} green={4}" -f $res09.Verdict, $res09.Reason, (Test-Path -LiteralPath $dir09), (Test-Alive -ProcessId $listener.Id), $green09.Verdict)

  # P06-RES-10 a run path outside the allowed root is refused before any write.
  $outside10 = Join-Path $parent ('outside-' + (Split-Path -Leaf $root))
  $res10 = Initialize-P06RunDirectory -RunDirectory (Join-Path $outside10 'run10') -AllowedRoot $root
  $green10 = Initialize-P06RunDirectory -RunDirectory (Join-Path $root 'res10-green') -AllowedRoot $root
  $ok10 = $res10.Verdict -eq 'RED' -and $res10.Reason -eq 'path-outside-root' `
    -and -not (Test-Path -LiteralPath $outside10) -and $green10.Verdict -eq 'PASS'
  Add-Case -Id 'P06-RES-10' -Ok $ok10 -Detail ("verdict={0} reason={1} outsideExists={2} green={3}" -f $res10.Verdict, $res10.Reason, (Test-Path -LiteralPath $outside10), $green10.Verdict)

  # P06-RES-11 a junction inside the root cannot be used to write outside.
  $target11 = Join-Path $parent ('junction-target-' + (Split-Path -Leaf $root))
  New-Item -ItemType Directory -Path $target11 | Out-Null
  $canary11 = Join-Path $target11 'canary.txt'
  [System.IO.File]::WriteAllText($canary11, 'canary-bytes')
  $hash11Before = (Get-FileHash -Algorithm SHA256 -LiteralPath $canary11).Hash
  $count11Before = @(Get-ChildItem -LiteralPath $target11 -File -Force).Count
  $junction11 = Join-Path $root 'res11-junction'
  New-Item -ItemType Junction -Path $junction11 -Target $target11 | Out-Null
  $res11 = Initialize-P06RunDirectory -RunDirectory (Join-Path $junction11 'run11') -AllowedRoot $root
  $hash11After = (Get-FileHash -Algorithm SHA256 -LiteralPath $canary11).Hash
  $count11After = @(Get-ChildItem -LiteralPath $target11 -File -Force).Count
  $green11 = Initialize-P06RunDirectory -RunDirectory (Join-Path $root 'res11-green') -AllowedRoot $root
  $ok11 = $res11.Verdict -eq 'RED' -and $res11.Reason -eq 'path-escape' `
    -and $hash11Before -eq $hash11After -and $count11Before -eq $count11After `
    -and -not (Test-Path -LiteralPath (Join-Path $junction11 'run11')) `
    -and $green11.Verdict -eq 'PASS'
  Add-Case -Id 'P06-RES-11' -Ok $ok11 -Detail ("verdict={0} reason={1} canarySame={2} targetFileCount={3} green={4}" -f $res11.Verdict, $res11.Reason, ($hash11Before -eq $hash11After), $count11After, $green11.Verdict)

  # P06-RES-12 a missing parent is not created in passing.
  $missingParent12 = Join-Path $root 'res12-parent-missing'
  $res12 = Initialize-P06RunDirectory -RunDirectory (Join-Path $missingParent12 'run') -AllowedRoot $root
  $ok12 = $res12.Verdict -eq 'RED' -and $res12.Reason -eq 'parent-missing' `
    -and -not (Test-Path -LiteralPath $missingParent12)
  $green12 = $null
  if ($ok12) {
    New-Item -ItemType Directory -Path $missingParent12 | Out-Null
    $green12 = Initialize-P06RunDirectory -RunDirectory (Join-Path $missingParent12 'run') -AllowedRoot $root
    $ok12 = $green12.Verdict -eq 'PASS'
  }
  Add-Case -Id 'P06-RES-12' -Ok $ok12 -Detail ("verdict={0} reason={1} parentCreatedAfterGreen={2} green={3}" -f $res12.Verdict, $res12.Reason, (Test-Path -LiteralPath $missingParent12), $(if ($green12) { $green12.Verdict } else { 'skipped' }))

  # P06-RES-13 the only resume entry (-Resume) refuses a completed round.
  # Every precondition code below goes through the same public entry, not a helper.
  $dir13 = Join-Path $root 'res13-ownership'
  $init13 = Initialize-P06RunDirectory -RunDirectory $dir13 -AllowedRoot $root
  if ($init13.Verdict -ne 'PASS') { throw "P06-RES-13 setup failed: $($init13.Reason) $($init13.Detail)" }
  $owner13 = Join-Path $dir13 'ownership.json'
  $preText13 = '{"preExisting":true}'
  [System.IO.File]::WriteAllText($owner13, $preText13, [System.Text.UTF8Encoding]::new($false))
  $preHash13 = (Get-FileHash -Algorithm SHA256 -LiteralPath $owner13).Hash
  $marker13 = Join-Path $dir13 'evidence-marker.txt'
  $markerHash13 = (Get-FileHash -Algorithm SHA256 -LiteralPath $marker13).Hash
  $script:probe13 = $null
  $resume13 = $null
  try {
    $resume13 = Invoke-P06StartSequence -RunDirectory $dir13 -AllowedRoot $root -Ports @() -Resume -Starters @(
      { param($Directory) $script:probe13 = Start-Sleeper -Directory $Directory; $script:probe13 }
    )
  } catch {
    $resume13 = New-P06Result -Verdict 'RED' -Reason 'resume-entry-missing' -Detail $_.Exception.Message
  }
  $postHash13 = (Get-FileHash -Algorithm SHA256 -LiteralPath $owner13).Hash
  $postText13 = [System.IO.File]::ReadAllText($owner13)
  $probeAlive13 = $false
  if ($script:probe13) {
    $probeAlive13 = Test-Alive -ProcessId ([int]$script:probe13.Id)
    if ($probeAlive13) { try { Stop-P06HeldProcess -Process $script:probe13 -ExpectedPid ([int]$script:probe13.Id) } catch { } }
  }
  $greenDir13 = Join-Path $root 'res13-green'
  $greenInit13 = Initialize-P06RunDirectory -RunDirectory $greenDir13 -AllowedRoot $root
  $script:probeGreen13 = $null
  $green13 = Invoke-P06StartSequence -RunDirectory $greenDir13 -AllowedRoot $root -Ports @() -Resume -Starters @(
    { param($Directory) $script:probeGreen13 = Start-Sleeper -Directory $Directory; $script:probeGreen13 }
  )
  if ($green13.Lock) { $runLocks.Add($green13.Lock) }
  $cleanup13 = if ($green13.Verdict -eq 'PASS') { Invoke-P06OwnedCleanup -Records @($green13.Records) } else { $null }
  $missingDir13 = Join-Path $root 'res13-missing'
  $missing13 = Invoke-P06StartSequence -RunDirectory $missingDir13 -AllowedRoot $root -Ports @() -Resume -Starters @(
    { param($Directory) throw 'starter must not run when the window is missing' }
  )
  $noMarkerDir13 = Join-Path $root 'res13-nomarker'
  New-Item -ItemType Directory -Path $noMarkerDir13 | Out-Null
  $noMarker13 = Invoke-P06StartSequence -RunDirectory $noMarkerDir13 -AllowedRoot $root -Ports @() -Resume -Starters @(
    { param($Directory) throw 'starter must not run without a marker' }
  )
  $ok13 = $resume13.Verdict -eq 'RED' -and $resume13.Reason -eq 'ownership-exists' `
    -and $preHash13 -eq $postHash13 -and $preText13 -eq $postText13 `
    -and (Get-FileHash -Algorithm SHA256 -LiteralPath $marker13).Hash -eq $markerHash13 `
    -and -not $probeAlive13 -and -not (Test-Path -LiteralPath (Join-Path $dir13 'res13-started.txt')) `
    -and $greenInit13.Verdict -eq 'PASS' -and $green13.Verdict -eq 'PASS' `
    -and (Test-Path -LiteralPath (Join-Path $greenDir13 'ownership.json')) `
    -and $cleanup13.Verdict -eq 'PASS' -and -not (Test-Alive -ProcessId ([int]$script:probeGreen13.Id)) `
    -and $missing13.Verdict -eq 'RED' -and $missing13.Reason -eq 'run-missing' -and -not (Test-Path -LiteralPath $missingDir13) `
    -and $noMarker13.Verdict -eq 'RED' -and $noMarker13.Reason -eq 'marker-missing' `
    -and -not (Test-Path -LiteralPath (Join-Path $noMarkerDir13 'ownership.json'))
  Add-Case -Id 'P06-RES-13' -Ok $ok13 -Detail ("verdict={0} reason={1} hashSame={2} markerSame={3} probeAlive={4} green={5} missing={6}/{7} noMarker={8}/{9}" -f $resume13.Verdict, $resume13.Reason, ($preHash13 -eq $postHash13), ((Get-FileHash -Algorithm SHA256 -LiteralPath $marker13).Hash -eq $markerHash13), $probeAlive13, $green13.Verdict, $missing13.Verdict, $missing13.Reason, $noMarker13.Verdict, $noMarker13.Reason)

  # P06-RES-14 one tampered record stops the whole table.
  $dir14 = Join-Path $root 'res14-multi'
  $res14 = Invoke-P06StartSequence -RunDirectory $dir14 -AllowedRoot $root -Ports @() -Starters @(
    { param($Directory) Start-Sleeper -Directory $Directory },
    { param($Directory) Start-Sleeper -Directory $Directory }
  )
  if ($res14.Verdict -ne 'PASS') { throw "P06-RES-14 setup failed: $($res14.Reason) $($res14.Detail)" }
  if ($res14.Lock) { $runLocks.Add($res14.Lock) }
  $r14a = $res14.Records[0]
  $r14b = $res14.Records[1]
  foreach ($record in @($r14a, $r14b)) { $fixtures.Add($record) | Out-Null }
  $marker14 = Join-Path $dir14 'evidence-marker.txt'
  $owner14 = Join-Path $dir14 'ownership.json'
  $markerHash14 = (Get-FileHash -Algorithm SHA256 -LiteralPath $marker14).Hash
  $ownerHash14 = (Get-FileHash -Algorithm SHA256 -LiteralPath $owner14).Hash
  $tampered14 = [pscustomobject]@{
    Name = $r14b.Name
    Pid = $r14b.Pid
    Path = $r14b.Path
    StartUtc = '1999-01-01T00:00:00.0000000Z'
    Process = $r14b.Process
  }
  $cleanup14 = Invoke-P06OwnedCleanup -Records @($r14a, $tampered14)
  $bothAlive14 = (Test-Alive -ProcessId ([int]$r14a.Pid)) -and (Test-Alive -ProcessId ([int]$r14b.Pid))
  $green14 = Invoke-P06OwnedCleanup -Records @($r14a, $r14b)
  $ok14 = $cleanup14.Verdict -eq 'RED' -and $cleanup14.Reason -eq 'identity-mismatch' `
    -and $bothAlive14 `
    -and ((Get-FileHash -Algorithm SHA256 -LiteralPath $marker14).Hash -eq $markerHash14) `
    -and ((Get-FileHash -Algorithm SHA256 -LiteralPath $owner14).Hash -eq $ownerHash14) `
    -and $green14.Verdict -eq 'PASS' `
    -and -not (Test-Alive -ProcessId ([int]$r14a.Pid)) -and -not (Test-Alive -ProcessId ([int]$r14b.Pid))
  Add-Case -Id 'P06-RES-14' -Ok $ok14 -Detail ("verdict={0} reason={1} bothAlive={2} markerSame={3} ownerSame={4} green={5}" -f $cleanup14.Verdict, $cleanup14.Reason, $bothAlive14, ((Get-FileHash -Algorithm SHA256 -LiteralPath $marker14).Hash -eq $markerHash14), ((Get-FileHash -Algorithm SHA256 -LiteralPath $owner14).Hash -eq $ownerHash14), $green14.Verdict)

  # P06-RES-15 resume is a run-level exclusive window, not "directory + marker".
  $child15Script = Join-Path $root 'res15-resume-child.ps1'
  @(
    'param([string]$Lib,[string]$RunDir,[string]$AllowedRoot,[string]$Out)'
    '. $Lib'
    '$result = Invoke-P06StartSequence -RunDirectory $RunDir -AllowedRoot $AllowedRoot -Ports @() -Resume -Starters @({ param($Directory) throw "exclusive: starter must not run" })'
    '[pscustomobject]@{ verdict = $result.Verdict; reason = $result.Reason; lockEvent = $result.LockEvent } | ConvertTo-Json | Set-Content -LiteralPath $Out -Encoding utf8'
  ) | Set-Content -LiteralPath $child15Script -Encoding ascii
  # 15a: a second resumer is refused while the first holds the exclusive handle.
  $busyDir15 = Join-Path $root 'res15-busy'
  $initBusy15 = Initialize-P06RunDirectory -RunDirectory $busyDir15 -AllowedRoot $root
  if ($initBusy15.Verdict -ne 'PASS') { throw "P06-RES-15 busy setup failed: $($initBusy15.Reason)" }
  $busyLock15 = Get-P06RunLockPath -RunDirectory $busyDir15
  $held15 = [System.IO.File]::Open($busyLock15, [System.IO.FileMode]::OpenOrCreate, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
  $childOut15 = Join-Path $busyDir15 'child-result.json'
  $child15 = Start-Process -FilePath $pwshPath -PassThru -WindowStyle Hidden -ArgumentList @(
    '-NoProfile', '-File', $child15Script, '-Lib', $lib, '-RunDir', $busyDir15, '-AllowedRoot', $root, '-Out', $childOut15
  )
  if (-not $child15.WaitForExit(60000)) { $child15.Kill() }
  $busyResult15 = if (Test-Path -LiteralPath $childOut15) { ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($childOut15)) } else { $null }
  $held15.Dispose()
  # 15b: a dead holder is provably stale, so takeover is allowed and recorded as an event.
  $staleDir15 = Join-Path $root 'res15-stale'
  $initStale15 = Initialize-P06RunDirectory -RunDirectory $staleDir15 -AllowedRoot $root
  if ($initStale15.Verdict -ne 'PASS') { throw "P06-RES-15 stale setup failed: $($initStale15.Reason)" }
  $staleFixture15 = Start-Sleeper -Directory $staleDir15
  $liveStale15 = Get-Process -Id $staleFixture15.Id -ErrorAction Stop
  $staleHolder15 = [ordered]@{
    pid = [int]$liveStale15.Id
    path = [string]$liveStale15.Path
    startUtc = $liveStale15.StartTime.ToUniversalTime().ToString('o')
    commandLine = ''
  }
  Stop-P06HeldProcess -Process $staleFixture15 -ExpectedPid ([int]$staleFixture15.Id)
  $deadline15 = (Get-Date).AddSeconds(10)
  while ((Test-Alive -ProcessId ([int]$liveStale15.Id)) -and (Get-Date) -lt $deadline15) { Start-Sleep -Milliseconds 100 }
  $staleLock15 = Get-P06RunLockPath -RunDirectory $staleDir15
  $staleRecord15 = [ordered]@{
    event = 'lock-acquired'
    status = 'held'
    acquiredUtc = (Get-Date).ToUniversalTime().ToString('o')
    holder = $staleHolder15
  }
  [System.IO.File]::WriteAllText($staleLock15, (ConvertTo-Json -InputObject $staleRecord15 -Depth 5), [System.Text.UTF8Encoding]::new($false))
  $script:probeStale15 = $null
  $stale15 = Invoke-P06StartSequence -RunDirectory $staleDir15 -AllowedRoot $root -Ports @() -Resume -Starters @(
    { param($Directory) $script:probeStale15 = Start-Sleeper -Directory $Directory; $script:probeStale15 }
  )
  $staleCleanup15 = if ($stale15.Verdict -eq 'PASS') { Invoke-P06OwnedCleanup -Records @($stale15.Records) } else { $null }
  if ($stale15.Lock) { Exit-P06RunLock -Lock $stale15.Lock -Outcome 'released' -Verdict 'PASS' -Reason 'res15-recycled' }
  $staleLockAfter15 = if (Test-Path -LiteralPath $staleLock15) { ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($staleLock15)) } else { $null }
  # 15c: a record that names a live process with the same identity is not provably stale.
  $uDir15 = Join-Path $root 'res15-unconfirmed'
  $initU15 = Initialize-P06RunDirectory -RunDirectory $uDir15 -AllowedRoot $root
  if ($initU15.Verdict -ne 'PASS') { throw "P06-RES-15 unconfirmed setup failed: $($initU15.Reason)" }
  $uFixture15 = Start-Sleeper -Directory $uDir15
  $liveU15 = Get-Process -Id $uFixture15.Id -ErrorAction Stop
  $uHolder15 = [ordered]@{
    pid = [int]$liveU15.Id
    path = [string]$liveU15.Path
    startUtc = $liveU15.StartTime.ToUniversalTime().ToString('o')
    commandLine = ''
  }
  $uLock15 = Get-P06RunLockPath -RunDirectory $uDir15
  $uRecord15 = [ordered]@{
    event = 'lock-acquired'
    status = 'held'
    acquiredUtc = (Get-Date).ToUniversalTime().ToString('o')
    holder = $uHolder15
  }
  [System.IO.File]::WriteAllText($uLock15, (ConvertTo-Json -InputObject $uRecord15 -Depth 5), [System.Text.UTF8Encoding]::new($false))
  $uHashBefore15 = (Get-FileHash -Algorithm SHA256 -LiteralPath $uLock15).Hash
  $unconfirmed15 = Invoke-P06StartSequence -RunDirectory $uDir15 -AllowedRoot $root -Ports @() -Resume -Starters @(
    { param($Directory) throw 'unconfirmed: starter must not run' }
  )
  $uHashAfter15 = (Get-FileHash -Algorithm SHA256 -LiteralPath $uLock15).Hash
  $uFixtureAlive15 = Test-Alive -ProcessId ([int]$uFixture15.Id)
  Stop-P06HeldProcess -Process $uFixture15 -ExpectedPid ([int]$uFixture15.Id)
  $ok15 = $busyResult15 -and $busyResult15.reason -eq 'resume-busy' `
    -and -not (Test-Path -LiteralPath (Join-Path $busyDir15 'ownership.json')) `
    -and -not (Test-Path -LiteralPath (Join-Path $busyDir15 'res15-started.txt')) `
    -and $stale15.Verdict -eq 'PASS' -and $stale15.LockEvent -eq 'lock-stale-taken-over' `
    -and (Test-Path -LiteralPath (Join-Path $staleDir15 'ownership.json')) `
    -and $staleLockAfter15.event -eq 'lock-stale-taken-over' -and $staleLockAfter15.status -eq 'released' `
    -and $staleCleanup15.Verdict -eq 'PASS' -and -not (Test-Alive -ProcessId ([int]$script:probeStale15.Id)) `
    -and $unconfirmed15.Verdict -eq 'RED' -and $unconfirmed15.Reason -eq 'lock-holder-unconfirmed' `
    -and -not (Test-Path -LiteralPath (Join-Path $uDir15 'ownership.json')) `
    -and $uFixtureAlive15 -and ($uHashBefore15 -eq $uHashAfter15)
  Add-Case -Id 'P06-RES-15' -Ok $ok15 -Detail ("busy={0}/{1} stale={2}/{3} lock={4}/{5} unconfirmed={6}/{7} ownerFree={8} lockBytesSame={9}" -f $busyResult15.verdict, $busyResult15.reason, $stale15.Verdict, $stale15.LockEvent, $staleLockAfter15.event, $staleLockAfter15.status, $unconfirmed15.Verdict, $unconfirmed15.Reason, (-not (Test-Path -LiteralPath (Join-Path $uDir15 'ownership.json'))), ($uHashBefore15 -eq $uHashAfter15))
  # P06-RES-16 initial start and resume share one run lifecycle lock (same file, same
  # holder semantics), held until this round's own recycle ends.
  $child16Script = Join-Path $root 'res16-resume-child.ps1'
  @(
    'param([string]$Lib,[string]$RunDir,[string]$AllowedRoot,[string]$Out,[string]$Signal)'
    '. $Lib'
    '$result = Invoke-P06StartSequence -RunDirectory $RunDir -AllowedRoot $AllowedRoot -Ports @() -Resume -Starters @()'
    '[pscustomobject]@{ verdict = $result.Verdict; reason = $result.Reason; lockEvent = $result.LockEvent } | ConvertTo-Json | Set-Content -LiteralPath $Out -Encoding utf8'
    '[System.IO.File]::WriteAllText($Signal, "held")'
    'Start-Sleep -Seconds 6'
    'if ($result.Lock) { Exit-P06RunLock -Lock $result.Lock -Outcome "released" -Verdict "PASS" -Reason "res16-child-recycled" }'
  ) | Set-Content -LiteralPath $child16Script -Encoding ascii
  # 16a: initial start holds the lock; another path's Resume must be refused.
  $hold16Dir = Join-Path $root 'res16-initial-holds'
  $hold16 = Invoke-P06StartSequence -RunDirectory $hold16Dir -AllowedRoot $root -Ports @() -Starters @()
  if ($hold16.Verdict -ne 'PASS') { throw "P06-RES-16 initial holder setup failed: $($hold16.Reason)" }
  if ($hold16.Lock) { $runLocks.Add($hold16.Lock) }
  $busy16Out = Join-Path $hold16Dir 'resume-attempt.json'
  $child16a = Start-Process -FilePath $pwshPath -PassThru -WindowStyle Hidden -ArgumentList @(
    '-NoProfile', '-File', $child15Script, '-Lib', $lib, '-RunDir', $hold16Dir, '-AllowedRoot', $root, '-Out', $busy16Out
  )
  if (-not $child16a.WaitForExit(60000)) { $child16a.Kill() }
  $busy16 = if (Test-Path -LiteralPath $busy16Out) { ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($busy16Out)) } else { $null }
  # 16b: resume holds the lock; an initial start on the same run must be refused before
  # creating anything (no directory/marker/ownership side effect).
  $resume16Dir = Join-Path $root 'res16-resume-holds'
  $init16 = Initialize-P06RunDirectory -RunDirectory $resume16Dir -AllowedRoot $root
  if ($init16.Verdict -ne 'PASS') { throw "P06-RES-16 resume setup failed: $($init16.Reason)" }
  $resume16Out = Join-Path $resume16Dir 'resume-result.json'
  $resume16Signal = Join-Path $resume16Dir 'resume-held.signal'
  $child16b = Start-Process -FilePath $pwshPath -PassThru -WindowStyle Hidden -ArgumentList @(
    '-NoProfile', '-File', $child16Script, '-Lib', $lib, '-RunDir', $resume16Dir, '-AllowedRoot', $root, '-Out', $resume16Out, '-Signal', $resume16Signal
  )
  $deadline16 = (Get-Date).AddSeconds(30)
  while (-not (Test-Path -LiteralPath $resume16Signal) -and (Get-Date) -lt $deadline16) { Start-Sleep -Milliseconds 100 }
  $resumeHeld16 = Test-Path -LiteralPath $resume16Signal
  $treeBefore16 = @(Get-ChildItem -LiteralPath $resume16Dir -Recurse -File -Force | Sort-Object FullName | ForEach-Object { $_.FullName + '=' + (Get-FileHash -Algorithm SHA256 -LiteralPath $_.FullName).Hash }) -join "`n"
  $initial16 = Initialize-P06RunDirectory -RunDirectory $resume16Dir -AllowedRoot $root -HoldLock
  $treeAfter16 = @(Get-ChildItem -LiteralPath $resume16Dir -Recurse -File -Force | Sort-Object FullName | ForEach-Object { $_.FullName + '=' + (Get-FileHash -Algorithm SHA256 -LiteralPath $_.FullName).Hash }) -join "`n"
  if (-not $child16b.WaitForExit(60000)) { $child16b.Kill() }
  $resume16Result = if (Test-Path -LiteralPath $resume16Out) { ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($resume16Out)) } else { $null }
  $ok16 = $busy16 -and $busy16.reason -eq 'resume-busy' `
    -and -not (Test-Path -LiteralPath (Join-Path $hold16Dir 'res16-started.txt')) `
    -and $resumeHeld16 -and $resume16Result -and $resume16Result.verdict -eq 'PASS' `
    -and $initial16.Verdict -eq 'RED' -and $initial16.Reason -eq 'resume-busy' `
    -and -not (Test-Path -LiteralPath (Join-Path $resume16Dir 'ownership.json.during-initial')) `
    -and ($treeBefore16 -eq $treeAfter16)
  Add-Case -Id 'P06-RES-16' -Ok $ok16 -Detail ("initialHoldsResume={0}/{1} resumeHeld={2} initialWhileResume={3}/{4} treeSame={5} resume={6}" -f $busy16.verdict, $busy16.reason, $resumeHeld16, $initial16.Verdict, $initial16.Reason, ($treeBefore16 -eq $treeAfter16), $(if ($resume16Result) { $resume16Result.verdict } else { 'missing' }))
} catch {
  $script:failed = $true
  Write-Output ("FAIL HARNESS " + $_.Exception.Message)
  $cases.Add([pscustomobject]@{ id = 'HARNESS'; ok = $false; detail = $_.Exception.Message }) | Out-Null
} finally {
  if ($listenerRecord) { $fixtures.Add($listenerRecord) | Out-Null }
  if ($fixtures.Count -gt 0) {
    Invoke-P06OwnedCleanup -Records @($fixtures.ToArray()) | Out-Null
  }
  foreach ($heldLock in $runLocks) {
    try { Exit-P06RunLock -Lock $heldLock -Outcome 'released' -Verdict 'PASS' -Reason 'res-tests-recycled' } catch { }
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
    blocked = 0
    undecided = 0
    cases = $caseRows.ToArray()
  }
  $json = ConvertTo-Json -InputObject $summary -Depth 6
  [System.IO.File]::WriteAllText((Join-Path $root 'direct-result.json'), $json, [System.Text.UTF8Encoding]::new($false))
  Write-Output "RUN_DIRECTORY=$root"
  Write-Output "ELAPSED_SECONDS=$elapsed"
}

if ($failed) { exit 1 }
exit 0
