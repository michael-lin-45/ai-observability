# P06-LAUNCH-11 suite-level gate: a foreign owner on a fixed port must block the run.
param([string]$OutputRoot = '')
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$child = Join-Path $repo 'test/observability/p06_span_layer_launch_test.ps1'
$pwshPath = (Get-Process -Id $PID).Path

$parent = if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
  Join-Path $repo 'tmp/test/p06-gate'
} else {
  $OutputRoot
}
if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
$root = Join-Path $parent ('direct-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null

$started = Get-Date
$cases = New-Object System.Collections.Generic.List[object]
$listener = $null
$failed = $false
$blocked = 0
$undecided = 0

function Add-Case {
  param([string]$Id, [string]$Status, [string]$Detail)
  $script:cases.Add([pscustomobject]@{ id = $Id; status = $Status; detail = $Detail }) | Out-Null
  Write-Output ("{0} {1} {2}" -f $Status, $Id, $Detail)
  if ($Status -eq 'FAIL') { $script:failed = $true }
  elseif ($Status -eq 'BLOCKED') { $script:blocked++ }
  elseif ($Status -eq 'UNDECIDED') { $script:undecided++ }
}

function Invoke-ChildSuite {
  param([string]$ChildRoot)
  $output = & $pwshPath -NoProfile -File $child -OutputRoot $ChildRoot 2>&1 | Out-String
  $exitCode = $LASTEXITCODE
  $runDirectory = $null
  if ($output -match 'RUN_DIRECTORY=([^\r\n]+)') { $runDirectory = $Matches[1].Trim() }
  if (-not $runDirectory) {
    $candidate = Get-ChildItem -LiteralPath $ChildRoot -Directory -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($candidate) { $runDirectory = $candidate.FullName }
  }
  $result = $null
  if ($runDirectory -and (Test-Path -LiteralPath (Join-Path $runDirectory 'direct-result.json'))) {
    $result = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText((Join-Path $runDirectory 'direct-result.json')))
  }
  return [pscustomobject]@{ ExitCode = $exitCode; RunDirectory = $runDirectory; Result = $result; Output = $output }
}

try {
  $green = Invoke-ChildSuite -ChildRoot (Join-Path $root 'child-green')
  $greenOk = $green.ExitCode -eq 0 -and $green.Result -and -not $green.Result.failed -and [int]$green.Result.blocked -eq 0

  # A separate foreign process takes the fixed port after the green run has proved
  # the window was free. It must still be alive after the red run: the launcher may
  # only recycle its own processes.
  $listenerPid = 0
  $listenerExited = $false
  $heldByOther = $false
  $probe = (Get-Process -Id $PID).Path
  $listener = Start-Process -FilePath $probe -PassThru -WindowStyle Hidden -ArgumentList @(
    '-NoProfile', '-Command',
    '$l = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 19319); $l.Start(); Start-Sleep -Seconds 300'
  )
  $deadline = (Get-Date).AddSeconds(10)
  do {
    $ownerPid = @(Get-NetTCPConnection -State Listen -LocalPort 19319 -ErrorAction SilentlyContinue | ForEach-Object { [int]$_.OwningProcess })
    if ($ownerPid -contains [int]$listener.Id) { break }
    if (@($ownerPid).Count -gt 0) { $heldByOther = $true; break }
    $listener.Refresh()
    if ($listener.HasExited) { $listenerExited = $true; break }
    Start-Sleep -Milliseconds 200
  } while ((Get-Date) -lt $deadline)
  if ($heldByOther) {
    Add-Case -Id 'P06-LAUNCH-11' -Status 'BLOCKED' -Detail ("19319 is already held by an unknown process: {0}" -f ($ownerPid -join ','))
  } elseif ($listenerExited -or @($ownerPid) -notcontains [int]$listener.Id) {
    Add-Case -Id 'P06-LAUNCH-11' -Status 'FAIL' -Detail 'the foreign listener process did not take 19319'
  } else {
    $listenerPid = [int]$listener.Id
    $red = Invoke-ChildSuite -ChildRoot (Join-Path $root 'child-red')
    $blockedIds = @()
    if ($red.Result) {
      $blockedIds = @($red.Result.cases | Where-Object { $_.status -eq 'BLOCKED' } | ForEach-Object { [string]$_.id })
    }
    $stackDirs = @()
    if ($red.RunDirectory) {
      $stackDirs = @('stub-ok', 'default-fail') | Where-Object { Test-Path -LiteralPath (Join-Path $red.RunDirectory $_) }
    }
    $listenerAlive = $null -ne (Get-Process -Id $listenerPid -ErrorAction SilentlyContinue)
    $ok11 = $greenOk `
      -and $red.Result `
      -and $red.ExitCode -eq 1 `
      -and [int]$red.Result.blocked -gt 0 `
      -and ($blockedIds -contains 'P06-LAUNCH-06') -and ($blockedIds -contains 'P06-LAUNCH-07') `
      -and $listenerAlive `
      -and $stackDirs.Count -eq 0
    Add-Case -Id 'P06-LAUNCH-11' -Status $(if ($ok11) { 'PASS' } else { 'FAIL' }) -Detail ("greenExit={0} redExit={1} redBlocked={2} blockedIds={3} stackDirs={4} foreignPid={5} foreignAlive={6}" -f $green.ExitCode, $red.ExitCode, $(if ($red.Result) { [int]$red.Result.blocked } else { 'n/a' }), ($blockedIds -join ','), ($stackDirs -join ','), $listenerPid, $listenerAlive)
  }
} catch {
  $script:failed = $true
  Add-Case -Id 'HARNESS' -Status 'FAIL' -Detail $_.Exception.Message
} finally {
  if ($listener -and -not $listener.HasExited) { try { Stop-Process -Id $listener.Id -Force } catch { } }
  $elapsed = [math]::Round(((Get-Date) - $started).TotalSeconds, 3)
  $caseRows = New-Object System.Collections.Generic.List[object]
  for ($index = 0; $index -lt $cases.Count; $index++) {
    $case = $cases[$index]
    $caseRows.Add([pscustomobject]@{ id = [string]$case.id; status = [string]$case.status; detail = [string]$case.detail }) | Out-Null
  }
  $summary = [pscustomobject]@{
    runDirectory = [string]$root
    elapsedSeconds = $elapsed
    failed = [bool]$failed
    blocked = [int]$blocked
    undecided = [int]$undecided
    cases = $caseRows.ToArray()
  }
  $json = ConvertTo-Json -InputObject $summary -Depth 6
  [System.IO.File]::WriteAllText((Join-Path $root 'direct-result.json'), $json, [System.Text.UTF8Encoding]::new($false))
  Write-Output "RUN_DIRECTORY=$root"
  Write-Output "ELAPSED_SECONDS=$elapsed"
}

if ($failed -or $blocked -gt 0 -or $undecided -gt 0) { exit 1 }
exit 0
