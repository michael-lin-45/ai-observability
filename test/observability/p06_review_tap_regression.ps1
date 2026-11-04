param(
 [Parameter(Mandatory)][string]$SourceRoot,
 [Parameter(Mandatory)][string]$ClassPath,
 [Parameter(Mandatory)][string]$EvidenceRoot,
 [string]$JavaExe = 'java',
 [string]$JavacExe = 'javac'
)
$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath $EvidenceRoot)) { New-Item -ItemType Directory -Path $EvidenceRoot | Out-Null }
$root = Join-Path $EvidenceRoot ('tap-run-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $root | Out-Null
$classes = Join-Path $root 'classes'
New-Item -ItemType Directory -Path $classes | Out-Null
$cp = $ClassPath
$source = Join-Path $SourceRoot 'test/observability/OtlpTraceTap.java'
& $JavacExe -encoding UTF-8 -cp $cp -d $classes $source (Join-Path $SourceRoot 'test/observability/fixtures/P06TapLedgerFailureRepro.java') > (Join-Path $root 'compile.stdout.txt') 2> (Join-Path $root 'compile.stderr.txt')
$compileExit = $LASTEXITCODE
$runExit = $null
$observed = $null
if ($compileExit -eq 0) {
  & $JavaExe -cp ($classes + ';' + $cp) P06TapLedgerFailureRepro (Join-Path $root 'run') > (Join-Path $root 'run.stdout.json') 2> (Join-Path $root 'run.stderr.txt')
  $runExit = $LASTEXITCODE
  if ($runExit -eq 0) { $observed = [System.IO.File]::ReadAllText((Join-Path $root 'run.stdout.json')) | ConvertFrom-Json }
}
$result = [pscustomobject]@{source=$source; sourceSha256=(Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash; isolatedRoot=$root; compileExit=$compileExit; runExit=$runExit; observed=$observed}
$json = ConvertTo-Json -InputObject $result -Depth 6
[System.IO.File]::WriteAllText((Join-Path $root 'result.json'), $json, [System.Text.UTF8Encoding]::new($false))
Write-Output $json
if ($compileExit -ne 0) { exit $compileExit }
if ($runExit -ne 0) { exit $runExit }
if ($observed.firstStatus -ne 200 -or $observed.appendFailureStatus -ne 503 `
 -or $observed.downstreamRequests -ne 1 -or $observed.ledgerRecords -ne 1 `
 -or $observed.containsSecondSpan) { exit 1 }
exit 0
