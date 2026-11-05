# Unified P06 native-driver resource-contract suite.
# Exit 0 only when failed = 0 and blocked = 0 and undecided = 0.
param(
  [string]$OutputRoot = '',
  [string]$RepoRoot = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
)
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = [System.IO.Path]::GetFullPath($RepoRoot)
$pwshPath = (Get-Process -Id $PID).Path

$parent = if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
  Join-Path $repo 'tmp/test/p06-contract'
} else {
  $OutputRoot
}
if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
$runRoot = Join-Path $parent ('run-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $runRoot) { throw "refusing to reuse existing output: $runRoot" }
New-Item -ItemType Directory -Path $runRoot | Out-Null

$suites = @(
  [pscustomobject]@{ Id = 'RES'; Script = 'p06_run_resource_test.ps1' },
  [pscustomobject]@{ Id = 'LAUNCH'; Script = 'p06_span_layer_launch_test.ps1' },
  [pscustomobject]@{ Id = 'BIND'; Script = 'p06_evidence_bind_test.ps1' },
  [pscustomobject]@{ Id = 'ROUND'; Script = 'p06_round_verdict_test.ps1' },
  [pscustomobject]@{ Id = 'GATE'; Script = 'p06_launch_gate_test.ps1' }
)

$started = Get-Date
$caseRows = New-Object System.Collections.Generic.List[object]
$suiteRows = New-Object System.Collections.Generic.List[object]
$failed = 0
$blocked = 0
$undecided = 0
$passed = 0

foreach ($suite in $suites) {
  $scriptPath = Join-Path $repo ('test/observability/' + $suite.Script)
  $childRoot = Join-Path $runRoot $suite.Id
  New-Item -ItemType Directory -Path $childRoot | Out-Null
  $output = & $pwshPath -NoProfile -File $scriptPath -OutputRoot $childRoot 2>&1 | Out-String
  $exitCode = $LASTEXITCODE
  [System.IO.File]::WriteAllText((Join-Path $childRoot 'console.log'), $output, [System.Text.UTF8Encoding]::new($false))
  $runDirectory = $null
  if ($output -match 'RUN_DIRECTORY=([^\r\n]+)') { $runDirectory = $Matches[1].Trim() }
  if (-not $runDirectory) {
    $candidate = Get-ChildItem -LiteralPath $childRoot -Directory -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($candidate) { $runDirectory = $candidate.FullName }
  }
  $result = $null
  if ($runDirectory -and (Test-Path -LiteralPath (Join-Path $runDirectory 'direct-result.json'))) {
    $result = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText((Join-Path $runDirectory 'direct-result.json')))
  }
  $suiteFailed = 0
  $suiteBlocked = 0
  $suiteUndecided = 0
  $suitePassed = 0
  if ($result) {
    foreach ($case in @($result.cases)) {
      $status = if ($case.PSObject.Properties.Name -contains 'status') {
        [string]$case.status
      } elseif ($case.ok) {
        'PASS'
      } else {
        'FAIL'
      }
      $caseRows.Add([pscustomobject]@{ suite = $suite.Id; id = [string]$case.id; status = $status; detail = [string]$case.detail }) | Out-Null
      switch ($status) {
        'PASS' { $suitePassed++ }
        'BLOCKED' { $suiteBlocked++ }
        'UNDECIDED' { $suiteUndecided++ }
        default { $suiteFailed++ }
      }
    }
  } else {
    $suiteFailed++
    $caseRows.Add([pscustomobject]@{ suite = $suite.Id; id = ($suite.Id + '-HARNESS'); status = 'FAIL'; detail = 'child suite produced no direct-result.json' }) | Out-Null
  }
  # A child process that reports its own PASS rows but exits non-zero is still red.
  # The exit code is part of the contract; a direct-result.json cannot absorb it.
  if ($exitCode -ne 0) {
    $suiteFailed++
    $caseRows.Add([pscustomobject]@{ suite = $suite.Id; id = ($suite.Id + '-EXIT'); status = 'FAIL'; detail = ("child exited non-zero: exit={0}" -f $exitCode) }) | Out-Null
  }
  $failed += $suiteFailed
  $blocked += $suiteBlocked
  $undecided += $suiteUndecided
  $passed += $suitePassed
  $suiteRows.Add([pscustomobject]@{
    suite = $suite.Id
    script = $suite.Script
    exitCode = [int]$exitCode
    runDirectory = [string]$runDirectory
    passed = $suitePassed
    failed = $suiteFailed
    blocked = $suiteBlocked
    undecided = $suiteUndecided
  }) | Out-Null
  Write-Output ("SUITE {0} exit={1} pass={2} fail={3} blocked={4} undecided={5}" -f $suite.Id, $exitCode, $suitePassed, $suiteFailed, $suiteBlocked, $suiteUndecided)
}

$elapsed = [math]::Round(((Get-Date) - $started).TotalSeconds, 3)
$summary = [pscustomobject]@{
  runDirectory = [string]$runRoot
  elapsedSeconds = $elapsed
  total = $caseRows.Count
  passed = $passed
  failed = $failed
  blocked = $blocked
  undecided = $undecided
  suites = $suiteRows.ToArray()
  cases = $caseRows.ToArray()
}
[System.IO.File]::WriteAllText((Join-Path $runRoot 'suite-result.json'), (ConvertTo-Json -InputObject $summary -Depth 6), [System.Text.UTF8Encoding]::new($false))

Write-Output ("TOTAL={0} PASS={1} FAIL={2} BLOCKED={3} UNDECIDED={4}" -f $caseRows.Count, $passed, $failed, $blocked, $undecided)
Write-Output "RUN_DIRECTORY=$runRoot"
Write-Output "ELAPSED_SECONDS=$elapsed"
if ($failed -gt 0 -or $blocked -gt 0 -or $undecided -gt 0) {
  if ($blocked -gt 0) { Write-Output ("blocked={0}" -f $blocked) }
  exit 1
}
exit 0
