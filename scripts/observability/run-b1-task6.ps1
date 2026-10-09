#Requires -Version 7.0
<#
.SYNOPSIS
  Task6 干净库：独立 H2、独立后端/UI 端口，再跑权限与系统范围浏览器用例。
.NOTES
  凭据只读进程环境变量，不写入仓库。不改产品代码，不跑旧库迁移演练。
  使用 pwsh -NoProfile -File 执行；UTF-8 脚本不交给 Windows PowerShell 5 隐式解码。
#>
param(
  [int]$BackendPort = 19090,
  [int]$UiPort = 18765,
  [switch]$NativeReconciliation,
  [ValidateSet('normal','failure','cancel','sample0','restart')][string]$NativeScenario='normal',
  [ValidateRange(0.0,1.0)][double]$NativeSampleRate=1.0
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
if (-not $env:OBS_E2E_ADMIN_USERNAME -or -not $env:OBS_E2E_ADMIN_PASSWORD) {
  [Console]::Error.WriteLine('Set OBS_E2E_ADMIN_USERNAME and OBS_E2E_ADMIN_PASSWORD in this process. This script does not invent or store a password.')
  exit 2
}

# 每轮保留独立库与证据；从不删除旧库/旧证据。
if ($BackendPort -eq $UiPort) { throw 'Backend/UI ports must be different.' }
foreach ($port in @($BackendPort, $UiPort)) {
  if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
    throw "Port $port is already in use. This runner will not stop an existing service."
  }
}
$runId = (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0,8)
$logDir = Join-Path $repoRoot "tmp\test\jiuwen-task6\$runId"
$dbDir = Join-Path $logDir 'db'
New-Item -ItemType Directory -Path $dbDir -Force | Out-Null
Write-Host "Task6 isolated run: $logDir"

$jdbcPath = ($dbDir -replace '\\', '/') + '/observability'
$jdbc = "jdbc:h2:file:${jdbcPath};MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE"
$ingestToken = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')

$env:SPRING_DATASOURCE_URL = $jdbc
$env:SERVER_PORT = "$BackendPort"
$env:SERVER_ADDRESS = '127.0.0.1'
# 应用配置默认另开9092管理端口；干净库不能与现有实例共用它。
$env:MANAGEMENT_SERVER_PORT = '0'
$env:MANAGEMENT_SERVER_ADDRESS = '127.0.0.1'
$env:OBS_TASK6_FRESH_DATABASE = $runId
$env:OBS_BOOTSTRAP_ADMIN_USERNAME = $env:OBS_E2E_ADMIN_USERNAME
$env:OBS_BOOTSTRAP_ADMIN_PASSWORD = $env:OBS_E2E_ADMIN_PASSWORD
$env:OBS_INGEST_TOKEN = $ingestToken
$env:OBS_E2E_INGEST_TOKEN = $ingestToken
$env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'true'
$env:OBS_AI_INSIGHTS_ENABLED = 'true'
$env:OBS_SESSION_COMPOSITE_IDENTITY_ENABLED = 'true'
$env:OBS_ALERT_SCHEDULER_ENABLED = 'false'
$env:OBS_METRIC_CACHE_ENABLED = 'false'
$env:OBS_REDIS_NAMESPACE = 'task6:' + $runId
$env:OBS_UI_PORT = "$UiPort"
$env:OBS_API_PROXY_TARGET = "http://127.0.0.1:$BackendPort"
$env:OBS_UI_BASE_URL = "http://127.0.0.1:$UiPort"
# 浏览器会给同源 POST 带上 Origin。默认 CORS 只放行 8765，独立端口不在名单里会被 Spring 拒成 403。
$env:OBS_CORS_ALLOWED_ORIGINS = "http://127.0.0.1:$UiPort,http://localhost:$UiPort,http://127.0.0.1:8765,http://localhost:8765"

$backendLog = Join-Path $logDir 'backend.log'
$uiLog = Join-Path $logDir 'ui.log'
$mvnCmd = (Get-Command mvn.cmd -ErrorAction SilentlyContinue).Source
if (-not $mvnCmd) { $mvnCmd = (Get-Command mvn -ErrorAction Stop).Source }
$npmCmd = (Get-Command npm.cmd -ErrorAction SilentlyContinue).Source
if (-not $npmCmd) { $npmCmd = (Get-Command npm -ErrorAction Stop).Source }
$corsOrigin = "http://127.0.0.1:$UiPort"
$backend = Start-Process -FilePath $mvnCmd -ArgumentList @(
  '-q', 'spring-boot:run', '-DskipTests',
  '-Dspring-boot.run.arguments=--management.server.port=0',
  "-Dspring-boot.run.jvmArguments=-Dapp.cors.allowed-origins=$corsOrigin"
) `
  -WorkingDirectory (Join-Path $repoRoot 'observability\backend') `
  -RedirectStandardOutput $backendLog -RedirectStandardError (Join-Path $logDir 'backend.err.log') `
  -PassThru -WindowStyle Hidden
$ui = $null

function Stop-Task6Processes {
  foreach ($proc in @($ui, $backend)) {
    if ($proc -and -not $proc.HasExited) {
      & taskkill.exe /T /F /PID $proc.Id | Out-Null
    }
  }
}

try {
  $deadline = (Get-Date).AddMinutes(8)
  $ready = $false
  while ((Get-Date) -lt $deadline) {
    if ($backend.HasExited) { throw "Backend exited early. See $backendLog" }
    & curl.exe -s -o NUL --max-time 3 "http://127.0.0.1:$BackendPort/health"
    if ($LASTEXITCODE -eq 0) { $ready = $true; break }
    Start-Sleep -Seconds 2
  }
  if (-not $ready) { throw "Backend health timed out. See $backendLog" }

  $h2 = Get-ChildItem -Path (Join-Path $env:USERPROFILE '.m2\repository\com\h2database\h2') -Recurse -Filter 'h2-*.jar' -ErrorAction SilentlyContinue |
    Sort-Object FullName -Descending | Select-Object -First 1
  if (-not $h2) { throw 'H2 jar was not found under the local Maven repository. Run the backend build once so the dependency is cached.' }
  # /health 可早于 ApplicationReady 监听器成功；不在迁移检查点前插业务夹具。
  $checkpointReady = $false
  $deadline = (Get-Date).AddMinutes(2)
  while ((Get-Date) -lt $deadline) {
    if ($backend.HasExited) { throw "Backend exited before fresh migration checkpoint. See $backendLog" }
    $checkpoint = & java -cp $h2.FullName org.h2.tools.Shell '-url' $jdbc '-user' 'sa' '-sql' "SELECT state FROM obs_migration_state WHERE migration_key='session-identity-v1'" 2>&1
    if ($LASTEXITCODE -eq 0 -and ($checkpoint -join ' ').Contains('COMPLETED')) { $checkpointReady = $true; break }
    Start-Sleep -Seconds 1
  }
  if (-not $checkpointReady) { throw 'Fresh database migration checkpoint did not become COMPLETED.' }
  $fixtureSql = Join-Path $repoRoot 'test\observability\fixtures\b1-scope-systems.sql'
  & java -cp $h2.FullName org.h2.tools.RunScript "-url" $jdbc "-user" "sa" "-script" $fixtureSql
  if ($LASTEXITCODE -ne 0) { throw 'H2 scope fixture script failed.' }

  $ui = Start-Process -FilePath $npmCmd -ArgumentList @('run', 'dev', '--', '--host', '127.0.0.1') `
    -WorkingDirectory (Join-Path $repoRoot 'observability\frontend') `
    -RedirectStandardOutput $uiLog -RedirectStandardError (Join-Path $logDir 'ui.err.log') `
    -PassThru -WindowStyle Hidden
  $deadline = (Get-Date).AddMinutes(3)
  $uiReady = $false
  while ((Get-Date) -lt $deadline) {
    if ($ui.HasExited) { throw "UI exited early. See $uiLog" }
    & curl.exe -s -o NUL --max-time 3 $env:OBS_UI_BASE_URL
    if ($LASTEXITCODE -eq 0) { $uiReady = $true; break }
    Start-Sleep -Seconds 1
  }
  if (-not $uiReady) { throw "UI timed out. See $uiLog" }

  Push-Location $repoRoot
  try {
    # 新库引导通过真实 API 改密，worker 重启不依赖模块内保存的旧引导口令。
    $env:OBS_E2E_ROTATED_ADMIN_PASSWORD = 'Task6-' + [guid]::NewGuid().ToString('N') + '-2026!'
    & node test/observability/bootstrap-clean-admin.mjs
    if ($LASTEXITCODE -ne 0) { throw 'Fresh admin API bootstrap failed.' }
    $env:OBS_E2E_ADMIN_PASSWORD = $env:OBS_E2E_ROTATED_ADMIN_PASSWORD
    $env:OBS_E2E_ROTATED_ADMIN_PASSWORD = $null
    $pwOutput = Join-Path $logDir 'playwright'
    if ($NativeReconciliation) {
      & pwsh -NoProfile -File (Join-Path $repoRoot 'scripts/observability/run-native-jiuwen-reconciliation.ps1') -LogDir $logDir -Scenario $NativeScenario -SampleRate $NativeSampleRate
    } else {
      & npx playwright test --config playwright.config.mjs test/observability/e2e-auth-rbac.spec.mjs test/observability/e2e-system-scope.spec.mjs test/observability/e2e-b1-nonempty-telemetry.spec.mjs --workers=1 --output $pwOutput --grep "AUTH-E2E-003|AUTH-E2E-004|AUTH-E2E-010|B1-L"
    }
    $playwrightExit = $LASTEXITCODE
  } finally {
    Pop-Location
    $env:OBS_E2E_ROTATED_ADMIN_PASSWORD = $null
  }
  exit $playwrightExit
} finally {
  Stop-Task6Processes
}
