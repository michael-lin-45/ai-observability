# B2 probe driver: the formal span-layer launcher path must run the evidence-binding
# gate itself, and a non-PASS gate verdict must reach this process exit code.
# Usage:
#   pwsh -NoProfile -File test/observability/p06_bind_driver.ps1 -Scenario identity-unbound -OutputRoot <abs dir>
# Exit 0 only when the launch result is PASS; every other verdict exits 1.
param(
  [Parameter(Mandatory)][ValidateSet('identity-unbound', 'adapter-scope-missing')][string]$Scenario,
  [Parameter(Mandatory)][string]$OutputRoot
)

$ErrorActionPreference = 'Stop'
$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
. (Join-Path $repo 'test/observability/p06_span_layer_launch.ps1')

$java = (Get-Command java).Source
$javac = Join-Path (Split-Path -Parent $java) 'javac.exe'
$collector = Join-Path $repo 'observability/otelcol-contrib.exe'
$yaml = Join-Path $repo 'test/observability/fixtures/native-span-layers-collector.yaml'
$proto = 'D:/GitHub/closures/r37-observation-1102-cache/repository/com/google/protobuf/protobuf-java/4.33.2/protobuf-java-4.33.2.jar'
$otlp = 'D:/GitHub/closures/r37-observation-1102-cache/repository/io/opentelemetry/proto/opentelemetry-proto/1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar'
$token = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')

$root = Join-Path $OutputRoot ('driver-' + $Scenario + '-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null
$ledgerRoot = Join-Path $root 'ledgers'
New-Item -ItemType Directory -Path $ledgerRoot | Out-Null
$classes = Join-Path $root 'classes'
New-Item -ItemType Directory -Path $classes | Out-Null
& $javac -encoding UTF-8 -cp ($proto + ';' + $otlp) -d $classes (Join-Path $repo 'test/observability/OtlpTraceTap.java') 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'javac failed for OtlpTraceTap' }
$classPath = $classes + ';' + $proto + ';' + $otlp

$runId = 'driver-' + $Scenario
$sessionId = if ($Scenario -eq 'identity-unbound') { 'foreign-session-001' } else { $runId }
$ledgers = [ordered]@{}
foreach ($name in @('export', 'collector', 'ingest', 'persist')) {
  $path = Join-Path $ledgerRoot ($name + '.jsonl')
  [System.IO.File]::WriteAllText($path, ('{"session.id":"' + $sessionId + '"}' + "`n"), [System.Text.UTF8Encoding]::new($false))
  $ledgers[$name] = $path
}
$scope = if ($Scenario -eq 'adapter-scope-missing') { '' } else { 'bank-intent-adapter' }

$chain = New-Object System.Collections.Generic.List[object]
function Add-Chain($Step, $Function, $Branch, $Result, $Detail, $ExitCode) {
  $script:chain.Add([pscustomobject]@{ step = $Step; function = $Function; branch = $Branch; result = $Result; detail = $Detail; exitCode = $ExitCode }) | Out-Null
}

$startAction = {
  param($Spec)
  Start-Process -FilePath 'pwsh' -PassThru -WindowStyle Hidden -WorkingDirectory $root -ArgumentList @('-NoProfile', '-Command', 'Start-Sleep -Seconds 120')
}

Add-Chain 1 'Invoke-P06SpanLayerLaunch' ('entry (VerifyBinding=$true, scenario=' + $Scenario + ')') 'entered' 'run directory must be created by the launcher, not by the probe' 'undecided'
$launch = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root $runId) -AllowedRoot $root `
  -ExportTapPort 39131 -IngestTapPort 39132 -IngestDownstream 'http://127.0.0.1:9' `
  -CollectorConfig $yaml -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo `
  -IngestToken $token -StartAction $startAction -VerifyBinding -BindAdapterScope $scope `
  -BindExportLedger $ledgers['export'] -BindCollectorLedger $ledgers['collector'] -BindIngestLedger $ledgers['ingest'] -BindPersistLedger $ledgers['persist']

$verdict = [string]$launch.Verdict
$reason = [string]$launch.Reason
$runDirectory = [string]$launch.RunDirectory
$ownershipWritten = if ($runDirectory) { Test-Path -LiteralPath (Join-Path $runDirectory 'ownership.json') } else { $false }
$aliveAfter = 0
foreach ($record in @($launch.Records)) {
  if (Get-Process -Id ([int]$record.Pid) -ErrorAction SilentlyContinue) { $aliveAfter++ }
}

Add-Chain 2 'Invoke-P06SpanLayerLaunch' 'precheck + create window + started layers via StartAction' ('layers=' + @($launch.Records).Count) ('ownershipWritten=' + $ownershipWritten) 'undecided'
Add-Chain 3 'Invoke-P06BindingCheck' 'gate invoked from the formal path (before ownership)' $verdict ($reason + '; ' + [string]$launch.Detail) $verdict
Add-Chain 4 'Invoke-P06OwnedCleanup' 'non-PASS gate recycles every owned process' ([string]$launch.Cleanup.Verdict) ('ownedAliveAfterCleanup=' + $aliveAfter) 'undecided'

$exitCode = if ($verdict -eq 'PASS') { 0 } else { 1 }
Add-Chain 5 'p06_bind_driver.ps1' 'exit code follows the gate verdict' $verdict ('exit=' + $exitCode) $exitCode

$report = [pscustomobject]@{
  scenario = $Scenario
  runDirectory = $runDirectory
  verdict = $verdict
  reason = $reason
  detail = [string]$launch.Detail
  cleanupVerdict = [string]$launch.Cleanup.Verdict
  ownershipWritten = $ownershipWritten
  ownedAliveAfterCleanup = $aliveAfter
  exitCode = $exitCode
  chain = $chain.ToArray()
}
[System.IO.File]::WriteAllText((Join-Path $root 'call-chain.json'), (ConvertTo-Json -InputObject $report -Depth 8), [System.Text.UTF8Encoding]::new($false))
Write-Output ("SCENARIO={0} VERDICT={1} REASON={2} OWNERSHIP={3} OWNED_ALIVE={4} EXIT={5} DIR={6}" -f $Scenario, $verdict, $reason, $ownershipWritten, $aliveAfter, $exitCode, $root)
exit $exitCode
