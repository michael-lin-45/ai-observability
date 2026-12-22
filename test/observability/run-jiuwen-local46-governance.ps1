#Requires -Version 7.0
param([string]$NativeReferenceDir, [switch]$NavigationOnly)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
Push-Location $repo
try {
  & pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
  if ($LASTEXITCODE -ne 0) { throw 'Owned stack identity failed.' }
  $state = Get-Content tmp/test/jiuwen-task6/manual-current.json -Raw | ConvertFrom-Json
  if ($state.phase -ne 'READY') { throw 'Owned READY stack required.' }
  . (Join-Path $PSScriptRoot '../../scripts/observability/ManualAccounts.ps1')
  $account = Read-ManualAccounts |
    Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1
  $parts = $account.Trim() -split '\s+'
  if ($parts.Count -ne 3) { throw 'Shared credentials unavailable; no secrets printed.' }
  $env:OBS_E2E_ADMIN_USERNAME = $parts[0]
  $env:OBS_E2E_ADMIN_PASSWORD = $parts[2]
  $env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'false'
  $env:OBS_UI_BASE_URL = $state.observabilityUi
  # 10-22 token 收口：统一从权威来源读取，缺失即失败（不再读旧文件/回退环境）
. (Join-Path $repo 'scripts\observability\Resolve-IngestToken.ps1')
$env:OBS_E2E_INGEST_TOKEN = Resolve-IngestToken -RepoRoot $repo
  $env:SPRING_DATASOURCE_URL = 'jdbc:h2:file:' + $repo.Replace('\','/') + '/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
  $env:JIUWEN_NATIVE_H2_JAR = (Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' |
    Sort-Object FullName -Descending | Select-Object -First 1).FullName
  & java -cp $env:JIUWEN_NATIVE_H2_JAR org.h2.tools.RunScript -url $env:SPRING_DATASOURCE_URL -user sa -script test/observability/fixtures/local46-source-systems.sql
  if ($LASTEXITCODE -ne 0) { throw 'Trace-only fixture registration failed; existing rows not overwritten.' }
  $run = Join-Path $state.logDir ('local46-governance-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
  $specs = @('test/observability/e2e-jiuwen-local46-governance.spec.mjs')
  if ($NavigationOnly -and -not $NativeReferenceDir) { throw 'Navigation-only requires an actual native reference.' }
  if ($NavigationOnly) { $specs = @() }
  if ($NativeReferenceDir) {
    $reference = [IO.Path]::GetFullPath($NativeReferenceDir)
    $owned = [IO.Path]::GetFullPath((Join-Path $repo 'tmp/test/jiuwen-task6'))
    if (-not $reference.StartsWith($owned + [IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)) { throw 'Only owned actual native reference accepted.' }
    $record = Get-Content -LiteralPath (Join-Path $reference 'reconciliation-summary.json') -Raw | ConvertFrom-Json
    if ($record.systemKey -ne 'native-jiuwen' -or $record.producer -ne 'native-jiuwen-e2e' -or -not $record.retryDeduplicated) { throw 'Actual native reference identity mismatch.' }
    $env:JIUWEN_NATIVE_REFERENCE_DIR = $reference
    $specs += 'test/observability/e2e-jiuwen-local46-navigation.spec.mjs'
  }
  & npx.cmd playwright test @specs --workers=1 --reporter=line --output $run
  if ($LASTEXITCODE -ne 0) { throw 'LOCAL46 governance browser contracts failed; raw failures retained.' }
  Write-Host ('LOCAL46_GOVERNANCE_EVIDENCE=' + $run)
} finally {
  Remove-Item Env:OBS_E2E_ADMIN_PASSWORD -ErrorAction SilentlyContinue
  Remove-Item Env:OBS_E2E_INGEST_TOKEN -ErrorAction SilentlyContinue
  Pop-Location
}
