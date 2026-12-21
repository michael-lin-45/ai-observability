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
    $catalog = [IO.File]::ReadAllText($catalogPath)
    $invalid = [regex]::Replace($catalog, '(?m)^metric_count: 99(?=\r?$)', 'metric_count: 98')
    if ($invalid -ceq $catalog) { throw 'The metric_count mutation did not change the catalog.' }
    [IO.File]::WriteAllText($temporaryCatalog, $invalid)
    foreach ($case in @(
        @{ Args = @{ CatalogPath = $temporaryCatalog }; Error = 'Catalog metric_count must be 99.' }
        @{ Args = @{ OriginalWorkbookPath = $catalogPath }; Error = 'Original V10 workbook hash changed' }
        @{ Args = @{ CorrectedWorkbookPath = $catalogPath }; Error = 'Catalog source_sha256 does not match' }
    )) {
        $inputs = $case.Args
        try {
            & $scriptPath -SkipBuild -SkipPrometheus -SkipApi @inputs
            throw 'Verification accepted a modified input.'
        } catch {
            if (-not $_.Exception.Message.StartsWith($case.Error)) { throw }
        }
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
if (-not $startScriptText.Contains('-Dotel.exporter.otlp.endpoint=http://127.0.0.1:$($stackPorts.Http) ')) {
    throw 'The OTLP HTTP exporter must use the configured collector HTTP port.'
}
. (Join-Path $repoRoot 'observability\scripts\StackPorts.ps1')
$priorOffset = $env:OBS_STACK_PORT_OFFSET
try {
    foreach ($offset in @(0, 125)) {
        $env:OBS_STACK_PORT_OFFSET = [string]$offset
        $ports = Get-StackPorts
        if ($ports.Http -ne (4318 + $offset) -or $ports.Grpc -ne (4317 + $offset)) {
            throw 'Unexpected OTLP HTTP or gRPC port mapping.'
        }
    }
} finally {
    $env:OBS_STACK_PORT_OFFSET = $priorOffset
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
