#Requires -Version 7.0
# Reusable acceptance runner. Does not start/stop services or change formal verdicts.
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$state = Get-Content (Join-Path $repoRoot 'tmp/test/jiuwen-task6/manual-current.json') -Raw | ConvertFrom-Json
& pwsh -NoProfile -File (Join-Path $repoRoot 'scripts/observability/restart-jiuwen-manual-stack.ps1') -Action status
if ($LASTEXITCODE -ne 0 -or $state.scenario -ne 'normal' -or $state.captureMetrics -ne $true) {
  throw 'A READY owned normal metrics stack is required.'
}
$browser = Get-ChildItem -LiteralPath $state.logDir -Directory -Filter 'browser-*' |
  Sort-Object Name -Descending | Select-Object -First 1
if (-not $browser) { throw 'Run full native/page/metric/revocation verification first.' }
$revocations = @(Get-ChildItem -LiteralPath (Join-Path $browser.FullName 'revocation') -Recurse -Filter 'native-revocation.json' |
  ForEach-Object { Get-Content -LiteralPath $_.FullName -Raw | ConvertFrom-Json })
if ($revocations.Count -ne 6 -or @($revocations.surface | Sort-Object -Unique).Count -ne 6 -or
    @($revocations | Where-Object { $_.resumedStatus -ne 200 -or $_.requiresExplicitReselection -ne $true }).Count -ne 0) {
  throw 'Current owned browser run must have all six revocation surfaces passing.'
}
$metricFiles = @(Get-ChildItem -LiteralPath (Join-Path $browser.FullName 'metrics/native') -Recurse -Filter 'native-metric-dual-run.json')
if ($metricFiles.Count -ne 1) { throw 'Exactly one current native metric result is required.' }
$metric = Get-Content -LiteralPath $metricFiles[0].FullName -Raw | ConvertFrom-Json
if ($metric.sourceWindowClosedBeforeQuery -ne $true -or $metric.failures.Count -ne 0 -or $metric.verified.Count -lt 1) {
  throw 'The current native metric run must be complete and passing.'
}
Push-Location $repoRoot
try {
  $account = Get-Content (Join-Path $repoRoot 'tmp/test/jiuwen-manual-durable/accounts.local.txt') |
    Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1
  $parts = $account.Trim() -split '\s+'
  if ($parts.Count -ne 3) { throw 'Local credential unavailable; no secret printed.' }
  $env:OBS_E2E_ADMIN_USERNAME = $parts[0]
  $env:OBS_E2E_ADMIN_PASSWORD = $parts[2]
  $env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'false'
  $env:OBS_UI_BASE_URL = $state.observabilityUi
  $env:OBS_T0_BACKEND_LOG = Join-Path $state.logDir 'obs-backend.log'
  $env:OBS_T0_BACKEND_URL = $state.backendUrl
  $env:OBS_E2E_INGEST_TOKEN = (Get-Content (Join-Path $repoRoot 'tmp/test/jiuwen-manual-durable/ingest.local.txt') |
    Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -Last 1).Trim()
  if ($env:OBS_E2E_INGEST_TOKEN -notmatch '^[a-f0-9]{64}$') { throw 'Owned machine credential unavailable.' }
  $env:SPRING_DATASOURCE_URL = 'jdbc:h2:file:' + $repoRoot.Replace('\', '/') + '/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
  $env:JIUWEN_NATIVE_H2_JAR = (Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' |
    Sort-Object FullName -Descending | Select-Object -First 1).FullName
  $output = Join-Path $state.logDir ('t0-admission-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
  & npx.cmd playwright test test/observability/e2e-t0-admission-ledger.spec.mjs --workers=1 --reporter=line --output $output
  if ($LASTEXITCODE -ne 0) { throw 'Formal T0 admission cases failed; do not promote verdicts.' }
} finally {
  Remove-Item Env:OBS_E2E_ADMIN_PASSWORD -ErrorAction SilentlyContinue
  Remove-Item Env:OBS_E2E_INGEST_TOKEN -ErrorAction SilentlyContinue
  Remove-Item Env:OBS_T0_BACKEND_LOG -ErrorAction SilentlyContinue
  Remove-Item Env:OBS_T0_BACKEND_URL -ErrorAction SilentlyContinue
  Pop-Location
}
