param([string]$RunName = 'task1-http-contract')
$ErrorActionPreference = 'Stop'
$taskRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$taskEvidence = Join-Path $taskRoot 'tmp/test/jiuwen-b1-remediation-20261003'
New-Item -ItemType Directory -Path $taskEvidence -Force | Out-Null
$taskLog = Join-Path $taskEvidence ($RunName + '.log')
$taskPom = Join-Path $taskRoot 'observability/backend/pom.xml'
Push-Location $taskRoot
try {
    # The test starts its own loopback servlet and UUID-isolated H2 database.
    # All credentials are generated inside the JVM; no token or cookie is written as evidence.
    # Native JVM warnings on stderr are evidence, not PowerShell terminating errors.
    $ErrorActionPreference = 'Continue'
    & mvn -f $taskPom '-Dtest=SystemScopeHttpContractTest' "-Dtask1.evidenceRun=$RunName" test *> $taskLog
    $taskExit = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    Get-Content -LiteralPath $taskLog -Tail 18
    Write-Output ('Exit={0}; log={1}' -f $taskExit, $taskLog)
    exit $taskExit
} finally { Pop-Location }
