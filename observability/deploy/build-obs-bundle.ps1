#Requires -Version 7.0
[CmdletBinding()]
param(
  [switch]$StageOnly,
  [switch]$SkipJavaBuild,
  [string]$ObsJar,
  [string]$OutputRoot,
  [string]$OfflineBinsDirectory,
  [string]$CollectorVersion = '0.156.0',
  [string]$PrometheusVersion = '3.14.0',
  [ValidateSet('arm64','amd64')][string]$Architecture = 'arm64'
)
$ErrorActionPreference = 'Stop'
$obs = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $obs 'backend'
$frontend = Join-Path $obs 'frontend'
$buildJava = -not ($SkipJavaBuild -or $ObsJar)
if (-not $ObsJar) { $ObsJar = Join-Path $backend 'target/observability-backend-0.1.0-SNAPSHOT.jar' }
$ObsJar = [IO.Path]::GetFullPath($ObsJar)
if ($buildJava) {
  Push-Location $backend
  try {
    & ./mvnw.cmd clean package '-DskipTests'
    if ($LASTEXITCODE -ne 0) { throw "Platform clean package failed (exit=$LASTEXITCODE)." }
  } finally { Pop-Location }
}
if (-not (Test-Path -LiteralPath $ObsJar -PathType Leaf)) { throw "Missing platform Fat JAR: $ObsJar" }
$embeddedLibraries = [ordered]@{}
$archive = [IO.Compression.ZipFile]::OpenRead($ObsJar)
try {
  if (-not $archive.GetEntry('BOOT-INF/classes/db/seed-demo-systems.sql') -or
      -not $archive.GetEntry('BOOT-INF/classes/observability/metric-catalog-v1.yaml') -or
      -not ($archive.Entries | Where-Object FullName -Like 'BOOT-INF/lib/*.jar' | Select-Object -First 1)) {
    throw "Platform Fat JAR, demo seed resource or catalog missing: $ObsJar"
  }
  foreach ($entry in ($archive.Entries | Where-Object FullName -Like 'BOOT-INF/lib/*.jar' | Sort-Object FullName)) {
    $stream = $entry.Open()
    try {
      $embeddedLibraries[$entry.FullName] = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($stream)).ToLowerInvariant()
    } finally { $stream.Dispose() }
  }
} finally { $archive.Dispose() }

if (-not $OutputRoot) { $OutputRoot = Join-Path $obs ('.run/bundles/obs-' + [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss-fff')) }
$OutputRoot = [IO.Path]::GetFullPath($OutputRoot)
& python (Join-Path $obs '../scripts/split/contract.py') platform | Out-Null
if ($LASTEXITCODE) { throw 'Platform contract validation failed.' }
$stage = Join-Path $OutputRoot 'stage'
if (Test-Path -LiteralPath $stage) { throw "Refusing to overwrite stage: $stage" }
New-Item -ItemType Directory -Path $stage | Out-Null
foreach ($entry in @('setup-obs.sh','README.md','bin','env','nginx','systemd')) {
  Copy-Item -LiteralPath (Join-Path $PSScriptRoot $entry) -Destination $stage -Recurse
}
$contracts = Join-Path $obs 'docs/contracts'
foreach ($contract in @('openapi-v1.yaml','otlp-resource-conventions.md','events-schema-v1.json','compatibility-matrix.md')) {
  if (-not (Test-Path -LiteralPath (Join-Path $contracts $contract) -PathType Leaf)) {
    throw "Required integration contract missing: $contract"
  }
}
New-Item -ItemType Directory -Path (Join-Path $stage 'docs') | Out-Null
Copy-Item -LiteralPath $contracts -Destination (Join-Path $stage 'docs/contracts') -Recurse
Copy-Item -LiteralPath $ObsJar -Destination (Join-Path $stage 'observability-backend.jar')
foreach ($name in @('otel-collector','prometheus')) {
  New-Item -ItemType Directory -Path (Join-Path $stage $name) | Out-Null
}
Copy-Item -LiteralPath (Join-Path $obs 'otel-collector/config-demo.yaml') -Destination (Join-Path $stage 'otel-collector')
foreach ($name in @('prometheus.yml','recording-rules.yml','alert-rules.yml')) {
  Copy-Item -LiteralPath (Join-Path $obs "prometheus/$name") -Destination (Join-Path $stage 'prometheus')
}

$collectorName = 'otelcol-contrib_{0}_linux_{1}.tar.gz' -f $CollectorVersion,$Architecture
$promName = "prometheus-$PrometheusVersion.linux-$Architecture.tar.gz"
$downloads = @{
  "otel-collector/$collectorName" = "https://github.com/open-telemetry/opentelemetry-collector-releases/releases/download/v$CollectorVersion/$collectorName"
  "prometheus/$promName" = "https://github.com/prometheus/prometheus/releases/download/v$PrometheusVersion/$promName"
}
foreach ($relative in $downloads.Keys) {
  $file = Split-Path -Leaf $relative
  $destination = Join-Path $stage $relative
  if ($OfflineBinsDirectory) {
    Copy-Item -LiteralPath (Join-Path $OfflineBinsDirectory $file) -Destination $destination
  } else {
    Invoke-WebRequest -Uri $downloads[$relative] -OutFile $destination -TimeoutSec 180
  }
  & tar.exe -tzf $destination | Out-Null
  if ($LASTEXITCODE -ne 0) { throw "Invalid runtime archive: $destination" }
}

$npm = (Get-Command npm.cmd -ErrorAction Stop).Source
$oldBase = $env:VITE_BASE
Push-Location $frontend
try {
  if (-not (Test-Path -LiteralPath 'node_modules/.bin/vite.cmd')) {
    & $npm ci --no-audit --no-fund
    if ($LASTEXITCODE -ne 0) { throw "Platform npm ci failed (exit=$LASTEXITCODE)." }
  }
  foreach ($mode in @('standalone','subpath')) {
    $env:VITE_BASE = if ($mode -eq 'standalone') { '/' } else { '/obs/' }
    $dist = Join-Path $stage "obs-ui/$mode"
    & $npm run build -- --outDir $dist
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath (Join-Path $dist 'index.html'))) {
      throw "Platform UI $mode build failed (exit=$LASTEXITCODE)."
    }
  }
} finally {
  $env:VITE_BASE = $oldBase
  Pop-Location
}

# Ensure Linux scripts and units use LF even in a Windows checkout.
Get-ChildItem -LiteralPath $stage -Recurse -File | Where-Object Extension -In '.sh','.service','.conf','.example','.yaml','.yml' | ForEach-Object {
  $unix = [IO.File]::ReadAllText($_.FullName).Replace([string][char]13 + [char]10, [string][char]10)
  [IO.File]::WriteAllText($_.FullName, $unix)
}
$artifacts = [ordered]@{}
foreach ($file in (Get-ChildItem -LiteralPath $stage -Recurse -File | Sort-Object FullName)) {
  $relative = [IO.Path]::GetRelativePath($stage, $file.FullName).Replace('\','/')
  $artifacts[$relative] = [ordered]@{
    path = $relative
    sha256 = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    built = if ($relative -eq 'observability-backend.jar') { $buildJava } else { $relative.StartsWith('obs-ui/') }
  }
}
[ordered]@{
  releaseId = Split-Path -Leaf $OutputRoot
  generatedAt = [DateTime]::UtcNow.ToString('o')
  architecture = $Architecture
  collectorVersion = $CollectorVersion
  prometheusVersion = $PrometheusVersion
  backendBuild = if ($buildJava) { 'mvnw.cmd clean package -DskipTests' } else { 'supplied Fat JAR' }
  embeddedLibraries = $embeddedLibraries
  artifacts = $artifacts
} | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $stage 'stage-manifest.json') -Encoding utf8
$artifacts.Values | ForEach-Object { '{0}  {1}' -f $_.sha256, $_.path } |
  Set-Content -LiteralPath (Join-Path $stage 'SHA256SUMS') -Encoding ascii
Write-Output "Stage: $stage"
if (-not $StageOnly) {
  & tar.exe -czf (Join-Path $OutputRoot 'observability.tar.gz') -C $stage .
  if ($LASTEXITCODE -ne 0) { throw "Platform archive failed (exit=$LASTEXITCODE)." }
}
