#Requires -Version 7.4
<#
.SYNOPSIS
  启停 1119 的手机银行 Workflow Bank 手工验证栈。
.DESCRIPTION
  使用本机 11-30 已验制品及其对应源码；preflight 只读。start 每次建新运行目录，
  复制账户库与观测 H2，Spring RAG 和 Jiuwen 使用同一份账户副本。
  共享 RAG 沿用 1119 当前配置；聊天沿用已验的本地 Qwen 角色配置。
  -CandidateManifest 指定一次 Phase 1 冻结候选，启动两个独立的手机 UI 实例，
  分别代理到 Jiuwen 与 Spring AI。两实例使用同一手机 UI 源码。
#>
param(
  [ValidateSet('start', 'stop', 'restart', 'status', 'preflight')][string]$Action = 'start',
  [string]$CandidateManifest
)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).ProviderPath.Replace('\', '/')
$runRoot = "$repo/tmp/test/jiuwen-workflow-bank-manual"
$stateFile = "$runRoot/current.json"
$mobileUi = 'D:/GitHub/mobile-ai-bank-ui'
$bankBuild = "$repo/demo/mobile-bank-jiuwen-java/adapter/workflow-bank/target"
$archive = 'E:/CodexScratch/acceptance-1130-archive/demo-worktree-originals/tmp/test/runtime-evidence-1130'
$platformTools = 'D:/GitHub/mobile-ai-bank-demo/observability'
$ports = @(9090, 9092, 4317, 4318, 4319, 9464, 13133, 9091, 18085, 18090, 8765, 5187)
$obsUrl = 'http://127.0.0.1:9090'
$bankUrl = 'http://127.0.0.1:18090'
$bankSystem = 'mobile-bank-jiuwen-java'
$bankProducer = 'mobile-bank-jiuwen-java-workflow'
$springSystem = 'mbank-demo'
$springProducer = 'mobile-ai-bank-agent'

function Get-RequiredFile([string]$Path, [string]$Sha256 = '') {
  $file = Get-Item -LiteralPath $Path -ErrorAction Stop
  if ($file.PSIsContainer) { throw "要求文件：$Path" }
  if ($Sha256 -and (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash -ne $Sha256) {
    throw "候选制品 SHA-256 不符：$Path"
  }
  return $file.FullName.Replace('\', '/')
}

function Assert-Bundle($Bundle) {
  if (!$Bundle.files -or !$Bundle.files.Contains('index.html')) {
    throw "候选页面清单缺少入口：$($Bundle.path)"
  }
  $directory = (Resolve-Path -LiteralPath $Bundle.path).ProviderPath
  foreach ($name in $Bundle.files.Keys) {
    if ($Bundle.files[$name] -notmatch '^[0-9A-Fa-f]{64}$') { throw "候选页面文件缺少 SHA-256：$name" }
    $null = Get-RequiredFile (Join-Path $directory $name) $Bundle.files[$name]
  }
  $count = [System.IO.Directory]::GetFiles($directory, '*', 'AllDirectories').Count
  if ($count -ne $Bundle.files.Count) { throw "候选页面目录含未登记文件：$directory" }
}

function Assert-SourceMatch([string]$Root, [string]$Commit, [string[]]$Paths) {
  git -C $Root diff --quiet $Commit -- @Paths
  if ($LASTEXITCODE -ne 0) { throw "源码与已验制品基线 $Commit 不一致：$Root。请先重新构建并核收对应制品。" }
  $extra = @(git -C $Root ls-files --others --exclude-standard -- @Paths)
  if ($LASTEXITCODE -ne 0 -or $extra.Count) { throw "发现尚未进入制品的相关源文件：$Root" }
}

function Assert-PortsFree([int[]]$Owned = @()) {
  $busy = @(Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
    Where-Object { $_.LocalPort -in $ports -and $_.OwningProcess -notin $Owned } |
    Select-Object LocalPort, OwningProcess -Unique)
  if ($busy.Count) {
    throw ('手工栈端口已被其他进程占用：' + (($busy | ForEach-Object { "$($_.LocalPort)/PID $($_.OwningProcess)" }) -join '，'))
  }
}

function Get-RecordedProcesses($State) {
  foreach ($entry in $State.processes) {
    $proc = Get-Process -Id $entry.pid -ErrorAction SilentlyContinue
    if (!$proc) { continue }
    if ($proc.Path -ne $entry.path -or $proc.StartTime.ToUniversalTime().Ticks -ne [long]$entry.startTicks) {
      if ($State.phase -eq 'STOPPED') { continue }
      throw "PID $($entry.pid) 的所有权已经改变，保留状态记录。"
    }
    $proc
  }
}

function Save-State {
  $pending = "$stateFile.pending"
  $state | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $pending -Encoding utf8
  Move-Item -LiteralPath $pending -Destination $stateFile -Force
}

function Start-LocalService(
  [string]$Name, [string]$Executable, [string[]]$Arguments,
  [string]$WorkingDirectory, [hashtable]$Environment,
  [string]$HealthUrl, [int]$TimeoutSeconds = 90
) {
  $resolvedExecutable = (Get-Item -LiteralPath $Executable -ErrorAction Stop).FullName
  $quoted = $Arguments | ForEach-Object { if ($_ -match '\s') { '"' + $_ + '"' } else { $_ } }
  $proc = Start-Process -FilePath $resolvedExecutable -ArgumentList $quoted -WorkingDirectory $WorkingDirectory `
    -Environment $Environment -WindowStyle Hidden -PassThru `
    -RedirectStandardOutput "$run/$Name.out.log" -RedirectStandardError "$run/$Name.err.log"
  $actual = Get-Process -Id $proc.Id -ErrorAction Stop
  $processEntry = @{
    name = $Name; pid = $proc.Id; path = $resolvedExecutable
    startTicks = $actual.StartTime.ToUniversalTime().Ticks
    startedAtUtc = $actual.StartTime.ToUniversalTime().ToString('o')
    workingDirectory = $WorkingDirectory; healthUrl = $HealthUrl
  }
  $payloadIndex = [Array]::IndexOf($Arguments, '-jar')
  if ($payloadIndex -lt 0) { $payloadIndex = [Array]::IndexOf($Arguments, '--outDir') }
  if ($payloadIndex -ge 0) { $processEntry.artifactPath = $Arguments[$payloadIndex + 1] }
  $state.processes += $processEntry
  Save-State
  $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
  $port = ([uri]$HealthUrl).Port
  while ([DateTime]::UtcNow -lt $deadline) {
    if ($proc.HasExited) { throw "$Name 已退出，查阅 $run/$Name.err.log" }
    $listener = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue |
      Where-Object OwningProcess -eq $proc.Id
    if ($listener) {
      try {
        $response = Invoke-WebRequest -Uri $HealthUrl -NoProxy -TimeoutSec 3 -MaximumRedirection 0 -SkipHttpErrorCheck
        $ready = $response.StatusCode -eq 200
        if ($ready -and $HealthUrl -like '*/actuator/health*') {
          $healthJson = $response.Content
          if ($healthJson -is [byte[]]) { $healthJson = [Text.Encoding]::UTF8.GetString($healthJson) }
          $ready = ($healthJson | ConvertFrom-Json).status -eq 'UP'
        }
        if ($ready) {
          $running = Get-CimInstance Win32_Process -Filter "ProcessId=$($proc.Id)"
          if ($running.ExecutablePath -ne $resolvedExecutable) { throw "$Name 进程可执行文件路径未核对。" }
          if ($processEntry.artifactPath) {
            $commandLine = $running.CommandLine
            if (!$commandLine -or !$commandLine.Contains($processEntry.artifactPath, [StringComparison]::OrdinalIgnoreCase)) {
              throw "$Name 进程装载路径未核对。"
            }
            $processEntry.artifactPathVerified = $true
            Save-State
          }
          Write-Host "[READY] $Name $HealthUrl"
          return
        }
      } catch { }
    }
    Start-Sleep -Milliseconds 500
  }
  throw "$Name 就绪超时，查阅 $run/$Name.out.log 和 $run/$Name.err.log"
}

$previous = if (Test-Path -LiteralPath $stateFile) { Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json }
if ($Action -eq 'status') {
  if (!$previous) { Write-Output 'STOPPED: 尚无 Workflow Bank 手工栈记录。'; exit 0 }
  $live = @(Get-RecordedProcesses $previous)
  Write-Output "phase=$($previous.phase) alive=$($live.Count)/$(@($previous.processes).Count) run=$($previous.run)"
  if ($previous.phase -eq 'READY' -and $live.Count -ne @($previous.processes).Count) { exit 2 }
  exit 0
}

if ($Action -ne 'stop') {
  $inputs = $repo
  $registryLocation = $null
  if ($CandidateManifest) {
    $candidate = Get-Content -LiteralPath (Get-RequiredFile $CandidateManifest) -Raw | ConvertFrom-Json -AsHashtable
    if ((git -C $repo rev-parse HEAD) -ne $candidate.sourceCommit) {
      throw '候选源码与冻结清单不符。'
    }
    if (git -C $repo status --porcelain) { throw '候选源码树有未收录的文件。' }
    $mobileUi = $candidate.phoneSource
    if ((git -C $mobileUi rev-parse HEAD) -ne $candidate.phoneCommit -or (git -C $mobileUi status --porcelain)) {
      throw '手机 UI 源码与冻结清单不符。'
    }
    $inputs = $candidate.localInputRoot
    $ports += 5188
    $obsSha = $candidate.artifacts.platform.sha256
    $springSha = $candidate.artifacts.spring.sha256
    $bankSha = $candidate.artifacts.jiuwen.sha256
    if (@($obsSha, $springSha, $bankSha).Where({ $_ -notmatch '^[0-9A-Fa-f]{64}$' }).Count) {
      throw '候选清单缺少 Java 制品 SHA-256。'
    }
    $obsJar = Get-RequiredFile $candidate.artifacts.platform.path $obsSha
    $springJar = Get-RequiredFile $candidate.artifacts.spring.path $springSha
    $bankJar = Get-RequiredFile $candidate.artifacts.jiuwen.path $bankSha
    $stageRoot = Split-Path -Parent $springJar
    $stageManifest = Join-Path $stageRoot 'stage-manifest.json'
    if ($candidate.artifacts.bankStage -or (Test-Path -LiteralPath $stageManifest)) {
      $stageSha = $candidate.artifacts.bankStage.sha256
      if ($stageSha -notmatch '^[0-9A-Fa-f]{64}$') { throw '银行套件缺少冻结清单 SHA-256。' }
      $stage = Get-Content -Raw -LiteralPath (Get-RequiredFile $stageManifest $stageSha) | ConvertFrom-Json -AsHashtable
      if ($stage.artifacts['spring-bank.jar'].sha256 -ne $springSha -or
          $stage.artifacts['workflow-bank.jar'].sha256 -ne $bankSha) { throw '银行套件与候选 JAR 不一致。' }
      $registry = 'config/bank-routing-registry.yml'
      $skillFiles = @($stage.artifacts.Keys | Where-Object { $_ -like 'skills/*' })
      if (!$skillFiles.Count) { throw '银行套件缺少技能。' }
      foreach ($file in @($registry) + $skillFiles) {
        $sha = $stage.artifacts[$file].sha256
        if ($sha -notmatch '^[0-9A-Fa-f]{64}$' -or $file -match '(^|/)\.\.(/|$)|[\\:]') { throw "银行套件文件无效：$file" }
        $null = Get-RequiredFile (Join-Path $stageRoot $file) $sha
      }
      $registryLocation = ',' + ([uri](Get-RequiredFile (Join-Path $stageRoot $registry))).AbsoluteUri
    }
    Assert-Bundle $candidate.artifacts.platformUi
    Assert-Bundle $candidate.artifacts.jiuwenUi
    Assert-Bundle $candidate.artifacts.springUi
  } else {
    $obsSha = '5C2C99D173DF1FC75131920245A93B5781CB493DDBA9B2BA1CD63E40670EE69D'
    $springSha = '01A3FB0434AA89FF2EBF5C54AA6EE8BE51C45DA49CF36CE3535BC825CB166370'
    $obsJar = Get-RequiredFile "$repo/observability/backend/target/observability-backend-0.1.0-SNAPSHOT.jar" $obsSha
    $springJar = Get-RequiredFile "$archive/build-spring/mobile-ai-demo-0.0.1-SNAPSHOT.jar" $springSha
    $bankJar = Get-RequiredFile "$bankBuild/workflow-bank-0.1.2-jiuwen-upgrade-1130-01.jar"
    $bankSha = (Get-FileHash -LiteralPath $bankJar -Algorithm SHA256).Hash
    Assert-SourceMatch $repo 'b87c0c3' @('observability/backend/src/main', 'observability/backend/pom.xml', 'observability/frontend/src', 'observability/frontend/package-lock.json')
    Assert-SourceMatch $repo '190d471' @('src/main', 'pom.xml', 'adapters', ':(exclude)src/main/resources/application.yml')
    Assert-SourceMatch $mobileUi 'd1f34a9' @('src', 'package-lock.json', 'vite.config.ts')
  }
  $sourceH2 = Get-RequiredFile 'E:/worktree/1101/agent-runtime/wave5-parity-1130-01/h2/observability.mv.db'
  $accountSource = Get-RequiredFile "$inputs/tmp/test/a4-product-catalog-20261125/customer_risk_candidate.db"
  $localConfig = Get-RequiredFile "$inputs/config/application-local.yml"
  $collector = Get-RequiredFile "$platformTools/otelcol-contrib.exe"
  $prometheus = Get-RequiredFile "$platformTools/prometheus-3.14.0.windows-386/prometheus.exe"
  $javaAgent = Get-RequiredFile "$platformTools/opentelemetry-javaagent.jar"
  $promConfig = Get-RequiredFile "$repo/observability/prometheus/prometheus.yml"
  $collectorConfig = Get-RequiredFile "$repo/observability/otel-collector/config-demo.yaml"
  $springToolCollectorConfig = Get-RequiredFile "$repo/observability/otel-collector/config-demo-spring-tool-metrics.yaml"
  $obsVite = Get-RequiredFile "$repo/observability/frontend/node_modules/vite/bin/vite.js"
  $phoneVite = Get-RequiredFile "$mobileUi/node_modules/vite/bin/vite.js"
  $java = (Get-Command java.exe).Source
  $node = (Get-Command node.exe).Source

  $ingestRef = Get-Content -LiteralPath (Get-RequiredFile "$env:LOCALAPPDATA/Codex/private-runs/all-ingest-live-1127/ingest-reference.json") -Raw | ConvertFrom-Json
  $ingestToken = [string]$ingestRef.OBS_INGEST_TOKEN
  $ragToken = [IO.File]::ReadAllText((Get-RequiredFile "$inputs/tmp/test/java-core-e2e-20261125/bank-shared-rag-token-0236.txt")).Trim()
  $window = Get-Content -LiteralPath (Get-RequiredFile "$inputs/tmp/test/agent2-run001-dual-stack-1126/r4-window-pack-01/window-manifest.json") -Raw | ConvertFrom-Json
  $overlay = Get-Content -LiteralPath (Get-RequiredFile $window.platformOverlayReference) -Raw | ConvertFrom-Json -AsHashtable
  $overlay.management = @{ endpoint = @{ health = @{ probes = @{ enabled = $true } } } }
  if ($candidate) {
    $springKey = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $bankKey = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $springTimingKey = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $bankTimingKey = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    if (!$overlay.observability) { $overlay.observability = @{} }
    $overlay.observability['bound-interaction'] = @{
      enabled = $true
      keys = @{ springparity = $springKey; jiuwenparity = $bankKey }
      issuers = @{
        springparity = @{ 'system-key' = $springSystem; producer = $springProducer }
        jiuwenparity = @{ 'system-key' = $bankSystem; producer = $bankProducer }
      }
    }
    $overlay.observability['client-timing'] = @{
      enabled = $true
      keys = @{ springtiming = $springTimingKey; jiuwentiming = $bankTimingKey }
      issuers = @{
        springtiming = @{ 'system-key' = $springSystem; producer = $springProducer }
        jiuwentiming = @{ 'system-key' = $bankSystem; producer = $bankProducer }
      }
    }
  }
  $modelValues = @{}
  foreach ($line in [IO.File]::ReadAllLines((Get-RequiredFile 'E:/LLM-KEY/ali key.md'))) {
    if ($line -match '^\s*(model-name|base-url|api-key)\s*:\s*(.+?)\s*$') { $modelValues[$Matches[1]] = $Matches[2] }
  }
  if (!$ingestToken.Trim() -or !$ragToken -or !$modelValues['api-key'] -or !$modelValues['model-name'] -or !$modelValues['base-url']) {
    throw '本机启动缺少已登记的采集、RAG 或模型配置引用。'
  }
  $modelUri = [uri]$modelValues['base-url']
  if ($modelUri.Scheme -ne 'https' -or $modelUri.UserInfo -or $modelUri.Query -or $modelUri.Fragment) { throw '本机聊天模型端点配置不符合启动约定。' }
  $modelRole = @{ 'base-url' = $modelUri.AbsoluteUri.TrimEnd('/'); 'api-key' = $modelValues['api-key']; model = $modelValues['model-name'] }
  $roles = @{}
  foreach ($role in @('domain', 'context', 'intent', 'param-extract', 'chat', 'wealth-interpret')) { $roles[$role] = $modelRole }
  if ($candidate) {
    foreach ($role in @('decompose', 'orch-planner', 'orch', 'wealth-purchase', 'wealth-recommend')) { $roles[$role] = $modelRole }
  }
  $modelJson = @{ models = $roles } | ConvertTo-Json -Depth 5 -Compress
  if ($Action -eq 'preflight') {
    Assert-PortsFree
    Write-Output 'PREFLIGHT_OK: 源码、三个制品 SHA、配置引用和端口检查通过。'
    exit 0
  }
}

[IO.Directory]::CreateDirectory($runRoot) | Out-Null
$lock = [IO.File]::Open("$runRoot/control.lock", 'OpenOrCreate', 'ReadWrite', 'None')
try {
  $previous = if (Test-Path -LiteralPath $stateFile) { Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json -AsHashtable }
  $old = @(if ($previous) { Get-RecordedProcesses $previous })
  if ($Action -eq 'restart') { Assert-PortsFree -Owned @($old.Id | Where-Object { $_ }) }
  if ($Action -in @('stop', 'restart') -and $previous) {
    $state = $previous
    for ($i = $old.Count - 1; $i -ge 0; $i--) {
      Stop-Process -InputObject $old[$i] -ErrorAction Stop
      $old[$i].WaitForExit(5000) | Out-Null
    }
    $state.phase = 'STOPPED'
    Save-State
  }
  if ($Action -eq 'stop') { Write-Output 'STOPPED: Workflow Bank 手工栈。'; exit 0 }

  Assert-PortsFree
  $run = "$runRoot/run-$(Get-Date -Format 'yyyyMMdd-HHmmss-fff')"
  foreach ($d in @('h2', 'prom', 'spring', 'bank', 'p05')) { [IO.Directory]::CreateDirectory("$run/$d") | Out-Null }
  $accountDb = "$run/demo-customer.sqlite"
  foreach ($copy in @(@{from=$sourceH2; to="$run/h2/observability.mv.db"}, @{from=$accountSource; to=$accountDb})) {
    $hash = (Get-FileHash -LiteralPath $copy.from).Hash
    [IO.File]::Copy($copy.from, $copy.to, $false)
    if ((Get-FileHash -LiteralPath $copy.to).Hash -ne $hash) { throw "数据库副本未通过校验：$($copy.to)" }
  }
  $runCollector = "$run/collector.yaml"
  [IO.File]::WriteAllText($runCollector, [IO.File]::ReadAllText($collectorConfig).Replace('0.0.0.0:', '127.0.0.1:'))
  $runSpringToolCollector = "$run/collector-spring-tool-metrics.yaml"
  Copy-Item -LiteralPath $springToolCollectorConfig -Destination $runSpringToolCollector
  $state = @{
    collectorConfigs = @(
      @{ path = $runCollector; sha256 = (Get-FileHash -LiteralPath $runCollector).Hash }
      @{ path = $runSpringToolCollector; sha256 = (Get-FileHash -LiteralPath $runSpringToolCollector).Hash }
    )
    phase = 'STARTING'; run = $run; processes = @(); bankSha = $bankSha; platformSha = $obsSha; springSha = $springSha
    sourceCommit = $candidate.sourceCommit; phoneCommit = $candidate.phoneCommit
    sourceH2Sha = (Get-FileHash -LiteralPath $sourceH2).Hash
    sourceAccountSha = (Get-FileHash -LiteralPath $accountSource).Hash
    accounts = $accountDb; sharedRag = 'http://127.0.0.1:18085/internal/bank/product-knowledge'
  }
  Save-State

  $platformEnv = @{
    HTTP_PROXY=$null; HTTPS_PROXY=$null; ALL_PROXY=$null
    OBS_BACKEND_BIND_ADDRESS='127.0.0.1'; SERVER_PORT='9090'; OBS_DEMO_SEED_SYSTEMS='true'
    MANAGEMENT_SERVER_ADDRESS='127.0.0.1'; MANAGEMENT_SERVER_PORT='9092'
    SPRING_DATASOURCE_URL="jdbc:h2:file:$run/h2/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
    SPRING_DATASOURCE_USERNAME='sa'; SPRING_DATASOURCE_PASSWORD=''
    OBS_INGEST_TOKEN=$ingestToken; OBS_INGEST_SYSTEMS='ALL'
    OBS_METRIC_QUERY_SOURCE='prometheus'; OBS_PROMETHEUS_ENABLED='true'; OBS_PROMETHEUS_URL='http://127.0.0.1:9091'
    OBS_AI_INSIGHTS_ENABLED='true'; SPRING_DATA_REDIS_HOST='127.0.0.1'; SPRING_DATA_REDIS_PORT='1'
    MANAGEMENT_HEALTH_REDIS_ENABLED='false'; SPRING_APPLICATION_JSON=($overlay | ConvertTo-Json -Depth 12 -Compress)
  }
  Start-LocalService 'platform-api' $java @('-jar', $obsJar) $run $platformEnv 'http://127.0.0.1:9092/actuator/health/readiness' 120
  . (Join-Path $PSScriptRoot 'IngestLaunchPreflight.ps1')
  Assert-IngestBackendCredential -BackendUri $obsUrl -Token $ingestToken | Out-Null
  Start-LocalService 'collector' $collector @("--config=file:$runCollector", "--config=file:$runSpringToolCollector") $run @{
    OBS_INGEST_TOKEN=$ingestToken; HTTP_PROXY=$null; HTTPS_PROXY=$null; ALL_PROXY=$null
  } 'http://127.0.0.1:13133/health'
  Start-LocalService 'prometheus' $prometheus @(
    "--config.file=$promConfig", '--web.listen-address=127.0.0.1:9091', "--storage.tsdb.path=$run/prom"
  ) "$repo/observability/prometheus" @{} 'http://127.0.0.1:9091/-/ready'

  $telemetryEnv = @{
    HTTP_PROXY=$null; HTTPS_PROXY=$null; ALL_PROXY=$null
    SPRING_APPLICATION_JSON=$modelJson; OBS_INGEST_TOKEN=$ingestToken
    OTEL_EXPORTER_OTLP_LOGS_ENDPOINT="$obsUrl/v1/logs"; OTEL_EXPORTER_OTLP_LOGS_PROTOCOL='http/protobuf'
    OTEL_EXPORTER_OTLP_LOGS_HEADERS="Authorization=Bearer $ingestToken"
  }
  $springEnv = $telemetryEnv + @{
    BANK_SHARED_RAG_TOKEN=$ragToken
    APP_PROJECT_ROOT=$repo; WORKFLOW_BANK_ACCOUNT_DB=$accountDb; PYTHONDONTWRITEBYTECODE='1'
    OTEL_SDK_DISABLED='false'; OTEL_SERVICE_NAME=$springProducer
    OTEL_RESOURCE_ATTRIBUTES="system_key=$springSystem,producer.id=$springProducer"
    OTEL_EXPORTER_OTLP_ENDPOINT='http://127.0.0.1:4318'; OTEL_EXPORTER_OTLP_PROTOCOL='http/protobuf'
    OTEL_TRACES_EXPORTER='otlp'; OTEL_METRICS_EXPORTER='otlp'; OTEL_LOGS_EXPORTER='otlp'
    OTEL_EXPORTER_OTLP_METRICS_ENDPOINT='http://127.0.0.1:4319/v1/metrics'
    OTEL_EXPORTER_OTLP_METRICS_PROTOCOL='http/protobuf'; OTEL_METRIC_EXPORT_INTERVAL='10000'
    OTEL_INSTRUMENTATION_OPENTELEMETRY_API_ENABLED='true'; OTEL_INSTRUMENTATION_MICROMETER_ENABLED='false'
    OTEL_PROPAGATORS='tracecontext,baggage'; OTEL_INSTRUMENTATION_RUNTIME_TELEMETRY_ENABLED='false'
  }
  if ($candidate) {
    $springEnv.BANK_INTERACTION_KEY_ID = 'springparity'
    $springEnv.BANK_INTERACTION_KEY = $springKey
    $springEnv.BANK_CLIENT_TIMING_KEY_ID = 'springtiming'
    $springEnv.BANK_CLIENT_TIMING_KEY = $springTimingKey
  }
  if ($registryLocation) {
    foreach ($file in $skillFiles) {
      $destination = Join-Path "$run/spring" $file
      [IO.Directory]::CreateDirectory((Split-Path -Parent $destination)) | Out-Null
      Copy-Item -LiteralPath (Join-Path $stageRoot $file) -Destination $destination
      $null = Get-RequiredFile $destination $stage.artifacts[$file].sha256
    }
  }
  $springArgs = @(
    "-javaagent:$javaAgent", '-Djava.net.useSystemProxies=false', '-jar', $springJar,
    '--server.address=127.0.0.1', '--server.port=18085', '--spring.profiles.active=local',
    "--spring.config.additional-location=optional:file:///$inputs/config/,optional:file:///$repo/src/main/resources/$registryLocation",
    "--spring.config.import=optional:file:///$localConfig", "--memory.sqlite.url=jdbc:sqlite:$run/spring/memory.db",
    "--workflow.bank.product-catalog.db=$accountDb", "--workflow.bank.account.db=$accountDb",
    '--bank.shared-rag.enabled=true', '--rag.enabled=true', "--observability.session.backend-url=$obsUrl",
    '--management.otlp.metrics.export.url=http://127.0.0.1:4318/v1/metrics', '--management.otlp.metrics.export.step=10s'
  )
  if ($candidate) {
    $springArgs += @('--memory.storage.hot=IN_MEMORY', '--spring.data.redis.port=1',
      '--management.health.redis.enabled=false')
  }
  Start-LocalService 'spring-rag' $java $springArgs "$run/spring" $springEnv 'http://127.0.0.1:18085/actuator/health' 150

  $bankEnv = $telemetryEnv + @{
    WORKFLOW_BANK_INGEST_TOKEN=$ingestToken; WORKFLOW_BANK_ACCOUNT_DB=$accountDb
    WORKFLOW_BANK_ACCOUNT_CUSTOMER='沈砚'; WORKFLOW_BANK_ACCOUNT_DEFAULT_ACCOUNT='ACC_SHEN_01'
    WORKFLOW_BANK_TRACE_SENDER_RUN=(Split-Path -Leaf $run); WORKFLOW_BANK_TRACE_SENDER_SCOPE='DEMO'
    WORKFLOW_BANK_TRACE_SENDER_JOURNAL="$run/trace-sender.jsonl"
    WORKFLOW_BANK_SHARED_RAG_URL='http://127.0.0.1:18085/internal/bank/product-knowledge'
    WORKFLOW_BANK_SHARED_RAG_TOKEN=$ragToken; OBS_DEMO_REASONING_PERSIST_RAW='false'
  }
  if ($candidate) {
    $bankEnv.BANK_INTERACTION_KEY_ID = 'jiuwenparity'
    $bankEnv.BANK_INTERACTION_KEY = $bankKey
    $bankEnv.BANK_CLIENT_TIMING_KEY_ID = 'jiuwentiming'
    $bankEnv.BANK_CLIENT_TIMING_KEY = $bankTimingKey
  }
  $bankArgs = @(
    "-Dworkflow.bank.account.db=$accountDb", '-Djava.net.useSystemProxies=false', '-jar', $bankJar,
    "--spring.config.additional-location=file:$repo/src/main/resources/,file:$inputs/config/$registryLocation", '--spring.profiles.active=local',
    '--spring.main.sources=com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.logs.JavaExecutionLogAutoConfiguration',
    '--openjiuwen.service.otel.logs.enabled=true', "--openjiuwen.service.otel.service-name=$bankProducer",
    "--spring.application.name=$bankProducer", '--server.address=127.0.0.1', '--server.port=18090',
    "--workflow.bank.data-dir=$run/bank", "--workflow.bank.closure-fingerprint=$bankSha",
    "--workflow.bank.p05-evidence-dir=$run/p05", '--workflow.bank.execution-mode=agent', '--workflow.bank.owner-registered=true',
    "--workflow.bank.platform-base-url=$obsUrl", '--workflow.bank.otlp.endpoint=http://127.0.0.1:4317',
    '--workflow.bank.trace.sample-rate=1.0', '--workflow.bank.input-execution.observation-enabled=true',
    '--workflow.bank.business-result-capture.enabled=true', '--bank.business-result.recommendation-v1-enabled=true',
    '--workflow.bank.logs.enabled=true', '--workflow.bank.session-observation.enabled=true',
    '--workflow.bank.local-demo.business-enabled=false', '--bank.provider-stream-message.enabled=true',
    '--bank.provider-stream-message.transfer-budget-ms=40000',
    '--workflow.bank.model.api-base=${models.chat.base-url}', '--workflow.bank.model.api-key=${models.chat.api-key}',
    '--workflow.bank.model.name=${models.chat.model}', '--workflow.bank.model.enable-thinking=false',
    '--models.thinking.roles.param-extract=false', '--models.thinking.roles.wealth-interpret=false',
    '--workflow.bank.genai-metrics.enabled=true', '--workflow.bank.native-metrics.enabled=true',
    '--workflow.bank.server-turn-metrics.enabled=true', '--logging.level.root=WARN'
  )
  $meterSources = [ordered]@{
    'bank.genai-metrics'='GENAI_MODEL_V1'
    'bank.native-metrics'='BANK_AGENT_TOOL_V1'
    'workflow.bank.server-turn-metrics'='WORKFLOW_SERVER_TURN_V1'
  }
  foreach ($prefix in $meterSources.Keys) {
    $bankArgs += @(
      "--$prefix.source-version=$($meterSources[$prefix])", "--$prefix.system-key=$bankSystem",
      "--$prefix.service-name=$bankProducer", "--$prefix.producer-id=$bankProducer",
      "--$prefix.endpoint=http://127.0.0.1:4318/v1/metrics"
    )
    if ($prefix -ne 'bank.genai-metrics') {
      $bankArgs += @("--$prefix.interval-ms=10000", "--$prefix.freshness-ms=30000", "--$prefix.timeout-ms=5000")
    }
  }
  $infoUrl = "$bankUrl/api/jiuwen/workflow-bank/runtime-info"
  Start-LocalService 'workflow-bank' $java $bankArgs $repo $bankEnv $infoUrl 150
  $info = Invoke-RestMethod -Uri $infoUrl -NoProxy -TimeoutSec 5
  if (!$info.ready -or !$info.owner_registered -or !$info.trace_enabled -or !$info.session_delivery_enabled -or
      $info.system_key -ne $bankSystem -or $info.producer -ne $bankProducer -or $info.closure_fingerprint -ne $bankSha) {
    throw 'Workflow Bank runtime-info 与已验制品或观测绑定不一致。'
  }
  $info | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath "$run/runtime-info.json" -Encoding utf8
  $platformUiArgs = @($obsVite, '--host', '127.0.0.1', '--port', '8765', '--strictPort')
  $bankUiArgs = @($phoneVite, '--host', '127.0.0.1', '--port', '5187', '--strictPort')
  if ($candidate) {
    $platformUiArgs = @($obsVite, 'preview', '--host', '127.0.0.1', '--port', '8765', '--strictPort',
      '--outDir', $candidate.artifacts.platformUi.path)
    $bankUiArgs = @($phoneVite, 'preview', '--host', '127.0.0.1', '--port', '5187', '--strictPort',
      '--outDir', $candidate.artifacts.jiuwenUi.path)
  }
  Start-LocalService 'platform-ui' $node $platformUiArgs "$repo/observability/frontend" @{
    OBS_UI_PORT='8765'; OBS_API_PROXY_TARGET=$obsUrl
  } 'http://127.0.0.1:8765/'
  Start-LocalService 'mobile-ui' $node $bankUiArgs $mobileUi @{
    VITE_BACKEND_HOST='127.0.0.1'; VITE_BACKEND_PORT='18090'; VITE_API_PATH='/api/jiuwen/workflow-bank/chat'; VITE_OBS_TARGET=$obsUrl
  } 'http://127.0.0.1:5187/'
  if ($candidate) {
    Start-LocalService 'mobile-ui-spring' $node @(
      $phoneVite, 'preview', '--host', '127.0.0.1', '--port', '5188', '--strictPort',
      '--outDir', $candidate.artifacts.springUi.path
    ) $mobileUi @{
      VITE_BACKEND_HOST='127.0.0.1'; VITE_BACKEND_PORT='18085'; VITE_API_PATH='/api/bank/chat'; VITE_OBS_TARGET=$obsUrl
    } 'http://127.0.0.1:5188/'
    Write-Output 'Spring AI 手机银行：http://127.0.0.1:5188'
  }
  $state.phase = 'READY'
  Save-State
  Write-Output "手机银行：http://127.0.0.1:5187  观测平台：http://127.0.0.1:8765"
  Write-Output "共享 RAG 的 Spring HTTP 已就绪，向量索引状态以启动日志为准。日志：$run"
} catch {
  if ($state -and $state.phase -eq 'STARTING') {
    $state.phase = 'FAILED'
    Save-State
  }
  throw
} finally {
  $lock.Dispose()
}
