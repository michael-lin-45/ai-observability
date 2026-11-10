# Offline controls for the P06 C-round aggregate verdict (p06_round_verdict.ps1).
# Each negative control injects exactly one failure into an otherwise all-PASS result.
param([string]$OutputRoot = '')
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$lib = Join-Path $repo 'test/observability/p06_round_verdict.ps1'
. $lib
. (Join-Path $repo 'test/observability/p06_run_resource.ps1')

$parent = if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
  Join-Path $repo 'tmp/test/p06-round'
} else {
  $OutputRoot
}
if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
$root = Join-Path $parent ('direct-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null

$started = Get-Date
$cases = New-Object System.Collections.Generic.List[object]
$failed = $false

function Add-Case {
  param([string]$Id, [bool]$Ok, [string]$Detail)
  $script:cases.Add([pscustomobject]@{ id = $Id; status = $(if ($Ok) { 'PASS' } else { 'FAIL' }); detail = $Detail }) | Out-Null
  if ($Ok) { Write-Output "PASS $Id $Detail" }
  else {
    $script:failed = $true
    Write-Output "FAIL $Id $Detail"
  }
}

function New-RoundFixture {
  $result = [ordered]@{
    turn = [ordered]@{ status = 200; bodyBytes = 2510 }
    persistExit = 0
    stop = [ordered]@{ verdict = 'PASS'; reason = 'ok'; detail = 'owned processes recycled' }
    portEvidence = @([ordered]@{ port = 18219; allOwned = $true })
    readiness = @([ordered]@{ layer = 'export'; verdict = 'PASS' }, [ordered]@{ layer = 'ingest'; verdict = 'PASS' })
    sourceBind = [ordered]@{ verdict = 'PASS'; reason = 'ok' }
    sourceBindPost = [ordered]@{ verdict = 'PASS'; reason = 'ok' }
    freeze = [ordered]@{ verdict = 'PASS'; reason = 'ok' }
    bind = [ordered]@{ verdict = 'PASS'; reason = 'ok' }
  }
  return $result
}

function Test-Verdict {
  param([string]$Id, $Result, [string]$ExpectedVerdict, [string]$ExpectedReason)
  $verdict = Get-P06RoundVerdict -Result $Result
  $ok = $verdict.Verdict -eq $ExpectedVerdict -and $verdict.Reason -eq $ExpectedReason
  Add-Case -Id $Id -Ok $ok -Detail ("verdict={0} reason={1} detail={2}" -f $verdict.Verdict, $verdict.Reason, $verdict.Detail)
}

# Positive control: every gate PASS must stay PASS.
$positive = New-RoundFixture
Test-Verdict -Id 'P06-ROUND-01' -Result $positive -ExpectedVerdict 'PASS' -ExpectedReason 'ok'

# Negative control 1: HTTP 503 turn, everything else PASS.
$turn = New-RoundFixture
$turn.turn.status = 503
Test-Verdict -Id 'P06-ROUND-02' -Result $turn -ExpectedVerdict 'RED' -ExpectedReason 'turn-failed'

# Negative control 2: persist helper exits non-zero, everything else PASS.
$persist = New-RoundFixture
$persist.persistExit = 1
Test-Verdict -Id 'P06-ROUND-03' -Result $persist -ExpectedVerdict 'RED' -ExpectedReason 'persist-failed'

# Negative control 3: cleanup is RED, everything else PASS.
$cleanup = New-RoundFixture
$cleanup.stop = [ordered]@{ verdict = 'RED'; reason = 'identity-mismatch'; detail = 'birth changed' }
Test-Verdict -Id 'P06-ROUND-04' -Result $cleanup -ExpectedVerdict 'RED' -ExpectedReason 'cleanup-failed'

# Negative control 4: four-layer binding is RED, everything else PASS.
$bind = New-RoundFixture
$bind.bind = [ordered]@{ verdict = 'RED'; reason = 'identity-unbound'; detail = 'layer ids diverge' }
Test-Verdict -Id 'P06-ROUND-05' -Result $bind -ExpectedVerdict 'RED' -ExpectedReason 'identity-unbound'

# Negative control 5: a layer readiness verdict is not PASS.
$ready = New-RoundFixture
$ready.readiness = @([ordered]@{ layer = 'export'; verdict = 'RED' }, [ordered]@{ layer = 'ingest'; verdict = 'PASS' })
Test-Verdict -Id 'P06-ROUND-06' -Result $ready -ExpectedVerdict 'RED' -ExpectedReason 'layer-not-ready'

# Negative control 6: freeze is RED.
$freeze = New-RoundFixture
$freeze.freeze = [ordered]@{ verdict = 'RED'; reason = 'freeze-mismatch'; detail = 'artifact changed' }
Test-Verdict -Id 'P06-ROUND-07' -Result $freeze -ExpectedVerdict 'RED' -ExpectedReason 'freeze-mismatch'

# Negative control 7: execution-input source binding is not verified.
$source = New-RoundFixture
$source.sourceBind = [ordered]@{ verdict = 'RED'; reason = 'source-binding-unverified'; detail = 'classpath digest differs' }
Test-Verdict -Id 'P06-ROUND-08' -Result $source -ExpectedVerdict 'RED' -ExpectedReason 'source-binding-unverified'

# Negative control 8: a port listener is not owned.
$ports = New-RoundFixture
$ports.portEvidence = @([ordered]@{ port = 18219; allOwned = $false })
Test-Verdict -Id 'P06-ROUND-09' -Result $ports -ExpectedVerdict 'RED' -ExpectedReason 'port-not-owned'

# A four-layer UNDECIDED result must not collapse to PASS.
$undecidedBind = New-RoundFixture
$undecidedBind.bind = [ordered]@{ verdict = 'UNDECIDED'; reason = 'missing-layer-input'; detail = 'persist layer absent' }
Test-Verdict -Id 'P06-ROUND-10' -Result $undecidedBind -ExpectedVerdict 'UNDECIDED' -ExpectedReason 'missing-layer-input'

# Negative control 9: an input replaced during the run is caught by the post-run re-check.
$mutated = New-RoundFixture
$mutated.sourceBindPost = [ordered]@{ verdict = 'RED'; reason = 'source-input-mutated'; detail = 'classpath digest differs after run' }
Test-Verdict -Id 'P06-ROUND-11' -Result $mutated -ExpectedVerdict 'RED' -ExpectedReason 'source-input-mutated'

# Negative control 10: without the post-run re-check the round cannot claim PASS.
$noPost = New-RoundFixture
$noPost.Remove('sourceBindPost')
Test-Verdict -Id 'P06-ROUND-12' -Result $noPost -ExpectedVerdict 'UNDECIDED' -ExpectedReason 'source-binding-post-missing'

# P06-ROUND-13 the run lifecycle lock covers post verification and the persist export:
# a resume attempted while the round tail is unfinished must be resume-busy, and the lock
# must already be free once the tail has returned.
$lockRoot = Join-Path $root 'lock-tail'
New-Item -ItemType Directory -Path $lockRoot | Out-Null
$lockRun = Join-Path $lockRoot 'round-run'
$lockInit = Initialize-P06RunDirectory -RunDirectory $lockRun -AllowedRoot $lockRoot -Ports @() -HoldLock
$tailOut = $null
if ($lockInit.Verdict -ne 'PASS') {
  $tailOut = [ordered]@{ duringInit = [ordered]@{ verdict = $lockInit.Verdict; reason = $lockInit.Reason }; duringEnter = [ordered]@{ verdict = 'not-run'; reason = 'not-run' } }
} else {
  $tailOut = Invoke-P06RoundTail -Lock $lockInit.Lock -RunDirectory $lockInit.RunDirectory -Tail {
    $duringInit = Initialize-P06RunDirectory -RunDirectory $lockRun -AllowedRoot $lockRoot -Ports @() -HoldLock
    $duringEnter = Enter-P06RunLock -RunDirectory $lockRun
    [ordered]@{
      verdict = 'PASS'
      reason = 'ok'
      duringInit = [ordered]@{ verdict = $duringInit.Verdict; reason = $duringInit.Reason }
      duringEnter = [ordered]@{ verdict = $duringEnter.Result.Verdict; reason = $duringEnter.Result.Reason }
    }
  }
}
$afterTail = Enter-P06RunLock -RunDirectory $lockRun
$afterVerdict = $afterTail.Result.Verdict
$afterEvent = [string]$afterTail.Result.LockEvent
if ($afterVerdict -eq 'PASS') { Exit-P06RunLock -Lock $afterTail -Outcome 'released' -Verdict 'PASS' -Reason 'test-cleanup' }
$ok13 = $lockInit.Verdict -eq 'PASS' `
  -and $tailOut.duringInit.verdict -eq 'RED' -and $tailOut.duringInit.reason -eq 'resume-busy' `
  -and $tailOut.duringEnter.verdict -eq 'RED' -and $tailOut.duringEnter.reason -eq 'resume-busy' `
  -and $afterVerdict -eq 'PASS' -and $afterEvent -eq 'lock-acquired'
Add-Case -Id 'P06-ROUND-13' -Ok $ok13 -Detail ("init={0} duringInit={1}/{2} duringEnter={3}/{4} afterTail={5}/{6}" -f $lockInit.Verdict, $tailOut.duringInit.verdict, $tailOut.duringInit.reason, $tailOut.duringEnter.verdict, $tailOut.duringEnter.reason, $afterVerdict, $afterEvent)

$elapsed = [math]::Round(((Get-Date) - $started).TotalSeconds, 3)
$summary = [pscustomobject]@{
  runDirectory = [string]$root
  elapsedSeconds = $elapsed
  failed = [bool]$failed
  blocked = 0
  undecided = 0
  cases = $cases.ToArray()
}
[System.IO.File]::WriteAllText((Join-Path $root 'direct-result.json'), (ConvertTo-Json -InputObject $summary -Depth 6), [System.Text.UTF8Encoding]::new($false))
Write-Output "RUN_DIRECTORY=$root"
Write-Output "ELAPSED_SECONDS=$elapsed"
if ($failed) { exit 1 }
exit 0
