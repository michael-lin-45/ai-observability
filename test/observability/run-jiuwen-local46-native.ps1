#Requires -Version 7.0
param([switch]$MetricsOnly, [switch]$CompactionOnly)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
Push-Location $repo
try {
  if ($MetricsOnly -and $CompactionOnly) { throw 'Select one evidence mode per serial browser run.' }
  $state = Get-Content tmp/test/jiuwen-task6/manual-current.json -Raw | ConvertFrom-Json
  if ($state.phase -ne 'READY' -or $state.captureContext -ne $true -or $state.captureMetrics -ne $true) {
    throw 'This combined native matrix requires the owned READY normal stack with CaptureContext and CaptureMetrics.'
  }
  if ($state.scenario -ne 'normal') { throw 'The read-only tool matrix requires the normal fixture scenario.' }
  & pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
  if ($LASTEXITCODE -ne 0) { throw 'Owned stack identity failed.' }
  . (Join-Path $PSScriptRoot '../../scripts/observability/ManualAccounts.ps1')
  $account = Read-ManualAccounts |
    Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1
  $parts = $account.Trim() -split '\s+'
  if ($parts.Count -ne 3) { throw 'Shared credential store is not ready; no credentials printed.' }
  $env:OBS_E2E_ADMIN_USERNAME = $parts[0]
  $env:OBS_E2E_ADMIN_PASSWORD = $parts[2]
  $env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'false'
  $env:OBS_UI_BASE_URL = $state.observabilityUi
  $env:JIUWEN_NATIVE_UI_URL = $state.swarmUi
  $env:JIUWEN_LOCAL_MODEL_URL = 'http://127.0.0.1:19310/health'
  $env:JIUWEN_ACK_PROXY_URL = 'http://127.0.0.1:19311/evidence'
  $env:JIUWEN_NATIVE_PYTHON = 'D:/GitHub/jiuwenswarm/.venv/Scripts/python.exe'
  $env:JIUWENSWARM_DATA_DIR = Join-Path $state.logDir 'native-workspace'
  $env:JIUWENSWARM_ROOT = $env:JIUWENSWARM_DATA_DIR
  $env:BANK_OBS_OUTBOX_PATH = Join-Path $env:JIUWENSWARM_DATA_DIR 'native-outbox.sqlite3'
  $env:JIUWEN_CAPTURE_CONTEXT = 'true'
  $env:SPRING_DATASOURCE_URL = 'jdbc:h2:file:' + $repo.Replace('\','/') + '/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
  $env:JIUWEN_NATIVE_H2_JAR = (Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' |
    Sort-Object FullName -Descending | Select-Object -First 1).FullName
  $run = Join-Path $state.logDir ('local46-native-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
  New-Item -ItemType Directory -Path $run | Out-Null
  $env:JIUWEN_NATIVE_EVIDENCE_DIR = $run
  if ($CompactionOnly) {
    & npx.cmd playwright test test/observability/e2e-jiuwen-native-compaction.spec.mjs --workers=1 --reporter=line --output (Join-Path $run 'compaction')
    if ($LASTEXITCODE -ne 0) { throw 'Actual original-UI context-engine compaction failed; source events retained.' }
    Write-Host ('LOCAL46_COMPACTION_EVIDENCE=' + $run)
    return
  }
  if ($MetricsOnly) {
    $env:JIUWEN_RAW_METRICS_PATH = Join-Path $state.logDir 'native-metrics.jsonl'
    # 10-22 token 收口：统一从权威来源读取，缺失即失败（不再读旧文件/回退环境）
. (Join-Path $repo 'scripts\observability\Resolve-IngestToken.ps1')
$env:OBS_E2E_INGEST_TOKEN = Resolve-IngestToken -RepoRoot $repo
    & npx.cmd playwright test test/observability/e2e-jiuwen-native-metric-dual-run.spec.mjs --workers=1 --reporter=line --output (Join-Path $run 'metrics')
    if ($LASTEXITCODE -ne 0) { throw 'Actual native metric source/fact/query reconciliation failed.' }
    Write-Host ('LOCAL46_METRICS_EVIDENCE=' + $run)
    return
  }
  & npx.cmd playwright test test/observability/e2e-jiuwen-manual-login.spec.mjs test/observability/e2e-native-jiuwen-reconciliation.spec.mjs test/observability/e2e-jiuwen-local46-native-tools.spec.mjs --workers=1 --reporter=line --output (Join-Path $run 'native')
  if ($LASTEXITCODE -ne 0) { throw 'Combined original UI/context/tool reconciliation failed; raw failures retained.' }
  $reference = Get-ChildItem (Join-Path $run 'native') -Recurse -Filter 'reconciliation-summary.json' | Select-Object -First 1
  if (-not $reference) { throw 'No actual source reconciliation reference; page matrix refused.' }
  $env:JIUWEN_NATIVE_REFERENCE_DIR = $reference.DirectoryName
  & npx.cmd playwright test test/observability/e2e-jiuwen-page-matrix.spec.mjs --workers=1 --reporter=line --output (Join-Path $run 'pages')
  if ($LASTEXITCODE -ne 0) { throw 'Combined five-page/seven-tab matrix failed.' }
  Write-Host ('LOCAL46_NATIVE_EVIDENCE=' + $run)
} finally {
  Remove-Item Env:OBS_E2E_ADMIN_PASSWORD -ErrorAction SilentlyContinue
  Remove-Item Env:OBS_E2E_INGEST_TOKEN -ErrorAction SilentlyContinue
  Pop-Location
}
