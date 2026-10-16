# Test only environment lifecycle; the fake npx never runs business acceptance.
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$variables = @('OBS_E2E_ADMIN_USERNAME','OBS_E2E_ADMIN_PASSWORD','OBS_E2E_PREBOOTSTRAP_ADMIN',
  'OBS_UI_BASE_URL','OBS_NATIVE_PLATFORM_URL','OBS_E2E_INGEST_TOKEN','JIUWEN_NATIVE_H2_JAR',
  'SPRING_DATASOURCE_URL','JIUWEN_CLOCK_REGRESSION_TRACE')
$restore = @{}
foreach ($name in @($variables) + @('PATH','OBS_RUNNER_FAKE_EXIT')) {
  $restore[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
$failures = [System.Collections.Generic.List[string]]::new()
try {
  foreach ($code in @(0,1)) {
    $expected = @{}
    for ($i=0; $i -lt $variables.Count; $i++) {
      $name = $variables[$i]
      $expected[$name] = if ($i % 2 -eq 0) { 'caller-env-sentinel-' + $name } else { $null }
      if ($null -eq $expected[$name]) { Remove-Item -LiteralPath ('Env:' + $name) -ErrorAction SilentlyContinue }
      else { [Environment]::SetEnvironmentVariable($name, $expected[$name], 'Process') }
    }
    $env:PATH = (Join-Path $PSScriptRoot 'fixtures/identity-runner-exit-only') + ';' + $restore['PATH']
    $env:OBS_RUNNER_FAKE_EXIT = [string]$code
    $location = (Get-Location).Path
    $threw = $false
    try { & (Join-Path $repo 'scripts/observability/verify-jiuwen-identity-native.ps1') | Out-Null }
    catch { $threw = $true }
    if ($threw -ne ($code -eq 1)) { $failures.Add('unexpected outcome for fake external exit ' + $code) }
    foreach ($name in $variables) {
      if ([Environment]::GetEnvironmentVariable($name, 'Process') -cne $expected[$name]) {
        $failures.Add('environment not restored after external exit ' + $code + ': ' + $name)
      }
    }
    if ((Get-Location).Path -ne $location) { $failures.Add('working directory not restored') }
  }
} finally {
  foreach ($name in $restore.Keys) {
    if ($null -eq $restore[$name]) { Remove-Item -LiteralPath ('Env:' + $name) -ErrorAction SilentlyContinue }
    else { [Environment]::SetEnvironmentVariable($name, $restore[$name], 'Process') }
  }
}
if ($failures.Count -ne 0) { throw ($failures -join '; ') }
Write-Host '2/2 environment lifecycle scenarios passed; no business acceptance was run by the fake external command.'
