#Requires -Version 7.0
param([string]$JavaRoot = 'D:/GitHub/agent-runtime-java', [int]$Port = 19304, [switch]$ActiveCancellation,
  [switch]$CaptureLogs, [switch]$SampleZero, [switch]$ReliableCrash)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
Push-Location $repo
$ownedJava = $null
$ownedModel = $null
$ownedLogCollector = $null
$ownedAckProxy = $null
function Get-VerifiedIdentity([int]$ProcessId, [string]$ExpectedPath) {
  for ($attempt = 0; $attempt -lt 20; $attempt++) {
    $live = Get-Process -Id $ProcessId -ErrorAction Stop
    $actualPath = $live.Path
    if (-not $actualPath) { $actualPath = (Get-CimInstance Win32_Process -Filter ('ProcessId=' + $ProcessId)).ExecutablePath }
    if ($actualPath) {
      if (-not [string]::Equals($actualPath, $ExpectedPath, [StringComparison]::OrdinalIgnoreCase)) { throw 'Owned executable path mismatch; no process stopped.' }
      return [pscustomobject]@{ pid=$live.Id; path=$actualPath; startUtc=$live.StartTime.ToUniversalTime().ToString('o') }
    }
    Start-Sleep -Milliseconds 100
  }
  throw 'Executable path did not become readable; no empty identity recorded.'
}
function Stop-VerifiedOwned($Entry) {
  if (-not $Entry) { return }
  $live = Get-Process -Id $Entry.pid -ErrorAction SilentlyContinue
  if (-not $live) { return }
  $identity = Get-VerifiedIdentity $Entry.pid $Entry.path
  if ($identity.startUtc -ne $Entry.startUtc) { throw 'Owned process start time changed; cleanup refused.' }
  Stop-Process -Id $Entry.pid
}
function Start-OwnedJava([string]$LogName) {
  $process = Start-Process $java -ArgumentList @('-jar', $jar, '--server.port=19304', '--server.address=127.0.0.1', '--openjiuwen.service.otel.enabled=true') -WorkingDirectory $JavaRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $run ($LogName + '.log')) -RedirectStandardError (Join-Path $run ($LogName + '-error.log'))
  $script:ownedJava = Get-VerifiedIdentity $process.Id $java
  $script:ownedJava | ConvertTo-Json | Set-Content (Join-Path $run ($LogName + '-process.json')) -Encoding utf8
  for ($attempt = 0; $attempt -lt 60; $attempt++) {
    if ($process.HasExited) { throw 'Owned Java Demo exited before ready; inspect local evidence.' }
    try {
      $health = Invoke-RestMethod 'http://127.0.0.1:19304/health' -TimeoutSec 2
      if ($health.agent_loaded) { return }
    } catch { }
    Start-Sleep -Seconds 1
  }
  throw 'Owned Java Demo health did not converge.'
}
try {
  if ($Port -ne 19304) { throw 'This local acceptance runner owns only loopback 19304.' }
  if ($SampleZero -and (-not $CaptureLogs -or $ActiveCancellation)) { throw 'SampleZero requires CaptureLogs and its separate logs matrix.' }
  if ($ReliableCrash -and $SampleZero) { throw 'ReliableCrash must run separately from SampleZero.' }
  if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) { throw 'Java acceptance port occupied; no process was stopped.' }
  & pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
  if ($LASTEXITCODE -ne 0) { throw 'Manual stack identity check failed.' }
  $state = Get-Content tmp/test/jiuwen-task6/manual-current.json -Raw | ConvertFrom-Json
  if ($state.phase -ne 'READY') { throw 'Manual stack must be READY.' }
  $run = Join-Path $repo ('tmp/test/jiuwen-task6/java-original-' + (Get-Date -Format yyyyMMdd-HHmmss))
  New-Item -ItemType Directory -Path $run | Out-Null
  . (Join-Path $PSScriptRoot 'ManualAccounts.ps1')
  $credential = Read-ManualAccounts | Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1
  $parts = $credential.Trim() -split '\s+'
  if ($parts.Count -ne 3) { throw 'Manual credential record unavailable.' }
  $env:OBS_E2E_ADMIN_USERNAME = $parts[0]
  $env:OBS_E2E_ADMIN_PASSWORD = $parts[2]
  $env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'false'
  $env:OBS_UI_BASE_URL = $state.observabilityUi
  $env:JIUWEN_JAVA_URL = 'http://127.0.0.1:19304'
  $env:JIUWEN_JAVA_OUTBOX = Join-Path $run 'java-session-events.db'
  $env:JIUWEN_NATIVE_PYTHON = 'D:/GitHub/jiuwenswarm/.venv/Scripts/python.exe'
  $env:JIUWEN_NATIVE_H2_JAR = (Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' | Sort-Object FullName -Descending | Select-Object -First 1).FullName
  # ★ 2026-10-09 统一观测库：与标准栈共用 observability/backend/data/observability
  $env:SPRING_DATASOURCE_URL = 'jdbc:h2:file:' + $repo.Replace('\','/') + '/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
  $env:OPENJIUWEN_SERVICE_LLM_API_KEY = 'local-model-fixture'
  $env:OPENJIUWEN_SERVICE_LLM_PROVIDER = 'openai'
  $env:OPENJIUWEN_SERVICE_LLM_API_BASE = 'http://127.0.0.1:19310/v1'
  if ($ActiveCancellation) {
    if (Get-NetTCPConnection -LocalPort 19312 -State Listen -ErrorAction SilentlyContinue) { throw 'Controlled model port occupied; no process was stopped.' }
    $fixture = Join-Path $repo 'test/observability/fixtures/native_model_server.py'
    $model = Start-Process $env:JIUWEN_NATIVE_PYTHON -ArgumentList @($fixture, '--port', '19312', '--scenario', 'cancel', '--defer-faults') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $run 'model.log') -RedirectStandardError (Join-Path $run 'model-error.log')
    $ownedModel = Get-VerifiedIdentity $model.Id $env:JIUWEN_NATIVE_PYTHON.Replace('/', '\')
    $ownedModel | ConvertTo-Json | Set-Content (Join-Path $run 'model-process.json') -Encoding utf8
    $env:OPENJIUWEN_SERVICE_LLM_API_BASE = 'http://127.0.0.1:19312/v1'
    $env:JIUWEN_JAVA_CONTROL_URL = 'http://127.0.0.1:19312'
  }
  $env:OPENJIUWEN_SERVICE_LLM_MODEL_NAME = 'native-local-model'
  # 10-22 token 收口：统一从权威来源读取，缺失即失败（不再读旧文件/回退环境）
. (Join-Path $repo 'scripts\observability\Resolve-IngestToken.ps1')
$env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN = Resolve-IngestToken -RepoRoot $repo
  # 端口不硬编码：与 OBS_NATIVE_PLATFORM_URL 同源，统一从 manual-current.json 的 backendUrl 推导
  $env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_ENDPOINT = $state.backendUrl + '/api/v1/sessions/events'
  if ($ReliableCrash) {
    if (Get-NetTCPConnection -LocalPort 19324 -State Listen -ErrorAction SilentlyContinue) { throw 'ACK proxy port occupied; no process stopped.' }
    $env:OBS_NATIVE_PLATFORM_URL = $state.backendUrl
    $proxy = Start-Process $env:JIUWEN_NATIVE_PYTHON -ArgumentList @((Join-Path $repo 'test/observability/fixtures/native_event_ack_proxy.py'), '--port', '19324') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $run 'ack-proxy.log') -RedirectStandardError (Join-Path $run 'ack-proxy-error.log')
    $ownedAckProxy = Get-VerifiedIdentity $proxy.Id $env:JIUWEN_NATIVE_PYTHON.Replace('/', '\')
    $ownedAckProxy | ConvertTo-Json | Set-Content (Join-Path $run 'ack-proxy-process.json') -Encoding utf8
    $env:JIUWEN_JAVA_ACK_PROXY = 'http://127.0.0.1:19324'
    $env:JIUWEN_JAVA_CRASH_STATE = Join-Path $run 'crash-state.json'
    $env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_ENDPOINT = $env:JIUWEN_JAVA_ACK_PROXY + '/api/v1/sessions/events'
  }
  $env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_OUTBOX = $env:JIUWEN_JAVA_OUTBOX
  $env:OTEL_SERVICE_NAME = 'java-jiuwen-e2e'
  $env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://127.0.0.1:19318'
  $env:OTEL_EXPORTER_OTLP_PROTOCOL = 'http'
  $env:OPENJIUWEN_SERVICE_OTEL_LOGS_ENABLED = 'true'
  $env:OPENJIUWEN_SERVICE_OTEL_SAMPLE_RATE = if ($SampleZero) { '0' } else { '1' }
  $env:JIUWEN_JAVA_SAMPLE_ZERO = if ($SampleZero) { 'true' } else { 'false' }
  if ($CaptureLogs) {
    foreach ($logPort in @(19321, 19323)) {
      if (Get-NetTCPConnection -LocalPort $logPort -State Listen -ErrorAction SilentlyContinue) { throw 'Java logs Collector port occupied; no process stopped.' }
    }
    $env:JIUWEN_JAVA_RAW_LOGS = Join-Path $run 'collector-java-logs.jsonl'
    $env:OBS_NATIVE_PLATFORM_URL = $state.backendUrl
    $env:OBS_E2E_INGEST_TOKEN = $env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN
    $collector = Join-Path $repo 'observability/otelcol-contrib.exe'
    $collectorProcess = Start-Process $collector -ArgumentList @('--config', (Join-Path $repo 'test/observability/fixtures/java-logs-collector.yaml')) -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $run 'collector.log') -RedirectStandardError (Join-Path $run 'collector-error.log')
    $ownedLogCollector = Get-VerifiedIdentity $collectorProcess.Id $collector.Replace('/', '\')
    $ownedLogCollector | ConvertTo-Json | Set-Content (Join-Path $run 'collector-process.json') -Encoding utf8
    $env:OTEL_EXPORTER_OTLP_LOGS_ENDPOINT = 'http://127.0.0.1:19321/v1/logs'
    $collectorReady = $false
    for ($attempt = 0; $attempt -lt 40; $attempt++) {
      if ($collectorProcess.HasExited) { throw 'Java logs Collector exited; inspect local evidence.' }
      if (Get-NetTCPConnection -LocalPort 19321 -State Listen -ErrorAction SilentlyContinue) { $collectorReady = $true; break }
      Start-Sleep -Milliseconds 250
    }
    if (-not $collectorReady) { throw 'Java logs Collector did not listen.' }
  }
  $jar = Join-Path $JavaRoot 'service/agent-service-demo/target/agent-service-demo-0.1.3.jar'
  if (-not (Test-Path -LiteralPath $jar)) { throw 'Build original Java Demo before verification.' }
  $extension = Join-Path $env:USERPROFILE '.m2/repository/com/openjiuwen/agent-service-adapters-agentcore-ext/0.1.2/agent-service-adapters-agentcore-ext-0.1.2.jar'
  $runtimeApp = Join-Path $env:USERPROFILE '.m2/repository/com/openjiuwen/agent-service-app/0.1.3/agent-service-app-0.1.3.jar'
  $runtimeSpec = Join-Path $env:USERPROFILE '.m2/repository/com/openjiuwen/agent-service-spec/0.1.3/agent-service-spec-0.1.3.jar'
  $runtimeAdapters = Join-Path $env:USERPROFILE '.m2/repository/com/openjiuwen/agent-service-adapters-agentcore/0.1.3/agent-service-adapters-agentcore-0.1.3.jar'
  $provenance = & pwsh -NoProfile -File scripts/observability/check-jiuwen-java-artifact.ps1 -DemoJar $jar -ExtensionJar $extension -AppJar $runtimeApp -SpecJar $runtimeSpec -AgentCoreAdaptersJar $runtimeAdapters
  if ($LASTEXITCODE -ne 0) { throw 'Java artifact preflight failed; no Java process was started.' }
  $provenance | Set-Content (Join-Path $run 'artifact-provenance.json') -Encoding utf8
  $java = (Get-Command java.exe).Source
  Start-OwnedJava 'java'
  $specs = @('test/observability/e2e-java-jiuwen-original.spec.mjs', 'test/observability/e2e-java-jiuwen-cancel-route.spec.mjs')
  if ($ActiveCancellation) { $specs += 'test/observability/e2e-java-jiuwen-active-cancel.spec.mjs' }
  if ($CaptureLogs) {
    $specs += 'test/observability/e2e-java-jiuwen-logs.spec.mjs'
    # Separate, explicitly synthetic platform contracts complement the native
    # Java source; they do not stand in for native business/Collector evidence.
    $specs += 'test/observability/e2e-jiuwen-log-contract.spec.mjs'
  }
  if ($SampleZero) { $specs = @('test/observability/e2e-java-jiuwen-logs.spec.mjs') }
  & npx.cmd playwright test @specs --workers=1 --reporter=line --output (Join-Path $run 'browser')
  $code = $LASTEXITCODE
  Write-Host "Java original evidence: $run"
  if ($code -ne 0) { throw 'Original Java end-to-end verification failed.' }
  if ($ReliableCrash) {
    $env:JIUWEN_JAVA_CRASH_PHASE = 'before'
    & npx.cmd playwright test test/observability/e2e-java-jiuwen-crash.spec.mjs --workers=1 --reporter=line --output (Join-Path $run 'crash-before')
    if ($LASTEXITCODE -ne 0) { throw 'Pre-crash durable/held-ACK evidence failed; no crash performed.' }
    $crashedIdentity = $ownedJava
    $crashedProcess = Get-Process -Id $ownedJava.pid -ErrorAction Stop
    Stop-VerifiedOwned $ownedJava
    if (-not $crashedProcess.WaitForExit(10000)) { throw 'Owned Java did not terminate; no restart performed.' }
    $ownedJava = $null
    $crashedIdentity | ConvertTo-Json | Set-Content (Join-Path $run 'crashed-java-process.json') -Encoding utf8
    Start-OwnedJava 'java-restarted'
    $env:JIUWEN_JAVA_CRASH_PHASE = 'after'
    & npx.cmd playwright test test/observability/e2e-java-jiuwen-crash.spec.mjs --workers=1 --reporter=line --output (Join-Path $run 'crash-after')
    if ($LASTEXITCODE -ne 0) { throw 'Post-crash recovery failed; do not sign reliability.' }
  }
} finally {
  $cleanupErrors = @()
  foreach ($entry in @($ownedJava, $ownedModel, $ownedLogCollector, $ownedAckProxy)) {
    try { Stop-VerifiedOwned $entry } catch { $cleanupErrors += $_.Exception.Message }
  }
  Remove-Item Env:JIUWEN_JAVA_CONTROL_URL -ErrorAction SilentlyContinue
  Remove-Item Env:JIUWEN_JAVA_ACK_PROXY, Env:JIUWEN_JAVA_CRASH_STATE, Env:JIUWEN_JAVA_CRASH_PHASE -ErrorAction SilentlyContinue
  Remove-Item Env:OBS_E2E_ADMIN_PASSWORD, Env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN -ErrorAction SilentlyContinue
  Remove-Item Env:OBS_E2E_INGEST_TOKEN, Env:OTEL_EXPORTER_OTLP_LOGS_ENDPOINT, Env:JIUWEN_JAVA_RAW_LOGS, Env:JIUWEN_JAVA_SAMPLE_ZERO, Env:OPENJIUWEN_SERVICE_OTEL_LOGS_ENABLED, Env:OPENJIUWEN_SERVICE_OTEL_SAMPLE_RATE -ErrorAction SilentlyContinue
  Pop-Location
  if ($cleanupErrors.Count -gt 0) { throw ($cleanupErrors -join '; ') }
}
