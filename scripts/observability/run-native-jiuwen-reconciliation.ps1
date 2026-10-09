#Requires -Version 7.0
param([Parameter(Mandatory)][string]$LogDir, [string]$SwarmRoot='D:/GitHub/jiuwenswarm',
  [ValidateRange(0.0,1.0)][double]$SampleRate=1.0,
  [ValidateSet('normal','failure','cancel','sample0','restart')][string]$Scenario='normal')
$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$LogDir = [IO.Path]::GetFullPath($LogDir)
$allowed = [IO.Path]::GetFullPath((Join-Path $repoRoot 'tmp/test/jiuwen-task6')) + [IO.Path]::DirectorySeparatorChar
if (-not $LogDir.StartsWith($allowed, [StringComparison]::OrdinalIgnoreCase)) { throw 'Native output must be in the owned Task6 directory' }
if (-not $env:OBS_TASK6_FRESH_DATABASE -or -not $env:OBS_E2E_INGEST_TOKEN -or -not $env:OBS_E2E_ADMIN_PASSWORD) { throw 'Invoke through the fresh Task6 runner, not a shared production DB' }
$ownedJdbc = 'jdbc:h2:file:' + ($LogDir -replace '\\', '/') + '/db/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
if (-not [string]::Equals($env:SPRING_DATASOURCE_URL, $ownedJdbc, [StringComparison]::OrdinalIgnoreCase)) {
  throw 'Fresh JDBC must point to this owned run before any registration or service launch'
}
$python = Join-Path $SwarmRoot '.venv/Scripts/python.exe'
$collector = Join-Path $repoRoot 'observability/otelcol-contrib.exe'
if (-not (Test-Path $python) -or -not (Test-Path $collector)) { throw 'Installed Swarm environment and local Collector required' }
$nativePythonPath = Join-Path $repoRoot 'adapters/openjiuwen-python'
if ($env:JIUWEN_NATIVE_CORE_OVERLAY) {
  $coreOverlay = [IO.Path]::GetFullPath($env:JIUWEN_NATIVE_CORE_OVERLAY)
  $testArtifacts = [IO.Path]::GetFullPath((Join-Path $repoRoot 'tmp/test')) + [IO.Path]::DirectorySeparatorChar
  $metadata = Join-Path $coreOverlay 'openjiuwen-0.1.16.dist-info/METADATA'
  if (-not $coreOverlay.StartsWith($testArtifacts, [StringComparison]::OrdinalIgnoreCase) -or
      -not (Test-Path (Join-Path $coreOverlay 'openjiuwen/__init__.py')) -or -not (Test-Path $metadata)) {
    throw 'Core overlay must be an owned test artifact built from the pinned local source'
  }
  if (-not ((Get-Content $metadata) -contains 'Version: 0.1.16')) { throw 'Core overlay must retain the 0.1.16 baseline' }
  $nativePythonPath += [IO.Path]::PathSeparator + $coreOverlay
}
foreach ($port in @(19301,19302,19303,19305,19310,19311,19318,19320,18767)) {
  if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) { throw "Native port $port occupied; refusing to stop existing service" }
}
$env:OBS_NATIVE_PLATFORM_URL = $env:OBS_API_PROXY_TARGET
$env:JIUWENSWARM_DATA_DIR = Join-Path $LogDir 'native-workspace'
$env:JIUWENSWARM_ROOT = $env:JIUWENSWARM_DATA_DIR
$env:JIUWENSWARM_CLI_PORTS='1'
$env:JIUWENSWARM_EDITION='personal'
$env:AGENT_PORT='19301'; $env:GATEWAY_PORT='19302'; $env:WEB_PORT='19303'; $env:FRONTEND_PORT='18767'
$env:BANK_OBS_OUTBOX_PATH = Join-Path $env:JIUWENSWARM_DATA_DIR 'native-outbox.sqlite3'
$env:BANK_OBS_PRODUCER='native-jiuwen-e2e'
$env:BANK_OBS_INGEST_TOKEN=$env:OBS_E2E_INGEST_TOKEN
$env:BANK_OBS_INGEST_URL='http://127.0.0.1:19311'
$env:OTEL_ENABLED='true'; $env:OTEL_EXPORTER_TYPE='otlp'; $env:OTEL_SERVICE_NAME='native-jiuwen-e2e'
if ($Scenario -eq 'sample0') { $SampleRate=0.0 }
$env:OTEL_SAMPLE_RATE=$SampleRate.ToString('R',[Globalization.CultureInfo]::InvariantCulture); $env:OTEL_LOG_MESSAGES='true'
$env:JIUWEN_NATIVE_SCENARIO=$Scenario
$env:OTEL_REDACT_PROMPTS='false'; $env:OTEL_REDACT_COMPLETIONS='false'
$env:OTEL_EXPORTER_OTLP_ENDPOINT='http://127.0.0.1:19318'
$env:OTEL_EXPORTER_OTLP_PROTOCOL='http'
$env:OTEL_TRACES_EXPORTER='otlp'; $env:OTEL_METRICS_EXPORTER='otlp'; $env:OTEL_LOGS_EXPORTER='otlp'
$env:OTEL_EXPORTER_OTLP_TRACES_ENDPOINT='http://127.0.0.1:19318/v1/traces'
$env:OTEL_EXPORTER_OTLP_METRICS_ENDPOINT='http://127.0.0.1:19318/v1/metrics'
$env:OTEL_EXPORTER_OTLP_LOGS_ENDPOINT='http://127.0.0.1:19318/v1/logs'
$env:PYTHONPATH = $nativePythonPath
$env:PYTHONUTF8='1'; $env:PYTHONIOENCODING='utf-8'
$env:JIUWEN_NATIVE_UI_URL='http://127.0.0.1:18767'
$env:JIUWEN_LOCAL_MODEL_URL='http://127.0.0.1:19310/health'
$env:JIUWEN_ACK_PROXY_URL='http://127.0.0.1:19311/evidence'
$env:JIUWEN_NATIVE_PYTHON=$python
$env:JIUWEN_NATIVE_EVIDENCE_DIR=$LogDir
$h2 = Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' | Sort-Object FullName -Descending | Select-Object -First 1
$env:JIUWEN_NATIVE_H2_JAR=$h2.FullName
& java -cp $h2.FullName org.h2.tools.RunScript '-url' $env:SPRING_DATASOURCE_URL '-user' 'sa' '-script' (Join-Path $repoRoot 'test/observability/fixtures/native-reconciliation-systems.sql')
if ($LASTEXITCODE -ne 0) { throw 'Native system registration failed' }
& $python (Join-Path $repoRoot 'test/observability/fixtures/prepare_native_reconciliation.py') *> (Join-Path $LogDir 'native-prepare.log')
if ($LASTEXITCODE -ne 0) { throw 'Native Rail prepare failed; see native-prepare.log' }
$processes = [Collections.Generic.List[object]]::new()
function Start-Owned([string]$exe,[string[]]$arguments,[string]$directory,[string]$name) {
  $process = Start-Process -FilePath $exe -ArgumentList $arguments -WorkingDirectory $directory -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $LogDir "$name.log") -RedirectStandardError (Join-Path $LogDir "$name.err.log")
  $processes.Add($process)
  return $process
}
function Wait-OwnedPort([int]$port) {
  $deadline=(Get-Date).AddMinutes(2)
  while ((Get-Date) -lt $deadline) {
    foreach ($process in $processes) { if ($process.HasExited) { throw 'Owned native service exited early; inspect its logs' } }
    if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) { return }
    Start-Sleep -Milliseconds 500
  }
  throw "Owned native port $port timed out"
}
try {
  Start-Owned $collector @('--config',(Join-Path $repoRoot 'test/observability/fixtures/native-reconciliation-collector.yaml')) $repoRoot 'native-collector' | Out-Null
  $modelScenario = if ($Scenario -in @('failure','cancel')) { $Scenario } else { 'normal' }
  Start-Owned $python @((Join-Path $repoRoot 'test/observability/fixtures/native_model_server.py'),'--port','19310','--scenario',$modelScenario,'--defer-faults') $repoRoot 'native-model' | Out-Null
  $proxyArgs=@((Join-Path $repoRoot 'test/observability/fixtures/native_event_ack_proxy.py'),'--port','19311')
  if ($Scenario -eq 'restart') { $proxyArgs += '--hold-start-acks' }
  Start-Owned $python $proxyArgs $repoRoot 'native-proxy' | Out-Null
  Wait-OwnedPort 19318; Wait-OwnedPort 19310; Wait-OwnedPort 19311
  $nativeApp=Start-Owned $python @('-m','jiuwenswarm.app') $SwarmRoot 'native-app'
  Wait-OwnedPort 19301; Wait-OwnedPort 19302; Wait-OwnedPort 19303
  $npm=(Get-Command npm.cmd).Source
  Start-Owned $npm @('run','dev','--','--host','127.0.0.1') (Join-Path $SwarmRoot 'jiuwenswarm/channels/web/frontend') 'native-ui' | Out-Null
  Wait-OwnedPort 18767
  $spec = if ($Scenario -eq 'normal') { 'test/observability/e2e-native-jiuwen-reconciliation.spec.mjs' } else { 'test/observability/e2e-native-jiuwen-exceptions.spec.mjs' }
  if ($Scenario -eq 'restart') {
    $playwright=Start-Owned (Get-Command npx.cmd).Source @('playwright','test','--config','playwright.config.mjs',$spec,'--workers=1','--output',(Join-Path $LogDir 'native-playwright')) $repoRoot 'native-restart-playwright'
    $requestPath=Join-Path $LogDir 'restart-request.json'
    $restarted=$false
    while (-not $playwright.HasExited) {
      if (-not $restarted -and (Test-Path -LiteralPath $requestPath)) {
        $command=Get-Content -Raw -LiteralPath $requestPath | ConvertFrom-Json
        if (@($command.PSObject.Properties.Name).Count -ne 1 -or -not $command.session_id -or
            $command.session_id -notmatch '^[a-zA-Z0-9_-]+$') { throw 'Only an owned session id may request this restart' }
        # Never take a PID or shell command from the request file. Validate the
        # exact process object created above against reuse before stopping it.
        $live=Get-Process -Id $nativeApp.Id -ErrorAction Stop
        if ($live.StartTime.ToUniversalTime() -ne $nativeApp.StartTime.ToUniversalTime() -or
            -not [string]::Equals($live.Path,$python,[StringComparison]::OrdinalIgnoreCase)) {
          throw 'Native process identity changed; refusing to stop it'
        }
        $oldPid=$nativeApp.Id; $oldStart=$nativeApp.StartTime.ToUniversalTime().ToString('o')
        & taskkill /PID $nativeApp.Id /T /F | Out-Null
        $nativeApp.WaitForExit(10000) | Out-Null
        if (-not $nativeApp.HasExited) { throw 'Owned app did not exit' }
        $processes.Remove($nativeApp) | Out-Null
        $releasedDeadline=(Get-Date).AddSeconds(30)
        do {
          $occupied=Get-NetTCPConnection -State Listen -LocalPort 19301,19302,19303 -ErrorAction SilentlyContinue
          if (-not $occupied) { break }
          Start-Sleep -Milliseconds 250
        } while ((Get-Date) -lt $releasedDeadline)
        if ($occupied) { throw 'Owned app ports remain occupied; no blind cleanup' }
        Invoke-RestMethod 'http://127.0.0.1:19311/release' | Out-Null
        $nativeApp=Start-Owned $python @('-m','jiuwenswarm.app') $SwarmRoot 'native-app-restarted'
        Wait-OwnedPort 19301; Wait-OwnedPort 19302; Wait-OwnedPort 19303
        [ordered]@{session_id=$command.session_id; old_pid=$oldPid; old_start=$oldStart; old_exited=$true;
          new_pid=$nativeApp.Id; new_start=$nativeApp.StartTime.ToUniversalTime().ToString('o');
          workspace=$env:JIUWENSWARM_DATA_DIR; outbox=$env:BANK_OBS_OUTBOX_PATH} |
          ConvertTo-Json | Set-Content -LiteralPath (Join-Path $LogDir 'native-restart-result.json') -Encoding utf8
        $restarted=$true
      }
      Start-Sleep -Milliseconds 200
    }
    $playwright.WaitForExit()
    if (-not $restarted -and $playwright.ExitCode -eq 0) { throw 'Browser did not exercise a real restart' }
    exit $playwright.ExitCode
  }
  & npx playwright test --config playwright.config.mjs $spec --workers=1 --output (Join-Path $LogDir 'native-playwright')
  exit $LASTEXITCODE
} finally {
  foreach ($process in $processes) { if (-not $process.HasExited) { & taskkill /PID $process.Id /T /F | Out-Null } }
  Write-Host 'Only owned native process trees stopped; DB/workspace retained'
}
