$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$scriptPath = Join-Path $PSScriptRoot 'verify-observability.ps1'
$catalogPath = Join-Path $repoRoot 'observability\backend\src\main\resources\observability\metric-catalog-v1.yaml'

if (-not (Test-Path -LiteralPath $scriptPath -PathType Leaf)) {
    throw "Missing verification script: $scriptPath"
}

& $scriptPath -SkipBuild -SkipPrometheus -SkipApi

$temporaryCatalog = Join-Path ([System.IO.Path]::GetTempPath()) (
    'metric-catalog-invalid-{0}.yaml' -f [guid]::NewGuid().ToString('N'))
try {
    $invalid = (Get-Content -LiteralPath $catalogPath -Raw).Replace(
        'metric_count: 95', 'metric_count: 94')
    Set-Content -LiteralPath $temporaryCatalog -Value $invalid -Encoding UTF8

    $failedAsExpected = $false
    try {
        & $scriptPath `
            -SkipBuild `
            -SkipPrometheus `
            -SkipApi `
            -CatalogPath $temporaryCatalog
    } catch {
        $failedAsExpected = $true
    }

    if (-not $failedAsExpected) {
        throw 'Verification accepted a catalog with metric_count drift.'
    }
} finally {
    Remove-Item -LiteralPath $temporaryCatalog -Force -ErrorAction SilentlyContinue
}

$startScript = Join-Path $repoRoot 'observability\scripts\start-observability-stack.ps1'
if (-not (Test-Path -LiteralPath $startScript -PathType Leaf)) {
    throw "Missing stack start script: $startScript"
}
$startScriptText = Get-Content -LiteralPath $startScript -Raw
if ($startScriptText -notmatch 'otel\.exporter\.otlp\.protocol=http/protobuf') {
    throw 'start-observability-stack.ps1 must pin OTLP protocol to http/protobuf for the Java agent.'
}
if ($startScriptText -notmatch 'otel\.exporter\.otlp\.endpoint=http://127\.0\.0\.1:4318') {
    throw 'start-observability-stack.ps1 must export OTLP to collector HTTP 4318, not gRPC 4317.'
}
if ($startScriptText -match 'otel\.exporter\.otlp\.endpoint=http://127\.0\.0\.1:4317') {
    throw 'start-observability-stack.ps1 still points the Java agent HTTP/protobuf exporter at gRPC port 4317.'
}
# Start-Process 会按空格拆 ArgumentList；内嵌引号还会截断 -D 值。
# `--spring.profiles.active=dev` 一旦漏成 Maven CLI token，mvnw 会直接秒退。
if ($startScriptText -match '-Dspring-boot\.run\.arguments=.*--spring\.profiles\.active') {
    throw 'start-observability-stack.ps1 must not pass --spring.profiles.active via -Dspring-boot.run.arguments; Start-Process quoting splits it into an unrecognized Maven option.'
}
if ($startScriptText -notmatch "'SPRING_PROFILES_ACTIVE'\s*=\s*'dev'") {
    throw 'start-observability-stack.ps1 must pin SPRING_PROFILES_ACTIVE=dev via agent env so the RAG diagnostic profile does not depend on Maven CLI quoting.'
}
if ($startScriptText -match '-javaagent:`"\$otelAgent`"') {
    throw 'start-observability-stack.ps1 must not wrap the javaagent path in extra double quotes; the path has no spaces and inner quotes break Start-Process / Maven -D parsing.'
}
# 规则文件新于进程时必须停掉旧 Prometheus 再拉起，不能只 WARN。
if ($startScriptText -match '请 restart -Component prometheus') {
    throw 'start-observability-stack.ps1 must auto-restart Prometheus when recording-rules.yml is newer than the process, not only print a WARN.'
}
if ($startScriptText -notmatch 'Stop-Process') {
    throw 'start-observability-stack.ps1 must Stop-Process the stale Prometheus instance before starting a new one.'
}
if ($startScriptText -notmatch 'StartTime -lt \$rulesMtime') {
    throw 'start-observability-stack.ps1 must compare Prometheus StartTime against recording-rules.yml mtime.'
}
if ($startScriptText -notmatch "OBSERVABILITY_E2E_FORCE_ERROR_TOKEN") {
    throw 'start-observability-stack.ps1 must pass OBSERVABILITY_E2E_FORCE_ERROR_TOKEN so E2E-006 can emit a lifecycle error without hijacking CHAT_BASE_URL.'
}

$restartScript = Join-Path $repoRoot 'observability\scripts\restart-observability-stack.ps1'
if (-not (Test-Path -LiteralPath $restartScript -PathType Leaf)) {
    throw "Missing stack restart script: $restartScript"
}
$restartScriptText = Get-Content -LiteralPath $restartScript -Raw
if ($restartScriptText -match 'AgentApiKey') {
    throw 'restart-observability-stack.ps1 must not accept or forward API keys; model credentials come from config/application-local.yml only.'
}
if ($startScriptText -match 'AgentApiKey|SENSENOVA_API_KEY|Get-AgentApiKeysFromYml|config\\snapshots') {
    throw 'start-observability-stack.ps1 must not read or inject API keys from snapshot files; model credentials come from config/application-local.yml only.'
}
if ($restartScriptText -match '-StartAgent:\$StartAgent') {
    throw 'restart-observability-stack.ps1 must not splat -StartAgent:$StartAgent; Windows PowerShell SwitchParameter cannot bind that string token.'
}

Write-Output 'verify-observability.tests.ps1: PASS'
