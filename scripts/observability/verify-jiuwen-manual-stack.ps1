#Requires -Version 7.0
param([switch]$LoginOnly,
  [ValidateSet('normal', 'failure', 'cancel', 'sample0')][string]$Scenario = 'normal')
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
Push-Location $repoRoot
try {
  $state = Get-Content -Raw (Join-Path $repoRoot 'tmp/test/jiuwen-task6/manual-current.json') | ConvertFrom-Json
  if ($state.phase -ne 'READY') { throw 'Manual stack must be READY before browser verification.' }
  if (-not $LoginOnly -and $state.scenario -ne $Scenario) { throw 'Requested browser scenario must match the running owned stack.' }
  & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'restart-jiuwen-manual-stack.ps1') -Action status
  if ($LASTEXITCODE -ne 0) { throw 'Manual stack identity check failed.' }
  $account = Get-Content (Join-Path $repoRoot 'tmp/test/jiuwen-manual-durable/accounts.local.txt') |
    Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1
  $parts = $account.Trim() -split '\s+'
  if ($parts.Count -ne 3) { throw 'Manual admin credential record is unavailable; no secret was printed.' }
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
  # ★ 2026-10-09 统一观测库：与标准栈共用 observability/backend/data/observability
  $env:SPRING_DATASOURCE_URL = 'jdbc:h2:file:' + ($repoRoot.Replace('\','/')) + '/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
  $env:JIUWEN_NATIVE_H2_JAR = (Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' | Sort-Object FullName -Descending | Select-Object -First 1).FullName
  $env:JIUWEN_NATIVE_EVIDENCE_DIR = Join-Path $state.logDir ('browser-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
  New-Item -ItemType Directory -Path $env:JIUWEN_NATIVE_EVIDENCE_DIR -Force | Out-Null
  $browserOutputDir = $env:JIUWEN_NATIVE_EVIDENCE_DIR
  $env:JIUWEN_NATIVE_SCENARIO = $Scenario
  $specs = @('test/observability/e2e-jiuwen-manual-login.spec.mjs')
  if (-not $LoginOnly) {
    if ($Scenario -eq 'normal') { $specs += 'test/observability/e2e-native-jiuwen-reconciliation.spec.mjs' }
    else {
      $specs = @('test/observability/e2e-native-jiuwen-exceptions.spec.mjs')
      $env:JIUWEN_NATIVE_EVIDENCE_DIR = $state.logDir
      $env:OBS_TASK6_FRESH_DATABASE = 'jiuwen-manual-durable'
    }
  }
  & npx.cmd playwright test @specs --workers=1 --reporter=line --output (Join-Path $browserOutputDir 'playwright')
  if ($LASTEXITCODE -ne 0) { throw 'Manual stack browser verification failed; see the run browser directory.' }
  if (-not $LoginOnly -and $Scenario -eq 'normal') {
    $referenceFile = Get-ChildItem (Join-Path $env:JIUWEN_NATIVE_EVIDENCE_DIR 'playwright') -Recurse -Filter 'reconciliation-summary.json' | Select-Object -First 1
    if (-not $referenceFile) { throw 'Native reconciliation must produce a reference before the page matrix.' }
    $env:JIUWEN_NATIVE_REFERENCE_DIR = $referenceFile.DirectoryName
    & npx.cmd playwright test test/observability/e2e-jiuwen-page-matrix.spec.mjs --workers=1 --reporter=line --output (Join-Path $env:JIUWEN_NATIVE_EVIDENCE_DIR 'matrix')
    if ($LASTEXITCODE -ne 0) { throw 'Page matrix failed; see the run matrix directory.' }
  }
} finally {
  Remove-Item Env:OBS_E2E_ADMIN_PASSWORD -ErrorAction SilentlyContinue
  Pop-Location
}
