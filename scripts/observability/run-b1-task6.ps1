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
  [switch]$JavaReliability,
  [switch]$BankClosure,
  [switch]$FieldEvidenceMatrix,
  [switch]$InputTurnsNative,
  [string]$BackendJar = '',
  [string]$JavaRoot = 'D:/GitHub/agent-runtime-java',
  [string]$HostedJavaJar,
  [switch]$HostedJavaOnly,
  [switch]$DeepAgentPlatform,
  [string]$DeepAgentPlatformRunRoot,
  [string]$MavenRepositoryPath,
  [string]$AgentSolutionRoot = 'D:/GitHub/agent-solution',
  [int]$RedisPort = 0,
  [ValidateSet('normal','failure','cancel','sample0','restart')][string]$NativeScenario='normal',
  [ValidateRange(0.0,1.0)][double]$NativeSampleRate=1.0
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
if ($FieldEvidenceMatrix -and (!$BankClosure -or !$BackendJar -or $InputTurnsNative)) {
  throw 'FieldEvidenceMatrix requires BankClosure and a frozen backend jar, without native model mode.'
}
if($InputTurnsNative -and (!$BankClosure -or !$BackendJar -or !$MavenRepositoryPath -or !$env:OBS_P161_BANK_BUILD_PROOF)) {
  throw 'P161 native requires BankClosure, a frozen backend jar, isolated repository and explicit bank build proof.'
}
if($InputTurnsNative -and (Get-FileHash -LiteralPath $BackendJar).Hash.ToLowerInvariant() -cne $env:OBS_P161_BACKEND_SHA256) {
  throw 'P161 backend artifact fingerprint mismatch.'
}
if (-not $env:OBS_E2E_ADMIN_USERNAME -or -not $env:OBS_E2E_ADMIN_PASSWORD) {
  [Console]::Error.WriteLine('Set OBS_E2E_ADMIN_USERNAME and OBS_E2E_ADMIN_PASSWORD in this process. This script does not invent or store a password.')
  exit 2
}
if ($NativeReconciliation -and $JavaReliability) {
  throw 'Java reliability and Python native reconciliation are separate run modes.'
}
if ($BankClosure -and ($NativeReconciliation -or $JavaReliability -or $DeepAgentPlatform)) {
  throw 'BankClosure is a separate owned platform-fixture mode.'
}
if ($DeepAgentPlatform -and ($NativeReconciliation -or $JavaReliability -or $HostedJavaOnly)) {
  throw 'DeepAgent platform Trace/Replay is an independent Task6 mode.'
}
if ($DeepAgentPlatform -and (-not $DeepAgentPlatformRunRoot -or -not $MavenRepositoryPath -or $RedisPort -lt 1 -or $RedisPort -gt 65535)) {
  throw 'DeepAgentPlatform requires an owned run root, isolated Maven repository, and explicit Redis port.'
}

# 每轮保留独立库与证据；从不删除旧库/旧证据。
if ($BackendPort -eq $UiPort) { throw 'Backend/UI ports must be different.' }
foreach ($port in @($BackendPort, $UiPort)) {
  if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
    throw "Port $port is already in use. This runner will not stop an existing service."
  }
}
$runId = (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0,8)
if ($DeepAgentPlatform) {
  $deepAgentRoot = [System.IO.Path]::GetFullPath($DeepAgentPlatformRunRoot)
  $allowedDeepAgentRoot = [System.IO.Path]::GetFullPath((Join-Path $repoRoot 'tmp\test\java-deepagent-platform'))
  $allowedPrefix = $allowedDeepAgentRoot.TrimEnd('\') + '\'
  $deepAgentRootOwned = $deepAgentRoot.StartsWith($allowedPrefix, [StringComparison]::OrdinalIgnoreCase)
  $deepAgentRootExists = Test-Path -LiteralPath $deepAgentRoot -PathType Container
  if (-not $deepAgentRootOwned -or -not $deepAgentRootExists) {
    throw 'DeepAgentPlatformRunRoot must be an existing unique directory under tmp/test/java-deepagent-platform.'
  }
  $runId = Split-Path -Leaf $deepAgentRoot
  if ($runId -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$') { throw 'DeepAgent platform run id is invalid.' }
  $logDir = Join-Path $deepAgentRoot 'platform-stack'
  if (Test-Path -LiteralPath $logDir) { throw "DeepAgent platform stack directory already exists: $logDir" }
} else {
  $logDir = Join-Path $repoRoot "tmp\test\jiuwen-task6\$runId"
}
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
$env:OBS_REDIS_PORT = if ($DeepAgentPlatform) { "$RedisPort" } else { $env:OBS_REDIS_PORT }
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
$ownedTask6Processes = [System.Collections.Generic.List[object]]::new()
$redis = $null
$redisLog = Join-Path $logDir 'redis.log'
if ($DeepAgentPlatform) {
  $redisExe = (Get-Command redis-server.exe -ErrorAction Stop).Source
  if (Get-NetTCPConnection -State Listen -LocalPort $RedisPort -ErrorAction SilentlyContinue) {
    throw "Redis port $RedisPort is already in use; no existing process will be stopped."
  }
  $redisDir = Join-Path $logDir 'redis-data'
  New-Item -ItemType Directory -Path $redisDir -Force | Out-Null
  $redisConfig = Join-Path $logDir 'redis.conf'
  $redisConfigLines = @(
    'bind 127.0.0.1',
    "port $RedisPort",
    # The installed Redis 3.0 Windows build does not recognize protected-mode.
    # Its only listener is explicitly bound to loopback and the run is isolated.
    "dir $($redisDir.Replace('\', '/'))",
    'dbfilename deepagent-e2e.rdb',
    'appendonly no',
    'save ""',
    'daemonize no',
    'logfile ""'
  )
  [System.IO.File]::WriteAllLines($redisConfig, $redisConfigLines, [System.Text.UTF8Encoding]::new($false))
  $redis = Start-Process -FilePath $redisExe -ArgumentList @($redisConfig) -WorkingDirectory $logDir `
    -RedirectStandardOutput $redisLog -RedirectStandardError (Join-Path $logDir 'redis.err.log') `
    -PassThru -WindowStyle Hidden
  $redisCli = Join-Path (Split-Path -Parent $redisExe) 'redis-cli.exe'
  $redisReady = $false
  $redisDeadline = (Get-Date).AddSeconds(30)
  while ((Get-Date) -lt $redisDeadline) {
    if ($redis.HasExited) { throw "Owned Redis exited before readiness. See $redisLog" }
    $ping = & $redisCli -h 127.0.0.1 -p $RedisPort ping 2>$null
    if ($LASTEXITCODE -eq 0 -and ($ping -join '').Trim() -eq 'PONG') { $redisReady = $true; break }
    Start-Sleep -Milliseconds 250
  }
  if (-not $redisReady) { throw "Owned Redis did not become ready on loopback port $RedisPort." }
}
$corsOrigin = "http://127.0.0.1:$UiPort"
$mavenArgs = @(
  '-q', 'spring-boot:run', '-DskipTests',
  '-Dspring-boot.run.arguments=--management.server.port=0',
  "-Dspring-boot.run.jvmArguments=-Dapp.cors.allowed-origins=$corsOrigin"
)
if ($MavenRepositoryPath) {
  $mavenRepo = [System.IO.Path]::GetFullPath($MavenRepositoryPath)
  if (-not (Test-Path -LiteralPath $mavenRepo -PathType Container)) { throw 'Isolated Maven repository is missing.' }
  $mavenArgs = @("-Dmaven.repo.local=$mavenRepo") + $mavenArgs
}
if($BackendJar) {
  $backend = Start-Process -FilePath (Get-Command java -ErrorAction Stop).Source `
    -ArgumentList @("-Dapp.cors.allowed-origins=$corsOrigin",'-jar',[IO.Path]::GetFullPath($BackendJar),'--management.server.port=0') `
    -WorkingDirectory (Join-Path $repoRoot 'observability/backend') `
    -RedirectStandardOutput $backendLog -RedirectStandardError (Join-Path $logDir 'backend.err.log') -PassThru -WindowStyle Hidden
} else {
  $backend = Start-Process -FilePath $mvnCmd -ArgumentList $mavenArgs `
    -WorkingDirectory (Join-Path $repoRoot 'observability\backend') `
    -RedirectStandardOutput $backendLog -RedirectStandardError (Join-Path $logDir 'backend.err.log') `
    -PassThru -WindowStyle Hidden
}
$ui = $null

function Stop-Task6Processes {
  foreach ($entry in @(@{ name = 'task6-ui'; process = $ui }, @{ name = 'task6-backend'; process = $backend })) {
    $proc = $entry.process
    if ($proc) {
      $processPath = $null
      $processInfo = Get-CimInstance Win32_Process -Filter "ProcessId=$($proc.Id)" -ErrorAction SilentlyContinue
      if ($processInfo) { $processPath = $processInfo.ExecutablePath }
      $processSnapshot = @(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue)
      $ownedPids = [System.Collections.Generic.HashSet[int]]::new()
      [void]$ownedPids.Add([int]$proc.Id)
      $expanded = $true
      while ($expanded) {
        $expanded = $false
        foreach ($candidate in $processSnapshot) {
          $candidatePid = [int]$candidate.ProcessId
          $parentPid = [int]$candidate.ParentProcessId
          if ($ownedPids.Contains($parentPid) -and $ownedPids.Add($candidatePid)) { $expanded = $true }
        }
      }
      $processTree = @($processSnapshot | Where-Object { $ownedPids.Contains([int]$_.ProcessId) } | ForEach-Object {
        [ordered]@{
          pid = [int]$_.ProcessId
          parent_pid = [int]$_.ParentProcessId
          name = $_.Name
          path = $_.ExecutablePath
          creation_date = [string]$_.CreationDate
        }
      })
      if (-not $proc.HasExited) {
        & taskkill.exe /T /F /PID $proc.Id | Out-Null
        try { $proc.WaitForExit(10000) | Out-Null } catch { }
      }
      $remainingProcesses = @()
      foreach ($owned in $processTree) {
        $live = Get-CimInstance Win32_Process -Filter "ProcessId=$($owned.pid)" -ErrorAction SilentlyContinue
        $sameProcess = $live -and $live.Name -eq $owned.name -and [string]$live.CreationDate -eq [string]$owned.creation_date -and
          [string]::Equals([string]$live.ExecutablePath, [string]$owned.path, [StringComparison]::OrdinalIgnoreCase)
        if ($sameProcess) {
          $remainingProcesses += [int]$owned.pid
        }
      }
      $startedAt = $null
      try { $startedAt = $proc.StartTime.ToUniversalTime().ToString('o') } catch { }
      $ownedTask6Processes.Add([ordered]@{
        name = $entry.name
        pid = $proc.Id
        path = $processPath
        started_at = $startedAt
        stopped_at = (Get-Date).ToUniversalTime().ToString('o')
        process_tree = $processTree
        remaining_processes = $remainingProcesses
        remaining_count = $remainingProcesses.Count
        stop_verified = ($remainingProcesses.Count -eq 0)
      })
    }
  }
  if ($redis) {
    $redisExePath = [System.IO.Path]::GetFullPath($redisExe)
    $redisInfo = Get-CimInstance Win32_Process -Filter "ProcessId=$($redis.Id)" -ErrorAction SilentlyContinue
    $redisOwned = $false
    if ($redisInfo) {
      $redisOwned = [string]::Equals([System.IO.Path]::GetFullPath($redisInfo.ExecutablePath), $redisExePath, [StringComparison]::OrdinalIgnoreCase)
    }
    if ($redisOwned -and -not $redis.HasExited) {
      Stop-Process -Id $redis.Id -Force -ErrorAction SilentlyContinue
      try { $redis.WaitForExit(10000) | Out-Null } catch { }
    } elseif (-not $redisOwned -and -not $redis.HasExited) {
      Write-Warning 'Owned Redis PID/path identity changed; it was not force-stopped.'
    }
    $redisRemaining = $false
    $redisAfter = Get-CimInstance Win32_Process -Filter "ProcessId=$($redis.Id)" -ErrorAction SilentlyContinue
    $redisStillSameProcess = $redisAfter -and $redisOwned -and
      [string]::Equals([string]$redisAfter.ExecutablePath, $redisExePath, [StringComparison]::OrdinalIgnoreCase)
    if ($redisStillSameProcess) {
      $redisRemaining = $true
    }
    $redisStartedAt = $null
    try { $redisStartedAt = $redis.StartTime.ToUniversalTime().ToString('o') } catch { }
    $ownedTask6Processes.Add([ordered]@{
      name = 'task6-redis'
      pid = $redis.Id
      path = $redisExe
      started_at = $redisStartedAt
      stopped_at = (Get-Date).ToUniversalTime().ToString('o')
      process_tree = @([ordered]@{ pid = $redis.Id; parent_pid = $null; name = 'redis-server.exe'; path = $redisExe })
      remaining_processes = if ($redisRemaining) { @([int]$redis.Id) } else { @() }
      remaining_count = if ($redisRemaining) { 1 } else { 0 }
      stop_verified = -not $redisRemaining
    })
  }
  if ($DeepAgentPlatform) {
    $ownedTask6Processes | ConvertTo-Json -Depth 8 |
      Set-Content -LiteralPath (Join-Path $logDir 'task6-owned-processes.json') -Encoding utf8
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

  $h2Repository = if ($MavenRepositoryPath) { [System.IO.Path]::GetFullPath($MavenRepositoryPath) } else { Join-Path $env:USERPROFILE '.m2\repository' }
  $h2 = Get-ChildItem -Path (Join-Path $h2Repository 'com\h2database\h2') -Recurse -Filter 'h2-*.jar' -ErrorAction SilentlyContinue |
    Sort-Object FullName -Descending | Select-Object -First 1
  if (-not $h2) { throw 'H2 jar was not found under the local Maven repository. Run the backend build once so the dependency is cached.' }
  $env:OBS_E2E_H2_JAR = $h2.FullName
  $env:OBS_E2E_OWNED_RUN_ROOT = $logDir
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
  if ($DeepAgentPlatform) {
    $deepAgentFixture = Join-Path $repoRoot 'test\observability\fixtures\deepagent-platform-systems.sql'
    & java -cp $h2.FullName org.h2.tools.RunScript "-url" $jdbc "-user" "sa" "-script" $deepAgentFixture
    if ($LASTEXITCODE -ne 0) { throw 'DeepAgent temporary system/producer registration failed.' }
    $mapping = & java -cp $h2.FullName org.h2.tools.Shell '-url' $jdbc '-user' 'sa' '-sql' `
      "SELECT system_key, resource_service_names FROM obs_system WHERE system_key='deepagent-e2e'; SELECT producer, system_key FROM obs_system_producer WHERE producer='deepagent-e2e-producer'" 2>&1
    $mappingText = $mapping -join "`n"
    $mappingHasProducer = $mappingText.Contains('deepagent-e2e-producer')
    $mappingHasService = $mappingText.Contains('deepagent-egress-e2e')
    if ($LASTEXITCODE -ne 0 -or -not $mappingHasProducer -or -not $mappingHasService) {
      throw 'DeepAgent temporary system/producer mapping verification failed.'
    }
  }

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
    if ($BankClosure) {
      # Bind the mutation-capable fixture spec to this freshly launched stack.
      [ordered]@{
        runId=$runId; runRoot=$logDir; jdbc=$jdbc
        uiUrl=$env:OBS_UI_BASE_URL; backendUrl=$env:OBS_API_PROXY_TARGET
        backendPid=[int]$backend.Id; uiPid=[int]$ui.Id
      } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $logDir 'owned-launch-proof.json') -Encoding utf8
      & node test/observability/prepare-bank-closure-owned.mjs
      if ($LASTEXITCODE -ne 0) { throw 'Owned bank closure registration preparation failed.' }
      if($FieldEvidenceMatrix) {
        & npx playwright test --config playwright.config.mjs test/observability/e2e-jiuwen-field-evidence.spec.mjs --workers=1 --output $pwOutput
      } elseif($InputTurnsNative) {
        & node test/observability/jiuwen_p161_native_acceptance.mjs
      } else {
        & npx playwright test --config playwright.config.mjs test/observability/e2e-jiuwen-bank-owned-closure.spec.mjs --workers=1 --output $pwOutput
      }
    } elseif ($DeepAgentPlatform) {
      & pwsh -NoProfile -File (Join-Path $repoRoot 'test/observability/run-deepagent-platform-live.ps1') `
        -RunRoot $DeepAgentPlatformRunRoot -PlatformStackRoot $logDir `
        -MavenRepositoryPath $MavenRepositoryPath -AgentSolutionRoot $AgentSolutionRoot
    } elseif ($JavaReliability) {
      & pwsh -NoProfile -File (Join-Path $repoRoot 'scripts/observability/run-jiuwen-java-reliability-task6.ps1') -LogDir $logDir -JavaRoot $JavaRoot -HostedJar $HostedJavaJar -HostedOnly:$HostedJavaOnly
    } elseif ($NativeReconciliation) {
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
