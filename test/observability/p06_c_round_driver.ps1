# P06 C 段单轮 driver：启动并确认就绪 -> 真实请求 -> 等待导出与落库 -> 四层绑定判决。
# 本 driver 只按本轮登记表启动/回收自有进程；不 kill 外来进程。
# 每层就绪 = 声明端口的监听 PID 归属本层登记 PID + 该层自身应用就绪信号；"进程还在"不是判据。

param(
  [Parameter(Mandatory)][string]$ReleaseId,
  [Parameter(Mandatory)][string]$RunId,
  [string]$AdapterScope = 'bank.native-execution',
  [string]$SourceBaselinePath = '',
  [int]$FlushWaitSeconds = 20,
  [int]$IngestWaitSeconds = 120
)

$ErrorActionPreference = 'Stop'
$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$release = Join-Path $repo ("tmp/test/releases/" + $ReleaseId)
$manifestPath = Join-Path $release 'manifest.json'
$allowedRoot = Join-Path $repo 'tmp/test/p06c-round'
$runDir = Join-Path $allowedRoot $RunId
$evidence = Join-Path $repo ("docs/tests/observability/evidence/" + $RunId)
if (Test-Path -LiteralPath $runDir) { throw "refusing to reuse run directory: $runDir" }
if (Test-Path -LiteralPath $evidence) { throw "refusing to reuse evidence directory: $evidence" }

. (Join-Path $repo 'test/observability/p06_run_resource.ps1')
. (Join-Path $repo 'test/observability/p06_span_layer_launch.ps1')
. (Join-Path $repo 'test/observability/p06_evidence_bind.ps1')
. (Join-Path $repo 'test/observability/p06_round_verdict.ps1')
. (Join-Path $repo 'scripts/observability/jiuwen-bank-artifacts.ps1')

$java = (Get-Command java).Source
$python = (Get-Command python).Source
$token = (Get-Content -LiteralPath (Join-Path $repo 'observability/backend/data/obs-ingest-token.txt') -Raw).Trim()
if ($token.Length -lt 16) { throw 'ingest token missing' }

$manifestCheck = Test-P06FreezeManifest -ManifestPath $manifestPath
if ($manifestCheck.Verdict -ne 'PASS') { throw ("manifest {0}: {1}" -f $manifestCheck.Reason, $manifestCheck.Detail) }
$m = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json

# The frozen baseline is produced by the freeze step and only read here. This driver never
# creates one: re-hashing inputs each round is exactly what the gate must not accept.
$baselinePath = $SourceBaselinePath
if ([string]::IsNullOrWhiteSpace($baselinePath) -and ($m.PSObject.Properties.Name -contains 'executionInputsBaseline') -and $m.executionInputsBaseline) {
  $declared = $m.executionInputsBaseline
  $baselinePath = if ($declared -is [string]) { [string]$declared } else { [string]$declared.path }
}
if ([string]::IsNullOrWhiteSpace($baselinePath)) { $baselinePath = Join-Path $release 'execution-inputs-baseline.json' }

$ports = @(19090, 19091, 16379, 14318, 14320, 19319, 19321, 18201, 19299, 18099)
$records = New-Object System.Collections.Generic.List[object]
$readiness = New-Object System.Collections.Generic.List[object]

function Read-SharedText([string]$Path) {
  if (-not (Test-Path -LiteralPath $Path)) { return '' }
  $fs = [IO.File]::Open($Path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
  try { $reader = New-Object IO.StreamReader($fs); return $reader.ReadToEnd() } finally { $fs.Dispose() }
}

function Start-Owned([string]$Name, [string]$Exe, [string[]]$ArgList, [string]$WorkDir, [hashtable]$Env = @{}) {
  $o = Join-Path $runDir ($Name + '.log')
  $e = Join-Path $runDir ($Name + '.err.log')
  $previous = @{}
  try {
    foreach ($k in $Env.Keys) {
      $previous[$k] = [Environment]::GetEnvironmentVariable($k, 'Process')
      [Environment]::SetEnvironmentVariable($k, [string]$Env[$k], 'Process')
    }
    $p = Start-Process -FilePath $Exe -ArgumentList $ArgList -WorkingDirectory $WorkDir -RedirectStandardOutput $o -RedirectStandardError $e -PassThru -WindowStyle Hidden
  } finally {
    foreach ($k in $previous.Keys) { [Environment]::SetEnvironmentVariable($k, $previous[$k], 'Process') }
  }
  $r = Register-P06StartedProcess -Process $p -Name $Name
  if ($r.Verdict -ne 'PASS') { throw ("register {0}: {1} {2}" -f $Name, $r.Reason, $r.Detail) }
  $records.Add($r.Records[0]) | Out-Null
  Write-Output ("STARTED {0} pid={1}" -f $Name, $p.Id)
  return $p
}

function Test-RedisPing([int]$Port, [int]$TimeoutMilliseconds = 1500) {
  $client = $null
  try {
    $client = [System.Net.Sockets.TcpClient]::new()
    if (-not $client.ConnectAsync('127.0.0.1', $Port).Wait($TimeoutMilliseconds)) { return $false }
    $stream = $client.GetStream()
    $bytes = [Text.Encoding]::ASCII.GetBytes("PING`r`n")
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.ReadTimeout = $TimeoutMilliseconds
    $buffer = New-Object byte[] 128
    $read = $stream.Read($buffer, 0, 128)
    if ($read -le 0) { return $false }
    $text = [Text.Encoding]::ASCII.GetString($buffer, 0, $read)
    return $text.Contains('+PONG')
  } catch {
    return $false
  } finally {
    if ($client) { $client.Dispose() }
  }
}

function Wait-CLayer {
  param(
    [Parameter(Mandatory)][string]$Name,
    [Parameter(Mandatory)]$Record,
    [int[]]$Ports = @(),
    [string]$LogFile = '',
    [string]$Pattern = '',
    [string]$HttpUrl = '',
    [switch]$RedisPing,
    [switch]$TcpOnly,
    [int]$TimeoutSeconds = 60
  )
  $started = Get-Date
  $deadline = $started.AddSeconds($TimeoutSeconds)
  $detail = 'not-evaluated'
  do {
    try { $Record.Process.Refresh() } catch { }
    if ($Record.Process.HasExited) {
      return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail ("{0} exited before readiness (exit={1})" -f $Name, $Record.Process.ExitCode) -RunDirectory $runDir -Records @($Record))
    }
    $ownedAll = $true
    foreach ($port in $Ports) {
      $owners = @(Get-P06ListenOwners -Port $port)
      $foreign = @($owners | Where-Object { [int]$_ -ne [int]$Record.Pid })
      if ($foreign.Count -gt 0) {
        return (New-P06Result -Verdict 'RED' -Reason 'port-occupied' -Detail ("{0}: port {1} held by foreign pid {2}" -f $Name, $port, ($foreign -join ',')) -RunDirectory $runDir -Records @($Record) -Owners @($foreign))
      }
      if (-not ($owners -contains [int]$Record.Pid)) { $ownedAll = $false }
    }
    $logOk = $true
    if ($LogFile -and $Pattern) {
      $text = Read-SharedText (Join-Path $runDir $LogFile)
      if ($text -notmatch $Pattern) { $logOk = $false }
      if ($text -match 'Application run failed') {
        return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail ("{0}: application run failed" -f $Name) -RunDirectory $runDir -Records @($Record))
      }
    }
    $httpOk = $true
    $httpStatus = 0
    if ($HttpUrl) {
      try {
        $resp = Invoke-WebRequest -Uri $HttpUrl -UseBasicParsing -TimeoutSec 3 -ErrorAction Stop
        $httpStatus = [int]$resp.StatusCode
        $httpOk = ($httpStatus -lt 500)
      } catch {
        $httpOk = $false
      }
    }
    $tcpOk = $true
    if ($TcpOnly) {
      foreach ($port in $Ports) {
        if (-not (Test-P06TcpReady -Port $port)) { $tcpOk = $false }
      }
    }
    $redisOk = $true
    if ($RedisPing) { $redisOk = (Test-RedisPing -Port 16379) }
    $detail = ("owned={0}/{1} log={2} http={3}({4}) tcp={5} redis={6}" -f @($Ports).Count, $ownedAll, $logOk, $httpOk, $httpStatus, $tcpOk, $redisOk)
    if ($ownedAll -and $logOk -and $httpOk -and $tcpOk -and $redisOk) {
      $elapsed = [Math]::Round(((Get-Date) - $started).TotalSeconds, 1)
      $readiness.Add([ordered]@{
        layer = $Name; pid = [int]$Record.Pid; ports = $Ports; criteria = $detail
        secondsToReady = $elapsed; verdict = 'PASS'
      }) | Out-Null
      return (New-P06Result -Verdict 'PASS' -Reason 'ok' -Detail ("{0} ready in {1}s: {2}" -f $Name, $elapsed, $detail) -RunDirectory $runDir -Records @($Record))
    }
    Start-Sleep -Milliseconds 400
  } while ((Get-Date) -lt $deadline)
  $readiness.Add([ordered]@{ layer = $Name; pid = [int]$Record.Pid; ports = $Ports; criteria = $detail; secondsToReady = $TimeoutSeconds; verdict = 'RED' }) | Out-Null
  return (New-P06Result -Verdict 'RED' -Reason 'layer-not-ready' -Detail ("{0}: {1} after {2}s" -f $Name, $detail, $TimeoutSeconds) -RunDirectory $runDir -Records @($Record))
}

function Get-ChildLedgerCount([string]$Path, [string]$Needle) {
  if (-not (Test-Path -LiteralPath $Path)) { return 0 }
  $text = Read-SharedText $Path
  if ([string]::IsNullOrEmpty($text)) { return 0 }
  return ([regex]::Matches($text, [regex]::Escape($Needle))).Count
}

$shell = $null
$runLock = $null
try {
  # Same run lifecycle lock as initial start / resume / the real launcher; held through
  # this round's recycle, the post verification and the persist export, and released only
  # after the round tail has finished.
  $init = Initialize-P06RunDirectory -RunDirectory $runDir -AllowedRoot $allowedRoot -Ports $ports -HoldLock
  if ($init.Verdict -ne 'PASS') { throw ("run dir init {0}: {1} {2}" -f $init.Verdict, $init.Reason, $init.Detail) }
  $runLock = $init.Lock
  $runDir = $init.RunDirectory
  Write-Output ('RUN_DIR=' + $runDir)

  # 0) 启动前基线：release 树逐文件 SHA
  $preFreeze = Get-P06FreezeHashes -Directory $release
  [IO.File]::WriteAllText((Join-Path $runDir 'preStartHashes.json'), (ConvertTo-Json -InputObject $preFreeze -Depth 4), [Text.UTF8Encoding]::new($false))
  Write-Output ('PRE_START_FILES=' + $preFreeze.Count)

  # 0b) 派生输入先就位（只读写文件，不启动任何进程）：pre 核验要核对的是本轮真正会加载的
  # 路径与字节，所以快照/解包必须先于核对完成。
  # The fixture is loaded from a run-dir snapshot taken from the frozen HEAD blob, not from an
  # unfrozen worktree path: whatever this round executes must equal the frozen bytes.
  $fixtureRel = 'demo/mobile-bank-jiuwen-java/adapter/testing/deterministic_model.py'
  $fixtureTarget = Join-Path $runDir 'fixtures/deterministic_model.py'
  New-Item -ItemType Directory -Path (Split-Path -Parent $fixtureTarget) -Force | Out-Null
  [IO.File]::WriteAllBytes($fixtureTarget, (Get-P06GitBlobBytes -Repo $repo -Spec ('HEAD:' + $fixtureRel)))
  $rerankerRel = 'demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/mock_reranker.py'
  $rerankerTarget = Join-Path $runDir 'mock_reranker.snapshot.py'
  # Raw blob bytes: the snapshot must be byte-identical to what the frozen baseline pinned.
  $rerankerBytes = Get-P06GitBlobBytes -Repo $repo -Spec ('HEAD:' + $rerankerRel)
  [IO.File]::WriteAllBytes($rerankerTarget, $rerankerBytes)
  $explode = Join-Path $runDir 'exploded/balance'
  New-Item -ItemType Directory -Path $explode -Force | Out-Null
  [System.IO.Compression.ZipFile]::ExtractToDirectory($m.balanceJar.path, $explode)
  $mf = Join-Path $explode 'META-INF/MANIFEST.MF'
  $mfRaw = Get-Content -LiteralPath $mf -Raw
  $mfUnfolded = [regex]::Replace($mfRaw, "`r`n ", '').Replace("`n ", '')
  $startClass = ([regex]::Match($mfUnfolded, 'Start-Class: (.+)')).Groups[1].Value.Trim()
  if ([string]::IsNullOrWhiteSpace($startClass)) { throw 'Start-Class missing' }
  $extJoined = ($m.extJars | ForEach-Object { $_.path }) -join ';'
  $agentCp = "$explode\BOOT-INF\classes;$explode\BOOT-INF\lib\*;$extJoined"
  $work = Join-Path $runDir 'agent-work'
  New-Item -ItemType Directory -Path $work -Force | Out-Null
  $cfg = @"
bank:
  demo:
    llm:
      provider: OpenAI
      api-key: 'dummy'
      api-base: 'http://127.0.0.1:19299/v1'
      model-name: 'bank-fixture-a'
      ssl-verify: true
      temperature: 0.0
      top-p: 0.8
      timeout: 120s
      completion-timeout: 300s
      max-iterations: 12
    reranker:
      api-key: 'dummy-reranker'
      api-base: 'http://127.0.0.1:18099'
      model-name: 'mock-reranker'
      timeout-seconds: 30
      max-retries: 1
      extra-body: {}
"@
  [IO.File]::WriteAllText((Join-Path $work 'application-intent_local.yml'), $cfg, [Text.UTF8Encoding]::new($false))

  # 0c) 来源 pre 核验：必须在整栈启动之前。期望摘要只从 freeze 产出的基准读取，并与
  # manifest 的 executionInputsBaseline 锚（基准字节 SHA / release / 输入集合）只读比对。
  # 非 PASS 立即阻断：不启动任何层、不发请求。
  $javaVersion = (((& $java -version 2>&1 | Out-String).Trim() -split "`r?`n")[0])
  $pythonVersion = (((& python --version 2>&1 | Out-String).Trim() -split "`r?`n")[0])
  $sourceEntries = New-Object System.Collections.Generic.List[object]
  $sourceEntries.Add([ordered]@{ role = 'fixture-model'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $fixtureTarget; sourcePath = $fixtureRel; loading = ('python ' + $fixtureTarget + ' --port 19299 (bytes from HEAD:' + $fixtureRel + ')') }) | Out-Null
  $sourceEntries.Add([ordered]@{ role = 'mock-reranker-snapshot'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $rerankerTarget; sourcePath = $rerankerRel; loading = ('python ' + $rerankerTarget + ' 18099 (bytes from HEAD:' + $rerankerRel + ')') }) | Out-Null
  $sourceEntries.Add([ordered]@{ role = 'balance-exploded-classpath'; kind = 'frozen-jar-extraction'; pathMode = 'jar-extraction-derived'; path = $explode; sourcePath = [string]$m.balanceJar.path; digestMode = 'directory'; loading = ('-cp ' + $agentCp) }) | Out-Null
  $sourceEntries.Add([ordered]@{ role = 'balance-jar-source'; kind = 'frozen-manifest'; path = [string]$m.balanceJar.path; loading = 'extracted into balance-exploded-classpath' }) | Out-Null
  $index = 0
  foreach ($ext in @($m.extJars)) {
    $sourceEntries.Add([ordered]@{ role = ('ext-jar-' + $index); kind = 'frozen-manifest'; path = [string]$ext.path; loading = 'classpath entry' }) | Out-Null
    $index++
  }
  $sourceEntries.Add([ordered]@{ role = 'java'; kind = 'toolchain'; path = $java; version = $javaVersion; loading = 'java process launcher' }) | Out-Null
  $sourceEntries.Add([ordered]@{ role = 'python'; kind = 'toolchain'; path = $python; version = $pythonVersion; loading = 'fixture and reranker launcher' }) | Out-Null
  $sourceBind = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries @($sourceEntries.ToArray()) -RunDirectory $runDir -Phase pre -ManifestPath $manifestPath -ExpectedReleaseId $ReleaseId
  $sourceBindPost = $null
  Write-Output ('SOURCE_BIND=' + $sourceBind.Verdict + '/' + $sourceBind.Reason + ' baseline=' + $baselinePath)
  if ($sourceBind.Verdict -ne 'PASS') {
    $preflightBlock = [ordered]@{
      runId = $RunId
      releaseId = $ReleaseId
      runDir = $runDir
      adapterScope = $AdapterScope
      verdict = 'RED'
      reason = [string]$sourceBind.Reason
      blocked = 'source-preflight'
      stage = 'pre-start'
      layersStarted = [int]$records.Count
      requestsSent = 0
      turn = $null
      sourceBind = [ordered]@{ verdict = $sourceBind.Verdict; reason = $sourceBind.Reason; detail = $sourceBind.Detail; baseline = $baselinePath }
    }
    [IO.File]::WriteAllText((Join-Path $runDir 'round-result.json'), (ConvertTo-Json -InputObject $preflightBlock -Depth 8), [Text.UTF8Encoding]::new($false))
    if ($runLock) {
      Exit-P06RunLock -Lock $runLock -Outcome 'released' -Verdict 'RED' -Reason ('preflight-blocked:' + $sourceBind.Reason)
      $runLock = $null
    }
    Write-Output ('PREFLIGHT_BLOCKED=' + $sourceBind.Reason + ' layers=0 requests=0')
    exit 1
  }

  # 1) 空库：schema 只从冻结 backend jar 取
  $schemaTarget = Join-Path $runDir 'schema.sql'
  $zip = [System.IO.Compression.ZipFile]::OpenRead($m.backendJar.path)
  try {
    $entry = $zip.Entries | Where-Object { $_.FullName -eq 'BOOT-INF/classes/schema.sql' } | Select-Object -First 1
    if (-not $entry) { throw 'schema.sql not in frozen backend jar' }
    [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $schemaTarget, $true)
  } finally { $zip.Dispose() }
  $dbDir = Join-Path $runDir 'db'
  New-Item -ItemType Directory -Path $dbDir | Out-Null
  $dbUrl = 'jdbc:h2:file:' + ($dbDir.Replace('\','/')) + '/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE'
  & $java -cp $m.h2Jar.path org.h2.tools.RunScript -url $dbUrl -user sa -password '' -script $schemaTarget
  if ($LASTEXITCODE -ne 0) { throw "schema init exit $LASTEXITCODE" }
  Write-Output 'SCHEMA_OK'

  # 2) redis：端口归属 + RESP PING
  $redisData = Join-Path $runDir 'redis'
  New-Item -ItemType Directory -Path $redisData | Out-Null
  $redisConf = Join-Path $runDir 'redis.conf'
  @('bind 127.0.0.1', 'port 16379', ("dir " + $redisData.Replace('\','/')), 'dbfilename p06c.rdb', 'appendonly no', 'save ""', 'daemonize no', 'logfile ""') |
    Set-Content -LiteralPath $redisConf -Encoding utf8NoBOM
  $redis = Start-Owned 'redis' 'D:/Tools/Redis/bin/redis-server.exe' @((Resolve-Path $redisConf).Path) $runDir
  $redisRec = $records[$records.Count - 1]
  $r = Wait-CLayer -Name 'redis' -Record $redisRec -Ports @(16379) -RedisPing -TimeoutSeconds 30
  if ($r.Verdict -ne 'PASS') { throw ("redis readiness {0}: {1}" -f $r.Reason, $r.Detail) }

  # 3) 平台后端：19090/19091 归属 + Started 日志 + actuator/health 真实探活
  $bootUser = 'p06admin'
  $bootPass = 'P06-Boot-' + [guid]::NewGuid().ToString('N').Substring(0, 10) + '!'
  $backend = Start-Owned 'backend' $java @('-jar', $m.backendJar.path, '--server.port=19090', '--management.server.port=19091', ('--spring.datasource.url=' + $dbUrl), '--spring.datasource.username=sa', '--spring.datasource.password=') $runDir @{ OBS_INGEST_TOKEN = $token; OBS_REDIS_HOST = '127.0.0.1'; OBS_REDIS_PORT = '16379'; OBS_BOOTSTRAP_ADMIN_USERNAME = $bootUser; OBS_BOOTSTRAP_ADMIN_PASSWORD = $bootPass }
  $backendRec = $records[$records.Count - 1]
  $r = Wait-CLayer -Name 'backend' -Record $backendRec -Ports @(19090, 19091) -LogFile 'backend.log' -Pattern 'Started ObservabilityBackendApplication' -HttpUrl 'http://127.0.0.1:19091/actuator/health' -TimeoutSeconds 300
  if ($r.Verdict -ne 'PASS') { throw ("backend readiness {0}: {1}" -f $r.Reason, $r.Detail) }

  # 4) export-tap / ingest-tap / collector：逐层就绪（端口归属 + /health 或 /metrics）
  $tapClassDir = Join-Path $release 'tapclasses'
  $classPath = $tapClassDir + ';' + $m.protobufJar.path + ';' + $m.otlpJar.path
  $plan = @(Get-P06SpanLayerPlan -RunDirectory $runDir -ExportTapPort 14318 -IngestTapPort 14320 `
      -IngestDownstream 'http://127.0.0.1:19090' -CollectorConfig $m.collectorConfig.path `
      -CollectorExe $m.collectorExe.path -JavaExe $java -ClassPath $classPath -IngestToken $token -WorkingDirectory $release)
  foreach ($spec in $plan) {
    $process = Start-P06PlannedProcess -Spec $spec -RunDirectory $runDir
    $reg = Register-P06StartedProcess -Process $process -Name $spec.Name
    if ($reg.Verdict -ne 'PASS') { throw ("register {0}: {1} {2}" -f $spec.Name, $reg.Reason, $reg.Detail) }
    $owned = $reg.Records[0]
    $records.Add($owned) | Out-Null
    Write-Output ("STARTED {0} pid={1}" -f $spec.Name, $process.Id)
    $ready = Wait-P06LayerReady -Spec $spec -Record $owned -RunDirectory $runDir -TimeoutSeconds 60
    if ($ready.Verdict -ne 'PASS') { throw ("{0} readiness {1}: {2}" -f $spec.Name, $ready.Reason, $ready.Detail) }
    $readiness.Add([ordered]@{ layer = $spec.Name; pid = [int]$owned.Pid; ports = @($spec.Readiness.Ports); criteria = $ready.Detail; secondsToReady = ''; verdict = 'PASS' }) | Out-Null
    Write-Output ("READY {0}: {1}" -f $spec.Name, $ready.Detail)
  }

  # 5) 夹具模型 + mock reranker（辅助进程：端口归属 + 可连接）
  # 快照字节已在 0b 就位并被 pre 核验过，这里只负责启动。
  $null = Start-Owned 'fixture-model' $python @($fixtureTarget, '--port', '19299') $runDir
  $fr = $records[$records.Count - 1]
  $r = Wait-CLayer -Name 'fixture-model' -Record $fr -Ports @(19299) -TcpOnly -TimeoutSeconds 60
  if ($r.Verdict -ne 'PASS') { throw ("fixture readiness {0}: {1}" -f $r.Reason, $r.Detail) }
  $null = Start-Owned 'mock-reranker' $python @($rerankerTarget, '18099') $runDir
  $mr = $records[$records.Count - 1]
  $r = Wait-CLayer -Name 'mock-reranker' -Record $mr -Ports @(18099) -TcpOnly -TimeoutSeconds 60
  if ($r.Verdict -ne 'PASS') { throw ("reranker readiness {0}: {1}" -f $r.Reason, $r.Detail) }

  # 6) balance SUT：端口归属 + Spring Boot Started 信号
  # 解包目录、classpath 与 intent 配置已在 0b/0c 就位并通过 pre 核验，这里只负责启动。
  $bankEnv = Get-JiuwenBankRemoteEnvironment 0
  $agentArgs = @('-cp', $agentCp, $startClass, '--server.port=18201', '--openjiuwen.service.otel.enabled=true',
    '--openjiuwen.service.otel.endpoint=http://127.0.0.1:14318', '--openjiuwen.service.otel.protocol=http',
    '--openjiuwen.service.otel.sample-rate=1', '--openjiuwen.service.otel.logs.enabled=false',
    '--openjiuwen.service.otel.service-name=balance-agent', '--openjiuwen.service.otel.session-events.enabled=false')
  $null = Start-Owned 'balance-agent' $java $agentArgs $work $bankEnv
  $agentRec = $records[$records.Count - 1]
  $r = Wait-CLayer -Name 'balance-agent' -Record $agentRec -Ports @(18201) -LogFile 'balance-agent.log' -Pattern 'Started .+ in .+ seconds' -TimeoutSeconds 180
  if ($r.Verdict -ne 'PASS') { throw ("agent readiness {0}: {1}" -f $r.Reason, $r.Detail) }

  # 7) 全部就绪 -> 写 ownership（不是锁，是完成标记）
  $saved = Save-P06Ownership -RunDirectory $runDir -Records @($records.ToArray())
  if ($saved.Verdict -ne 'PASS') { throw ("ownership save: {0} {1}" -f $saved.Reason, $saved.Detail) }
  Write-Output 'OWNERSHIP_SAVED'

  $portEvidence = New-Object System.Collections.Generic.List[object]
  $ownedPids = @($records | ForEach-Object { [int]$_.Pid })
  foreach ($port in $ports) {
    $owners = @(Get-P06ListenOwners -Port $port)
    $portEvidence.Add([ordered]@{ port = $port; listeners = $owners; allOwned = (@($owners | Where-Object { $ownedPids -notcontains [int]$_ }).Count -eq 0) }) | Out-Null
  }
  [IO.File]::WriteAllText((Join-Path $runDir 'port-evidence.json'), (ConvertTo-Json -InputObject $portEvidence -Depth 5), [Text.UTF8Encoding]::new($false))
  $procEvidence = @($records.ToArray() | ForEach-Object { [ordered]@{ name = $_.Name; pid = [int]$_.Pid; path = [string]$_.Path; startUtc = [string]$_.StartUtc } })
  [IO.File]::WriteAllText((Join-Path $runDir 'process-evidence.json'), (ConvertTo-Json -InputObject $procEvidence -Depth 5), [Text.UTF8Encoding]::new($false))
  [IO.File]::WriteAllText((Join-Path $runDir 'readiness.json'), (ConvertTo-Json -InputObject $readiness.ToArray() -Depth 5), [Text.UTF8Encoding]::new($false))
  Write-Output ('PORT_EVIDENCE_BAD=' + (@($portEvidence | Where-Object { -not $_.allOwned } | ForEach-Object { $_.port }) -join ','))

  # 8) 只读余额单轮
  $exportLedger = Join-Path $runDir 'export-tap.jsonl'
  $baseline = Get-ChildLedgerCount -Path $exportLedger -Needle $RunId
  $body = @{ agent_id = 'balance-agent'; conversation_id = $RunId; messages = @(@{ role = 'user'; content = '查我的余额' }) } | ConvertTo-Json -Depth 6
  $turn = [ordered]@{ status = 0; bytes = 0 }
  try {
    $resp = Invoke-WebRequest -Uri 'http://127.0.0.1:18201/query' -Method Post -ContentType 'application/json' -Body $body -TimeoutSec 240 -UseBasicParsing
    $turn = [ordered]@{ status = [int]$resp.StatusCode; bytes = $resp.Content.Length; at = (Get-Date).ToString('o') }
    $resp.Content | Set-Content -LiteralPath (Join-Path $runDir 'turn.json') -Encoding utf8
  } catch {
    $turn = [ordered]@{ status = 0; bytes = 0; error = "$_"; at = (Get-Date).ToString('o') }
  }
  Write-Output ('TURN=' + ($turn | ConvertTo-Json -Compress))

  # 9) 等待导出到达采集侧，再等持久化落库
  $ingestLedger = Join-Path $runDir 'ingest-tap.jsonl'
  $sw = [Diagnostics.Stopwatch]::StartNew()
  $ingestSeen = 0
  do {
    $ingestSeen = Get-ChildLedgerCount -Path $ingestLedger -Needle $RunId
    if ($ingestSeen -gt 0) { break }
    Start-Sleep -Milliseconds 500
  } while ($sw.Elapsed.TotalSeconds -lt $IngestWaitSeconds)
  Write-Output ('INGEST_HITS=' + $ingestSeen + ' waited=' + [Math]::Round($sw.Elapsed.TotalSeconds,1) + 's')
  Start-Sleep -Seconds $FlushWaitSeconds
  $exportHits = Get-ChildLedgerCount -Path $exportLedger -Needle $RunId
  $collectorLedger = Join-Path $runDir 'collector-traces.jsonl'
  $collectorHits = Get-ChildLedgerCount -Path $collectorLedger -Needle $RunId
  $ingestHits = Get-ChildLedgerCount -Path $ingestLedger -Needle $RunId
  Write-Output ('LAYER_HITS export={0} collector={1} ingest={2}' -f $exportHits, $collectorHits, $ingestHits)

  # 10) 只按登记表回收
  $stop = Invoke-P06OwnedCleanup -Records @($records.ToArray())
  $shell = $stop
  Write-Output ('STOPPED verdict={0} reason={1} {2}' -f $stop.Verdict, $stop.Reason, $stop.Detail)
  $stopSummary = [ordered]@{ verdict = $stop.Verdict; reason = $stop.Reason; detail = $stop.Detail }
  # 10b–12) STOP 只回收自有进程；post 复核、H2 导出与最终判决仍在 run 生命周期锁内完成。
  # 锁只在 tail 返回之后释放，因此在这段时间里续跑只会得到 resume-busy，不会起第二套栈。
  $roundOutcome = Invoke-P06RoundTail -Lock $runLock -RunDirectory $runDir -Tail {
    # 10b) 运行结束后再核对一次：运行中被替换/改写（或 HEAD 移动导致新快照内容变化）
    # 必须在这里被抓到，而不是只靠启动前那一遍。
    $sourceBindPost = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries @($sourceEntries.ToArray()) -RunDirectory $runDir -Phase post -PreActual $sourceBind.Hashes
    Write-Output ('SOURCE_BIND_POST=' + $sourceBindPost.Verdict + '/' + $sourceBindPost.Reason)

    # 11) 停栈后从本轮 H2 导出 persist 原件
    $spansCsv = Join-Path $runDir 'spans.csv'
    $sql = "CALL CSVWRITE('" + ($spansCsv.Replace('\','/')) + "', 'SELECT SPAN_ID, TRACE_ID, PARENT_SPAN_ID, OPERATION_NAME, SERVICE_NAME, ATTRIBUTES FROM spans', 'UTF-8')"
    & $java -cp $m.h2Jar.path org.h2.tools.Shell -url $dbUrl -user sa -password '' -sql $sql
    $persistExit = $LASTEXITCODE
    $rows = @(if (Test-Path -LiteralPath $spansCsv) { Import-Csv -LiteralPath $spansCsv } else { @() })
    $persistRows = @($rows | ForEach-Object {
        $attrs = $null
        if ($_.ATTRIBUTES) {
          try { $attrs = ConvertFrom-Json -InputObject $_.ATTRIBUTES } catch { $attrs = $null }
        }
        [ordered]@{
          spanId = $_.SPAN_ID; traceId = $_.TRACE_ID; parentSpanId = $_.PARENT_SPAN_ID
          name = $_.OPERATION_NAME; serviceName = $_.SERVICE_NAME
          attributes = $attrs
        }
      })
    $spansJson = Join-Path $runDir 'spans.json'
    [IO.File]::WriteAllText($spansJson, (ConvertTo-Json -InputObject @($persistRows) -Depth 5 -AsArray), [Text.UTF8Encoding]::new($false))
    Write-Output ('PERSIST_ROWS=' + $persistRows.Count + ' exit=' + $persistExit)

    # 12) 冻结完整性 + 四层绑定判决
    $post = Get-P06FreezeHashes -Directory $release
    [IO.File]::WriteAllText((Join-Path $runDir 'postRunHashes.json'), (ConvertTo-Json -InputObject $post -Depth 4), [Text.UTF8Encoding]::new($false))
    $freeze = Compare-P06FreezeHashes -PreStart $preFreeze -PostRun $post
    Write-Output ('FREEZE=' + $freeze.Verdict + '/' + $freeze.Reason)
    # The adapter increment is decided by the candidate's declared SDK span-scope allowlist,
    # not by zero span hits on the meter scope bank.native-execution.
    $allowedScopes = @()
    if ($m.PSObject.Properties.Name -contains 'sdkScopeInventory') { $allowedScopes = @($m.sdkScopeInventory | ForEach-Object { [string]$_ }) }
    $adapterPrefix = ''
    if ($m.PSObject.Properties.Name -contains 'adapterScopePrefix') { $adapterPrefix = [string]$m.adapterScopePrefix }
    $bind = Invoke-P06BindingCheck -RunDirectory $runDir -RunId $RunId `
      -Export $exportLedger -Collector $collectorLedger -Ingest $ingestLedger -Persist $spansJson `
      -AdapterScope $AdapterScope -AllowedScopes $allowedScopes -AdapterScopePrefix $adapterPrefix `
      -PythonExe $python -ReportPath (Join-Path $runDir 'binding-report.json')
    Write-Output ('BIND=' + $bind.Verdict + '/' + $bind.Reason + '/' + $bind.Detail)

    $tailResult = [ordered]@{
      runId = $RunId
      releaseId = $ReleaseId
      runDir = $runDir
      adapterScope = $AdapterScope
      turn = $turn
      layerHits = [ordered]@{ export = $exportHits; collector = $collectorHits; ingest = $ingestHits }
      persistRows = $persistRows.Count
      persistExit = $persistExit
      readiness = $readiness.ToArray()
      portEvidence = $portEvidence.ToArray()
      processEvidence = $procEvidence
      stop = $stopSummary
      freeze = [ordered]@{ verdict = $freeze.Verdict; reason = $freeze.Reason; detail = $freeze.Detail }
      bind = [ordered]@{ verdict = $bind.Verdict; reason = $bind.Reason; detail = $bind.Detail; runId = $bind.RunId; adapterScope = $bind.AdapterScope; adapterHits = $bind.AdapterHits; allowedScopes = @($allowedScopes) }
      sourceBind = [ordered]@{ verdict = $sourceBind.Verdict; reason = $sourceBind.Reason; detail = $sourceBind.Detail; baseline = $baselinePath }
      sourceBindPost = [ordered]@{ verdict = $sourceBindPost.Verdict; reason = $sourceBindPost.Reason; detail = $sourceBindPost.Detail }
    }
    # One blocking gate per reason code; no failure is absorbed into PASS.
    $roundVerdict = Get-P06RoundVerdict -Result $tailResult
    $tailResult['verdict'] = $roundVerdict.Verdict
    $tailResult['reason'] = $roundVerdict.Reason
    $tailResult['verdictChecks'] = $roundVerdict.Checks
    [IO.File]::WriteAllText((Join-Path $runDir 'round-result.json'), (ConvertTo-Json -InputObject $tailResult -Depth 8), [Text.UTF8Encoding]::new($false))
    Write-Output ('ROUND=' + $tailResult['verdict'] + '/' + $tailResult['reason'])
    return $tailResult
  }
  $runLock = $null
  $result = $roundOutcome

  # 13) 证据目录（原件仍留在 tmp，证据目录只放判定所需的小件）
  New-Item -ItemType Directory -Path $evidence | Out-Null
  foreach ($name in @('round-result.json', 'readiness.json', 'port-evidence.json', 'process-evidence.json', 'preStartHashes.json', 'postRunHashes.json', 'binding-report.json', 'source-bind.json', 'source-bind-post.json', 'spans.csv', 'turn.json')) {
    $p = Join-Path $runDir $name
    if (Test-Path -LiteralPath $p) { Copy-Item -LiteralPath $p -Destination (Join-Path $evidence $name) }
  }

  if ($result['verdict'] -eq 'PASS') { exit 0 }
  if ($result['verdict'] -eq 'UNDECIDED') { exit 2 }
  exit 1
} catch {
  Write-Output ('ERROR=' + "$_")
  if ($records.Count -gt 0) {
    try { $null = Invoke-P06OwnedCleanup -Records @($records.ToArray()) } catch { Write-Output ('CLEANUP_ERROR=' + "$_") }
  }
  if ($runLock) {
    try { Exit-P06RunLock -Lock $runLock -Outcome 'released' -Verdict 'RED' -Reason 'round-error' } catch { Write-Output ('LOCK_ERROR=' + "$_") }
    $runLock = $null
  }
  $errPath = if (Test-Path -LiteralPath $runDir) { Join-Path $runDir 'round-result.json' } else { $null }
  if ($errPath) {
    [IO.File]::WriteAllText($errPath, (ConvertTo-Json -InputObject ([ordered]@{ runId = $RunId; releaseId = $ReleaseId; verdict = 'RED'; error = "$_" }) -Depth 5), [Text.UTF8Encoding]::new($false))
  }
  exit 1
}
