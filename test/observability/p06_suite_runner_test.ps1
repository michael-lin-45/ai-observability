# Negative control for run_p06_contract_suite.ps1: a child suite that writes its own
# all-PASS direct-result.json but exits non-zero must still make the suite return non-zero.
param([string]$OutputRoot = '')
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$suite = Join-Path $repo 'test/observability/run_p06_contract_suite.ps1'
$pwshPath = (Get-Process -Id $PID).Path
$parent = if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
  Join-Path $repo 'tmp/test/p06-suite-runner'
} else {
  $OutputRoot
}
if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
$root = Join-Path $parent ('direct-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null

$started = Get-Date
$suiteScripts = @(
  'p06_run_resource_test.ps1', 'p06_span_layer_launch_test.ps1', 'p06_evidence_bind_test.ps1',
  'p06_round_verdict_test.ps1', 'p06_launch_gate_test.ps1'
)

function New-FixtureRepo {
  param([string]$Directory, [string]$NonZeroScript)
  $fixtureRoot = Join-Path $Directory 'test/observability'
  New-Item -ItemType Directory -Path $fixtureRoot -Force | Out-Null
  foreach ($name in $suiteScripts) {
    $exitCode = if ($name -eq $NonZeroScript) { 7 } else { 0 }
    $content = @(
      'param([string]$OutputRoot = '''')'
      '$ErrorActionPreference = ''Stop'''
      '$run = Join-Path $OutputRoot (''direct-'' + [System.IO.Path]::GetFileNameWithoutExtension($PSCommandPath))'
      'New-Item -ItemType Directory -Path $run -Force | Out-Null'
      '$summary = [pscustomobject]@{ runDirectory = $run; failed = $false; blocked = 0; undecided = 0; cases = @([pscustomobject]@{ id = ''FIXTURE-1''; status = ''PASS''; detail = ''green stub'' }) }'
      '$json = ConvertTo-Json -InputObject $summary -Depth 6'
      '[System.IO.File]::WriteAllText((Join-Path $run ''direct-result.json''), $json, [System.Text.UTF8Encoding]::new($false))'
      'Write-Output "RUN_DIRECTORY=$run"'
      ('exit ' + $exitCode)
    )
    [System.IO.File]::WriteAllText((Join-Path $fixtureRoot $name), ($content -join "`r`n"), [System.Text.UTF8Encoding]::new($false))
  }
  return $fixtureRoot
}

$cases = New-Object System.Collections.Generic.List[object]
$failed = $false
function Add-Case {
  param([string]$Id, [bool]$Ok, [string]$Detail)
  $script:cases.Add([pscustomobject]@{ id = $Id; status = $(if ($Ok) { 'PASS' } else { 'FAIL' }); detail = $Detail }) | Out-Null
  Write-Output ("{0} {1} {2}" -f $(if ($Ok) { 'PASS' } else { 'FAIL' }), $Id, $Detail)
  if (-not $Ok) { $script:failed = $true }
}

# Green control: all fixture suites exit 0 and report all-PASS.
$greenRepo = Join-Path $root 'fake-repo-green'
New-FixtureRepo -Directory $greenRepo -NonZeroScript '' | Out-Null
$greenOut = Join-Path $root 'suite-green'
$greenOutput = & $pwshPath -NoProfile -File $suite -OutputRoot $greenOut -RepoRoot $greenRepo 2>&1 | Out-String
$greenExit = $LASTEXITCODE
$greenRun = if ($greenOutput -match 'RUN_DIRECTORY=([^\r\n]+)') { $Matches[1].Trim() } else { throw "green suite produced no RUN_DIRECTORY: $greenOutput" }
$greenResult = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText((Join-Path $greenRun 'suite-result.json')))
Add-Case -Id 'P06-SUITE-01' -Ok ($greenExit -eq 0 -and [int]$greenResult.failed -eq 0) -Detail ("greenExit={0} failed={1}" -f $greenExit, $greenResult.failed)

# Negative control: one child exits 7 while claiming all-PASS.
$redRepo = Join-Path $root 'fake-repo-red'
New-FixtureRepo -Directory $redRepo -NonZeroScript 'p06_span_layer_launch_test.ps1' | Out-Null
$redOut = Join-Path $root 'suite-red'
$redOutput = & $pwshPath -NoProfile -File $suite -OutputRoot $redOut -RepoRoot $redRepo 2>&1 | Out-String
$redExit = $LASTEXITCODE
$redRun = if ($redOutput -match 'RUN_DIRECTORY=([^\r\n]+)') { $Matches[1].Trim() } else { throw "red suite produced no RUN_DIRECTORY: $redOutput" }
$redResult = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText((Join-Path $redRun 'suite-result.json')))
$exitRows = @($redResult.cases | Where-Object { $_.id -eq 'LAUNCH-EXIT' -and $_.status -eq 'FAIL' })
Add-Case -Id 'P06-SUITE-02' -Ok ($redExit -ne 0 -and [int]$redResult.failed -ge 1 -and $exitRows.Count -eq 1) -Detail ("redExit={0} failed={1} exitRows={2}" -f $redExit, $redResult.failed, $exitRows.Count)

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
