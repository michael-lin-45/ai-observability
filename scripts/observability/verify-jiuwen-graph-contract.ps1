#Requires -Version 7.0
param([ValidateSet('seed', 'read-after-restart')][string]$Phase = 'seed', [Parameter(Mandatory)][string]$StatePath)
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$state = Get-Content (Join-Path $repoRoot 'tmp/test/jiuwen-task6/manual-current.json') -Raw | ConvertFrom-Json
& pwsh -NoProfile -File (Join-Path $repoRoot 'scripts/observability/restart-jiuwen-manual-stack.ps1') -Action status
if ($LASTEXITCODE -ne 0) { throw 'Owned stack must be READY.' }
Push-Location $repoRoot
try {
  $parts = ((Get-Content (Join-Path $repoRoot 'tmp/test/jiuwen-manual-durable/accounts.local.txt') |
    Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1).Trim() -split '\s+')
  if ($parts.Count -ne 3) { throw 'Owned credential unavailable; no secret printed.' }
  $env:OBS_E2E_ADMIN_USERNAME = $parts[0]
  $env:OBS_E2E_ADMIN_PASSWORD = $parts[2]
  $env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'false'
  $env:OBS_UI_BASE_URL = $state.observabilityUi
  $env:OBS_E2E_INGEST_TOKEN = (Get-Content (Join-Path $repoRoot 'tmp/test/jiuwen-manual-durable/ingest.local.txt') |
    Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -Last 1).Trim()
  $env:OBS_GRAPH_VERIFY_STATE = [IO.Path]::GetFullPath($StatePath)
  $env:OBS_GRAPH_VERIFY_PHASE = $Phase
  $started = ($state.processes | Where-Object { $_.name -eq 'obs-backend' } | Select-Object -First 1).startUtc
  if (-not $started) { throw 'Backend start identity is required.' }
  $env:OBS_GRAPH_BACKEND_STARTED = ([DateTimeOffset]$started).ToUniversalTime().ToString('o')
  $output = Join-Path $state.logDir ('graph-contract-' + $Phase + '-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
  & npx.cmd playwright test test/observability/e2e-graph-persistence-contract.spec.mjs --workers=1 --reporter=line --output $output
  if ($LASTEXITCODE -ne 0) { throw 'Graph database contract failed; do not sign acceptance.' }
} finally {
  foreach ($name in @('OBS_E2E_ADMIN_PASSWORD','OBS_E2E_INGEST_TOKEN','OBS_GRAPH_VERIFY_STATE','OBS_GRAPH_VERIFY_PHASE','OBS_GRAPH_BACKEND_STARTED')) {
    Remove-Item -LiteralPath ('Env:' + $name) -ErrorAction SilentlyContinue
  }
  Pop-Location
}
