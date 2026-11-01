#Requires -Version 7.0
<#
.SYNOPSIS
  在已运行的Jiuwen手工栈上复跑四条图身份隐私合同，不启停服务或重置账号。
.DESCRIPTION
  使用手工栈共用密码库，凭据只放子进程环境；产物写全新的tmp/test目录。
  会通过机器API写入显式合成验证事实；历史会话和Trace不修改、不删除。
#>
param([string]$OutputDirectory = '')
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
Push-Location $repoRoot
try {
  & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'restart-jiuwen-manual-stack.ps1') -Action status
  if ($LASTEXITCODE -ne 0) { throw 'A READY owned manual stack is required.' }
  $state = Get-Content -Raw -LiteralPath 'tmp/test/jiuwen-task6/manual-current.json' | ConvertFrom-Json
  $testRoot = [IO.Path]::GetFullPath((Join-Path $repoRoot 'tmp/test'))
  if (-not $OutputDirectory) { $OutputDirectory = Join-Path $testRoot ('jiuwen-graph-privacy-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff')) }
  $outputPath = [IO.Path]::GetFullPath($OutputDirectory)
  if (-not $outputPath.StartsWith($testRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw 'Evidence output must stay inside repository tmp/test.' }
  if (Test-Path -LiteralPath $outputPath) { throw 'A fresh evidence directory is required; existing outputs will not be overwritten.' }
  $ancestor = Split-Path $outputPath
  while ($ancestor -and $ancestor.Length -ge $testRoot.Length) {
    if ((Test-Path -LiteralPath $ancestor) -and ((Get-Item -LiteralPath $ancestor -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Evidence output must not traverse a reparse point.' }
    $ancestor = Split-Path $ancestor
  }
  $record = Get-Content -LiteralPath 'tmp/test/jiuwen-manual-durable/accounts.local.txt' |
    Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1
  if (-not $record) { throw 'Manual admin credential record is unavailable; no secret was printed.' }
  $parts = $record.Trim() -split '\s+'
  if ($parts.Count -ne 3) { throw 'Invalid manual credential record; no secret was printed.' }
  # 10-22 token 收口：统一从权威来源读取，缺失即失败（不再读旧文件/回退环境）
  . (Join-Path $repoRoot 'scripts\observability\Resolve-IngestToken.ps1')
  $token = Resolve-IngestToken -RepoRoot $repoRoot
  if ([string]::IsNullOrWhiteSpace($token) -or $token.Length -lt 32) { throw 'Owned machine credential is unavailable; no secret was printed.' }
  $env:OBS_E2E_ADMIN_USERNAME = $parts[0]
  $env:OBS_E2E_ADMIN_PASSWORD = $parts[2]
  $env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'false'
  $env:OBS_E2E_INGEST_TOKEN = $token
  $env:OBS_UI_BASE_URL = $state.observabilityUi
  $env:SPRING_DATASOURCE_URL = 'jdbc:h2:file:' + $repoRoot.Replace('\', '/') + '/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
  $env:JIUWEN_NATIVE_H2_JAR = (Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' |
    Sort-Object FullName -Descending | Select-Object -First 1).FullName
  if (-not $env:JIUWEN_NATIVE_H2_JAR) { throw 'Local H2 runtime is unavailable.' }
  & npx.cmd playwright test test/observability/e2e-jiuwen-sensitive-identifiers.spec.mjs --workers=1 --reporter=line --output $outputPath
  if ($LASTEXITCODE -ne 0) { throw 'Graph privacy browser verification failed; retain the evidence directory.' }
  Write-Host "Graph privacy evidence: $outputPath"
} finally {
  Remove-Item Env:OBS_E2E_ADMIN_PASSWORD -ErrorAction SilentlyContinue
  Remove-Item Env:OBS_E2E_INGEST_TOKEN -ErrorAction SilentlyContinue
  Pop-Location
}