#Requires -Version 7.0
param([string]$RetainedClockTrace = '')
$ErrorActionPreference = 'Stop'
if ($RetainedClockTrace -and $RetainedClockTrace -notmatch '^[a-f0-9]{32}$') { throw 'RetainedClockTrace must be a real 32-hex trace ID.' }
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$environmentNames = @('OBS_E2E_ADMIN_USERNAME','OBS_E2E_ADMIN_PASSWORD','OBS_E2E_PREBOOTSTRAP_ADMIN',
  'OBS_UI_BASE_URL','OBS_NATIVE_PLATFORM_URL','OBS_E2E_INGEST_TOKEN','JIUWEN_NATIVE_H2_JAR',
  'SPRING_DATASOURCE_URL','JIUWEN_CLOCK_REGRESSION_TRACE')
$previousEnvironment = @{}
foreach ($name in $environmentNames) {
  $previousEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
Push-Location $repo
try {
  & pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
  if ($LASTEXITCODE -ne 0) { throw 'Owned manual stack must be READY; no services were changed.' }
  $state = Get-Content tmp/test/jiuwen-task6/manual-current.json -Raw | ConvertFrom-Json
  . (Join-Path $PSScriptRoot 'ManualAccounts.ps1')
  $parts = (Read-ManualAccounts | Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1).Trim() -split '\s+'
  if ($parts.Count -ne 3) { throw 'Local admin record unavailable; no credentials printed.' }
  $env:OBS_E2E_ADMIN_USERNAME = $parts[0]
  $env:OBS_E2E_ADMIN_PASSWORD = $parts[2]
  $env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'false'
  $env:OBS_UI_BASE_URL = $state.observabilityUi
  $env:OBS_NATIVE_PLATFORM_URL = $state.backendUrl
  # 10-22 token 收口：统一从权威来源读取，缺失即失败（不再读旧文件/回退环境）
. (Join-Path $repo 'scripts\observability\Resolve-IngestToken.ps1')
$env:OBS_E2E_INGEST_TOKEN = Resolve-IngestToken -RepoRoot $repo
  if ([string]::IsNullOrWhiteSpace($env:OBS_E2E_INGEST_TOKEN) -or $env:OBS_E2E_INGEST_TOKEN.Length -lt 32) { throw 'Local machine token unavailable; no token printed.' }
  $env:JIUWEN_NATIVE_H2_JAR = (Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' | Sort-Object FullName -Descending | Select-Object -First 1).FullName
  $env:SPRING_DATASOURCE_URL = 'jdbc:h2:file:' + $repo.Replace('\','/') + '/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
  $env:JIUWEN_CLOCK_REGRESSION_TRACE = $RetainedClockTrace
  $run = Join-Path $repo ('tmp/test/jiuwen-task6/identity-contract-' + (Get-Date -Format yyyyMMdd-HHmmss))
  $specs = @('test/observability/e2e-jiuwen-identity-native.spec.mjs')
  if ($RetainedClockTrace) { $specs += 'test/observability/e2e-jiuwen-trace-clock-list.spec.mjs' }
  & npx.cmd playwright test @specs --workers=1 --reporter=line --output $run
  if ($LASTEXITCODE -ne 0) { throw "Identity/clock verification failed; preserved evidence: $run" }
  Write-Host "Identity/clock verification evidence: $run"
} finally {
  foreach ($name in $environmentNames) {
    if ($null -eq $previousEnvironment[$name]) {
      Remove-Item -LiteralPath ('Env:' + $name) -ErrorAction SilentlyContinue
    } else {
      [Environment]::SetEnvironmentVariable($name, $previousEnvironment[$name], 'Process')
    }
  }
  Pop-Location
}
