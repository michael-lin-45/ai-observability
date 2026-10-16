#Requires -Version 7.0
<#
.SYNOPSIS
  Run the native Jiuwen Java Demo reliability path on a Task6-owned backend, UI and H2.
.NOTES
  This is an inner stage: it refuses manual-current, the shared 9090/8765 services,
  non-loopback endpoints and any JDBC URL outside this exact Task6 run directory.
  It starts only the Java Demo, Collector, deterministic model and ACK proxy recorded here.
#>
[CmdletBinding()]
param(
  [Parameter(Mandatory)][string]$LogDir,
  [string]$JavaRoot = 'D:/GitHub/agent-runtime-java',
  [string]$HostedJar,
  [switch]$HostedOnly
)

$ErrorActionPreference = 'Stop'
if ($HostedOnly -and -not $HostedJar) { throw 'HostedOnly requires HostedJar' }
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$runRoot = [IO.Path]::GetFullPath((Join-Path $repoRoot 'tmp/test/jiuwen-task6'))
$runDir = [IO.Path]::GetFullPath($LogDir)
$runPrefix = $runRoot.TrimEnd([IO.Path]::DirectorySeparatorChar, [IO.Path]::AltDirectorySeparatorChar) + [IO.Path]::DirectorySeparatorChar
if (-not $runDir.StartsWith($runPrefix, [StringComparison]::OrdinalIgnoreCase) -or -not (Test-Path -LiteralPath $runDir -PathType Container)) {
  throw 'LogDir must be an existing directory owned by a Task6 run.'
}
if (-not $env:OBS_TASK6_FRESH_DATABASE -or $env:OBS_TASK6_FRESH_DATABASE -ne (Split-Path -Leaf $runDir)) {
  throw 'Task6 fresh-database identity must match the run directory.'
}
if (-not $env:OBS_E2E_ADMIN_USERNAME -or -not $env:OBS_E2E_ADMIN_PASSWORD -or -not $env:OBS_E2E_INGEST_TOKEN) {
  throw 'Java reliability requires the Task6-owned administrator and ingest token.'
}

$jdbcBase = 'jdbc:h2:file:' + ((Join-Path $runDir 'db/observability') -replace '\\', '/')
# Keep the known project URL spelling exactly; do not accept a shared path, alias, TCP URL or changed options.
$ownedJdbc = $jdbcBase + ';MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
if (-not [string]::Equals($env:SPRING_DATASOURCE_URL, $ownedJdbc, [StringComparison]::OrdinalIgnoreCase)) {
  throw 'JDBC must point to this Task6 run-owned H2 database.'
}

function Assert-LoopbackUrl([string]$Name, [string]$Value, [int[]]$ForbiddenPorts) {
  $uri = $null
  if (-not [Uri]::TryCreate($Value, [UriKind]::Absolute, [ref]$uri) -or
      $uri.Scheme -ne 'http' -or -not $uri.IsLoopback -or $uri.UserInfo -or $uri.Query -or $uri.Fragment) {
    throw "$Name must be a plain loopback HTTP URL."
  }
  if ($uri.Port -in $ForbiddenPorts) {
    if ($Name -eq 'OBS_API_PROXY_TARGET') { throw 'Shared observability backend URL is forbidden.' }
    throw 'Shared observability UI URL is forbidden.'
  }
  return $uri
}

$backendUri = Assert-LoopbackUrl 'OBS_API_PROXY_TARGET' $env:OBS_API_PROXY_TARGET @(9090, 8765, 19318, 19304)
$uiUri = Assert-LoopbackUrl 'OBS_UI_BASE_URL' $env:OBS_UI_BASE_URL @(9090, 8765, 19318, 19304)
if ($backendUri.Port -eq $uiUri.Port) { throw 'Task6 backend and UI must use separate owned ports.' }

$javaRootPath = [IO.Path]::GetFullPath($JavaRoot)
$jar = Join-Path $javaRootPath 'service/agent-service-demo/target/agent-service-demo-0.1.3.jar'
$extension = Join-Path $env:USERPROFILE '.m2/repository/com/openjiuwen/agent-service-adapters-agentcore-ext/0.1.2/agent-service-adapters-agentcore-ext-0.1.2.jar'
$runtimeApp = Join-Path $env:USERPROFILE '.m2/repository/com/openjiuwen/agent-service-app/0.1.3/agent-service-app-0.1.3.jar'
$runtimeSpec = Join-Path $env:USERPROFILE '.m2/repository/com/openjiuwen/agent-service-spec/0.1.3/agent-service-spec-0.1.3.jar'
$runtimeAdapters = Join-Path $env:USERPROFILE '.m2/repository/com/openjiuwen/agent-service-adapters-agentcore/0.1.3/agent-service-adapters-agentcore-0.1.3.jar'
$collector = Join-Path $repoRoot 'observability/otelcol-contrib.exe'
$modelFixture = Join-Path $repoRoot 'test/observability/fixtures/native_model_server.py'
$ackFixture = Join-Path $repoRoot 'test/observability/fixtures/native_event_ack_proxy.py'
$collectorConfig = Join-Path $repoRoot 'test/observability/fixtures/java-reliability-collector.yaml'
$systemsFixture = Join-Path $repoRoot 'test/observability/fixtures/java-demo-systems.sql'
$h2 = Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' -ErrorAction SilentlyContinue |
  Sort-Object FullName -Descending | Select-Object -First 1
$python = (Get-Command python.exe -ErrorAction Stop).Source
$java = (Get-Command java.exe -ErrorAction Stop).Source
foreach ($path in @($jar, $extension, $runtimeApp, $runtimeSpec, $runtimeAdapters, $collector, $modelFixture, $ackFixture, $collectorConfig, $systemsFixture)) {
  if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Required Java reliability artifact is missing: $(Split-Path -Leaf $path)" }
}
if (-not $h2) { throw 'Cached H2 runtime jar is required for owned-database registration and evidence reads.' }

& pwsh -NoProfile -File (Join-Path $repoRoot 'scripts/observability/check-jiuwen-java-artifact.ps1') `
  -DemoJar $jar -ExtensionJar $extension -AppJar $runtimeApp -SpecJar $runtimeSpec -AgentCoreAdaptersJar $runtimeAdapters | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Java artifact provenance preflight failed.' }
if ($HostedJar) {
  if (-not (Test-Path -LiteralPath $HostedJar -PathType Leaf) -or [IO.Path]::GetExtension($HostedJar) -ne '.jar') {
    throw 'Hosted artifact must be an existing .jar file'
  }
  $HostedJar = [IO.Path]::GetFullPath($HostedJar)
  & pwsh -NoProfile -File (Join-Path $repoRoot 'scripts/observability/check-jiuwen-java-artifact.ps1') `
    -DemoJar $HostedJar -ExtensionJar $extension -AppJar $runtimeApp -SpecJar $runtimeSpec -AgentCoreAdaptersJar $runtimeAdapters | Out-Null
  if ($LASTEXITCODE -ne 0) { throw 'Hosted artifact provenance preflight failed.' }
}

function Get-FreeLoopbackPort {
  $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
  $listener.Start()
  try { return ([Net.IPEndPoint]$listener.LocalEndpoint).Port }
  finally { $listener.Stop() }
}

function Assert-PortUnused([int]$Port) {
  if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) {
    throw "Chosen isolated Java reliability port $Port is occupied; no process was stopped."
  }
}

$ports = @{}
foreach ($name in @('java', 'otlp', 'collectorHealth', 'collectorMetrics', 'model', 'ackProxy')) {
  $ports[$name] = Get-FreeLoopbackPort
}
if (($ports.Values | Sort-Object -Unique).Count -ne $ports.Count) { throw 'OS returned a duplicate isolated loopback port.' }
foreach ($port in $ports.Values) { Assert-PortUnused $port }
if ($ports.Values | Where-Object { $_ -in @(9090, 8765, 19304, 19318) }) { throw 'OS returned a shared/manual port; refusing to continue.' }

$envNames = @(
  'OBS_NATIVE_PLATFORM_URL', 'OBS_E2E_INGEST_TOKEN', 'JIUWEN_NATIVE_PYTHON',
  'JIUWEN_NATIVE_H2_JAR', 'JIUWEN_JAVA_URL', 'JIUWEN_JAVA_OUTBOX',
  'JIUWEN_JAVA_CONTROL_URL',
  'JIUWEN_JAVA_RAW_LOGS',
  'JIUWEN_JAVA_ACK_PROXY', 'JIUWEN_JAVA_CRASH_STATE', 'JIUWEN_JAVA_CRASH_PHASE',
  'JIUWEN_JAVA_OTLP_PORT', 'JIUWEN_JAVA_COLLECTOR_HEALTH_PORT', 'JIUWEN_JAVA_COLLECTOR_METRICS_PORT',
  'OPENJIUWEN_SERVICE_LLM_API_KEY', 'OPENJIUWEN_SERVICE_LLM_PROVIDER', 'OPENJIUWEN_SERVICE_LLM_API_BASE',
  'OPENJIUWEN_SERVICE_LLM_MODEL_NAME', 'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN',
  'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_ENDPOINT', 'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_OUTBOX',
  'OTEL_SERVICE_NAME', 'OTEL_EXPORTER_OTLP_ENDPOINT', 'OTEL_EXPORTER_OTLP_PROTOCOL',
  'OPENJIUWEN_SERVICE_OTEL_LOGS_ENABLED', 'OPENJIUWEN_SERVICE_OTEL_SAMPLE_RATE'
)
$priorEnv = @{}
foreach ($name in $envNames) {
  $item = Get-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
  $priorEnv[$name] = if ($item) { [pscustomobject]@{ exists=$true; value=$item.Value } } else { [pscustomobject]@{ exists=$false; value=$null } }
}

$ownedProcesses = [Collections.Generic.List[object]]::new()
function Get-VerifiedIdentity([int]$ProcessId, [string]$ExpectedPath) {
  for ($attempt = 0; $attempt -lt 20; $attempt++) {
    $live = Get-Process -Id $ProcessId -ErrorAction Stop
    $actualPath = $live.Path
    if (-not $actualPath) { $actualPath = (Get-CimInstance Win32_Process -Filter ('ProcessId=' + $ProcessId)).ExecutablePath }
    if ($actualPath) {
      if (-not [string]::Equals([IO.Path]::GetFullPath($actualPath), [IO.Path]::GetFullPath($ExpectedPath), [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Owned executable path mismatch; cleanup refused.'
      }
      return [pscustomobject]@{ pid=$live.Id; path=[IO.Path]::GetFullPath($actualPath); startUtc=$live.StartTime.ToUniversalTime().ToString('o') }
    }
    Start-Sleep -Milliseconds 100
  }
  throw 'Executable path did not become readable; no process identity recorded.'
}

function Start-Owned([string]$Name, [string]$Executable, [string[]]$Arguments, [string]$WorkingDirectory) {
  $stdout = Join-Path $runDir ($Name + '.log')
  $stderr = Join-Path $runDir ($Name + '.err.log')
  $process = Start-Process -FilePath $Executable -ArgumentList $Arguments -WorkingDirectory $WorkingDirectory `
    -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
  $identity = Get-VerifiedIdentity $process.Id $Executable
  $entry = [pscustomobject]@{ name=$Name; handle=$process; pid=$identity.pid; path=$identity.path; startUtc=$identity.startUtc }
  $ownedProcesses.Add($entry)
  $identity | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runDir ($Name + '-process.json')) -Encoding utf8
  return $entry
}

function Stop-VerifiedOwned($Entry, [switch]$Force) {
  if (-not $Entry) { return }
  if ($Entry.handle.HasExited) { return }
  $identity = Get-VerifiedIdentity $Entry.pid $Entry.path
  if ($identity.startUtc -ne $Entry.startUtc) { throw 'Owned process start time changed; cleanup refused.' }
  if ($Force) { Stop-Process -Id $Entry.pid -Force }
  else { Stop-Process -Id $Entry.pid }
  if (-not $Entry.handle.WaitForExit(10000)) {
    $identity = Get-VerifiedIdentity $Entry.pid $Entry.path
    if ($identity.startUtc -ne $Entry.startUtc) { throw 'Owned process identity changed during cleanup; force-stop refused.' }
    Stop-Process -Id $Entry.pid -Force
    if (-not $Entry.handle.WaitForExit(5000)) { throw "Owned process '$($Entry.name)' did not exit." }
  }
}

function Wait-OwnedPort([int]$Port, [int]$Seconds = 45) {
  $deadline = (Get-Date).AddSeconds($Seconds)
  while ((Get-Date) -lt $deadline) {
    foreach ($entry in $ownedProcesses) { if ($entry.handle.HasExited) { throw "Owned process '$($entry.name)' exited before readiness." } }
    if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) { return }
    Start-Sleep -Milliseconds 250
  }
  throw "Owned loopback port $Port did not become ready."
}

function Wait-Http([string]$Url, [string]$JsonMarker, [int]$Seconds = 60) {
  $deadline = (Get-Date).AddSeconds($Seconds)
  while ((Get-Date) -lt $deadline) {
    foreach ($entry in $ownedProcesses) { if ($entry.handle.HasExited) { throw "Owned process '$($entry.name)' exited before HTTP readiness." } }
    try {
      $response = Invoke-RestMethod -Uri $Url -TimeoutSec 2
      if (-not $JsonMarker -or ($response | ConvertTo-Json -Depth 10 -Compress).Contains($JsonMarker)) { return $response }
    } catch { }
    Start-Sleep -Milliseconds 500
  }
  throw "Owned HTTP readiness timed out for $([Uri]::new($Url).AbsolutePath)."
}

try {
  $backendHealth = Invoke-RestMethod -Uri ($env:OBS_API_PROXY_TARGET.TrimEnd('/') + '/health') -TimeoutSec 5
  if (-not $backendHealth) { throw 'Task6 backend did not answer health.' }
  $uiHealth = Invoke-WebRequest -Uri $env:OBS_UI_BASE_URL -TimeoutSec 5
  if ($uiHealth.StatusCode -ne 200) { throw 'Task6 UI did not answer HTTP 200.' }

  $env:OBS_NATIVE_PLATFORM_URL = $env:OBS_API_PROXY_TARGET
  $env:JIUWEN_NATIVE_PYTHON = $python
  $env:JIUWEN_NATIVE_H2_JAR = $h2.FullName
  $env:JIUWEN_JAVA_URL = "http://127.0.0.1:$($ports.java)"
  $env:JIUWEN_JAVA_CONTROL_URL = "http://127.0.0.1:$($ports.model)"
  $env:JIUWEN_JAVA_OUTBOX = Join-Path $runDir 'java-session-events.db'
  $env:JIUWEN_JAVA_RAW_LOGS = Join-Path $runDir 'java-source-logs.jsonl'
  $env:JIUWEN_JAVA_ACK_PROXY = "http://127.0.0.1:$($ports.ackProxy)"
  $env:JIUWEN_JAVA_CRASH_STATE = Join-Path $runDir 'java-crash-state.json'
  $env:JIUWEN_JAVA_OTLP_PORT = "$($ports.otlp)"
  $env:JIUWEN_JAVA_COLLECTOR_HEALTH_PORT = "$($ports.collectorHealth)"
  $env:JIUWEN_JAVA_COLLECTOR_METRICS_PORT = "$($ports.collectorMetrics)"
  $env:OPENJIUWEN_SERVICE_LLM_API_KEY = 'local-model-fixture'
  $env:OPENJIUWEN_SERVICE_LLM_PROVIDER = 'openai'
  $env:OPENJIUWEN_SERVICE_LLM_API_BASE = "http://127.0.0.1:$($ports.model)/v1"
  $env:OPENJIUWEN_SERVICE_LLM_MODEL_NAME = 'native-local-model'
  $env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN = $env:OBS_E2E_INGEST_TOKEN
  $env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_ENDPOINT = $env:JIUWEN_JAVA_ACK_PROXY + '/api/v1/sessions/events'
  $env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_OUTBOX = $env:JIUWEN_JAVA_OUTBOX
  $env:OTEL_SERVICE_NAME = 'java-jiuwen-e2e'
  $env:OTEL_EXPORTER_OTLP_ENDPOINT = "http://127.0.0.1:$($ports.otlp)"
  $env:OTEL_EXPORTER_OTLP_PROTOCOL = 'http'
  $env:OPENJIUWEN_SERVICE_OTEL_LOGS_ENABLED = 'true'
  $env:OPENJIUWEN_SERVICE_OTEL_SAMPLE_RATE = '1'

  & $java -cp $h2.FullName org.h2.tools.RunScript '-url' $env:SPRING_DATASOURCE_URL '-user' 'sa' '-script' $systemsFixture
  if ($LASTEXITCODE -ne 0) { throw 'Java system/producer registration failed in the Task6-owned database.' }

  $collectorEntry = Start-Owned 'java-collector' $collector @('--config', $collectorConfig) $repoRoot
  # Normal requests stay deterministic; /arm enables a real held dependency
  # call for native active-cancel and same-session parallel E2E scenarios.
  $modelEntry = Start-Owned 'java-local-model' $python @($modelFixture, '--port', "$($ports.model)", '--scenario', 'cancel', '--defer-faults') $repoRoot
  $proxyEntry = Start-Owned 'java-ack-proxy' $python @($ackFixture, '--port', "$($ports.ackProxy)") $repoRoot
  Wait-OwnedPort $ports.otlp
  Wait-OwnedPort $ports.collectorHealth
  Wait-OwnedPort $ports.collectorMetrics
  Wait-Http "http://127.0.0.1:$($ports.collectorHealth)/" 'Server available' | Out-Null
  Wait-Http "http://127.0.0.1:$($ports.model)/health" 'native-local-model' | Out-Null
  Wait-Http "http://127.0.0.1:$($ports.ackProxy)/evidence" 'lost-ack-proxy' | Out-Null

  $artifactReport = & pwsh -NoProfile -File (Join-Path $repoRoot 'scripts/observability/check-jiuwen-java-artifact.ps1') `
    -DemoJar $jar -ExtensionJar $extension -AppJar $runtimeApp -SpecJar $runtimeSpec -AgentCoreAdaptersJar $runtimeAdapters
  if ($LASTEXITCODE -ne 0) { throw 'Java artifact provenance recheck failed before app start.' }
  $artifactReport | Set-Content -LiteralPath (Join-Path $runDir 'java-artifact-provenance.json') -Encoding utf8

  $javaArgs = @(
    '-jar', ('"' + $jar + '"'),
    "--server.port=$($ports.java)", '--server.address=127.0.0.1',
    '--openjiuwen.service.otel.enabled=true',
    "--openjiuwen.service.otel.endpoint=http://127.0.0.1:$($ports.otlp)",
    '--openjiuwen.service.otel.protocol=http',
    '--openjiuwen.service.otel.sample-rate=1',
    '--openjiuwen.service.otel.session-events.enabled=true',
    '--openjiuwen.service.otel.session-events.producer=java-jiuwen-e2e',
    ('--openjiuwen.service.otel.session-events.outbox-path=' + $env:JIUWEN_JAVA_OUTBOX)
  )
  if (-not $HostedOnly) {
  $javaEntry = Start-Owned 'java-demo' $java $javaArgs $javaRootPath
  $health = Wait-Http ($env:JIUWEN_JAVA_URL + '/health') 'agent_loaded' 120
  if (-not $health.agent_loaded) { throw 'Original Java Demo health did not report the agent loaded.' }

  $originalOutput = Join-Path $runDir 'java-original-playwright'
  & npx.cmd playwright test --config playwright.config.mjs test/observability/e2e-java-jiuwen-original.spec.mjs `
    --workers=1 --reporter=line --output $originalOutput
  if ($LASTEXITCODE -ne 0) { throw 'Original Java UI/HTTP/SSE telemetry and replay E2E failed.' }

  $activeOutput = Join-Path $runDir 'java-active-cancel-playwright'
  & npx.cmd playwright test --config playwright.config.mjs test/observability/e2e-java-jiuwen-active-cancel.spec.mjs `
    --workers=1 --reporter=line --output $activeOutput
  if ($LASTEXITCODE -ne 0) { throw 'Native Java active-cancel, same-session parallel isolation, or cross-session non-stream E2E failed.' }

  $env:JIUWEN_JAVA_CRASH_PHASE = 'before'
  $crashBefore = Join-Path $runDir 'java-crash-before-playwright'
  & npx.cmd playwright test --config playwright.config.mjs test/observability/e2e-java-jiuwen-crash.spec.mjs `
    --workers=1 --reporter=line --output $crashBefore
  if ($LASTEXITCODE -ne 0) { throw 'Java reliable terminal pre-crash evidence failed; process was not terminated.' }

  $oldIdentity = [pscustomobject]@{ pid=$javaEntry.pid; path=$javaEntry.path; startUtc=$javaEntry.startUtc }
  Stop-VerifiedOwned $javaEntry -Force
  $ownedProcesses.Remove($javaEntry) | Out-Null
  $oldIdentity | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runDir 'java-crashed-process.json') -Encoding utf8
  $javaEntry = Start-Owned 'java-demo-restarted' $java $javaArgs $javaRootPath
  $health = Wait-Http ($env:JIUWEN_JAVA_URL + '/health') 'agent_loaded' 120
  if (-not $health.agent_loaded) { throw 'Restarted Java Demo health did not report the agent loaded.' }

  $env:JIUWEN_JAVA_CRASH_PHASE = 'after'
  $crashAfter = Join-Path $runDir 'java-crash-after-playwright'
  & npx.cmd playwright test --config playwright.config.mjs test/observability/e2e-java-jiuwen-crash.spec.mjs `
    --workers=1 --reporter=line --output $crashAfter
  if ($LASTEXITCODE -ne 0) { throw 'Java durable outbox recovery and platform terminal replay E2E failed.' }
  }

  if ($HostedJar) {
    # The real upstream hosted example has no business UI. Run its own HTTP/A2A
    # endpoints; the preceding original Demo UI is a separate shared-binding regression.
    Stop-VerifiedOwned $javaEntry
    $ownedProcesses.Remove($javaEntry) | Out-Null
    Assert-PortUnused $ports.java
    $hostedProvenance = & pwsh -NoProfile -File (Join-Path $repoRoot 'scripts/observability/check-jiuwen-java-artifact.ps1') `
      -DemoJar $HostedJar -ExtensionJar $extension -AppJar $runtimeApp -SpecJar $runtimeSpec -AgentCoreAdaptersJar $runtimeAdapters
    if ($LASTEXITCODE -ne 0) { throw 'Hosted artifact changed before app start.' }
    $hostedProvenance | Set-Content -LiteralPath (Join-Path $runDir 'java-hosted-artifact-provenance.json') -Encoding utf8
    $hostedArgs = @(
      '-jar', ('"' + $HostedJar + '"'), "--server.port=$($ports.java)", '--server.address=127.0.0.1',
      '--openjiuwen.demo.hosted.default-agent=agent-a', '--openjiuwen.demo.hosted.provider=openai',
      '--openjiuwen.demo.hosted.api-key=local-model-fixture',
      "--openjiuwen.demo.hosted.api-base=http://127.0.0.1:$($ports.model)/v1",
      '--openjiuwen.demo.hosted.model-name=native-local-model',
      '--openjiuwen.service.otel.enabled=true', "--openjiuwen.service.otel.endpoint=http://127.0.0.1:$($ports.otlp)",
      '--openjiuwen.service.otel.protocol=http', '--openjiuwen.service.otel.sample-rate=1',
      '--openjiuwen.service.otel.session-events.enabled=true',
      '--openjiuwen.service.otel.session-events.producer=java-jiuwen-e2e',
      ('--openjiuwen.service.otel.session-events.outbox-path=' + $env:JIUWEN_JAVA_OUTBOX),
      ('--logging.file.name=' + (Join-Path $runDir 'hosted-app.log'))
    )
    $javaEntry = Start-Owned 'java-hosted-demo' $java $hostedArgs $runDir
    Wait-Http ($env:JIUWEN_JAVA_URL + '/health') 'agent_loaded' 120 | Out-Null
    & npx.cmd playwright test --config playwright.config.mjs test/observability/e2e-java-jiuwen-hosted.spec.mjs `
      --workers=1 --reporter=line --output (Join-Path $runDir 'java-hosted-playwright')
    if ($LASTEXITCODE -ne 0) { throw 'Native hosted HTTP/SSE/cancellation/same-instance concurrency source-to-platform E2E failed.' }
  }

  [ordered]@{
    result = 'PASS'
    scope = 'native Java Demo, isolated Task6 H2/backend/UI, isolated Collector, deterministic model, ACK-loss proxy'
    runDirectory = $runDir
    backend = $env:OBS_API_PROXY_TARGET
    ui = $env:OBS_UI_BASE_URL
    javaPort = $ports.java
    otlpPort = $ports.otlp
    originalDemoRegression = -not $HostedOnly
    activeCancellation = if ($HostedOnly) { 'hosted cross-instance and same-instance same-sid HTTP/SSE concurrency; default Demo not run in this phase' } else { 'verified: active cancel, sibling-task isolation, same-session parallel tasks, cross-session non-stream concurrency' }
    hostedRequestIsolation = if ($HostedJar) { 'same-instance same-sid HTTP/SSE concurrency is verified by a model wire barrier, per-trace Outbox/Fact/Replay and closed Span parents' } else { 'NOT_RUN' }
    crashRecovery = if ($HostedOnly) { 'NOT_RUN in hosted-only phase' } else { 'verified from native Java UI through durable outbox, hard process termination, restart, receipt and replay' }
    customerProvider = $false
    bankReceipt = $false
    hostedExample = [bool]$HostedJar
  } | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $runDir 'java-reliability-summary.json') -Encoding utf8
  Write-Host "Isolated Java reliability evidence: $runDir"
} finally {
  try {
    if ($env:JIUWEN_JAVA_ACK_PROXY) { Invoke-RestMethod -Uri ($env:JIUWEN_JAVA_ACK_PROXY + '/release-terminal') -TimeoutSec 2 | Out-Null }
  } catch { }
  $cleanupErrors = @()
  foreach ($entry in @($javaEntry, $proxyEntry, $modelEntry, $collectorEntry)) {
    try { Stop-VerifiedOwned $entry } catch { $cleanupErrors += $_.Exception.Message }
  }
  foreach ($name in $envNames) {
    if ($priorEnv[$name].exists) { Set-Item -LiteralPath "Env:$name" -Value $priorEnv[$name].value }
    else { Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue }
  }
  if ($cleanupErrors.Count -gt 0) { throw ($cleanupErrors -join '; ') }
}
