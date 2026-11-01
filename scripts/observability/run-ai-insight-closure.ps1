<#
.SYNOPSIS
  AI 洞察遗留整改 · 自有 runner（1022 §3.1 / §10）。

.DESCRIPTION
  五个固定模式，一个入口，一个证据目录：

    Prepare        只检查、只生成配置与清单，**不启动任何进程**
    IsolatedIngest 启动本次自有 Collector（可选再起自有后端），采样、排空、对账、清理
    ScopeUi        隔离账号夹具 + 真实 V2 + 真实前端（需要后端与前端都已在跑）
    ColdCopy       一致性副本上的冷构建分段诊断（需要 -SourceBackup）
    SharedVerify   共享环境复核（**必须**有独立授权文件，命令参数本身不是授权）

  纪律：
    * 只停本次自己创建、且创建时间匹配的 PID 树；不按端口/进程名批杀；
    * 端口被占即拒绝启动，不杀占用者；
    * 凭据只从环境读取，不写进脚本、日志或产物；
    * 子命令失败不会被 exit 0 覆盖：任一断言失败即非零退出。

.EXAMPLE
  pwsh -NoProfile -File scripts/observability/run-ai-insight-closure.ps1 -Mode Prepare

.EXAMPLE
  pwsh -NoProfile -File scripts/observability/run-ai-insight-closure.ps1 -Mode IsolatedIngest -CollectorOnly
#>
[CmdletBinding()]
param(
    [ValidateSet('Prepare', 'IsolatedIngest', 'ScopeUi', 'ColdCopy', 'SharedVerify')]
    [string]$Mode = 'Prepare',
    [string]$EvidenceRoot,
    [string]$RunId,
    [string]$SourceBackup,
    [string]$SharedAuthorizationFile,
    [switch]$CollectorOnly,
    [switch]$IncrementalBuild
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $EvidenceRoot) { $EvidenceRoot = Join-Path $RepoRoot 'tmp/test/ai-insight-closure' }
if (-not $RunId) { $RunId = Get-Date -Format 'yyyyMMdd-HHmmss' }
$RunDir = Join-Path $EvidenceRoot $RunId
if (Test-Path -LiteralPath $RunDir) {
    # A rerun must not silently mix new evidence into an old directory (AR-04).
    Write-Host "[fail] evidence directory already exists; refusing to overwrite: $RunDir" -ForegroundColor Red
    exit 5
}
New-Item -ItemType Directory -Path $RunDir -Force | Out-Null

$script:EnvironmentActions = @()

# 原生调用助手：本机宿主会拦截「带重定向操作符的原生 exe 调用」，
# 统一改走 ProcessStartInfo.ArgumentList + 流读取（行为等价：stdout/stderr 分离、退出码一致）。
$GitExePath = 'D://Program Files\WorkBuddy\resources\vendor\PortableGit\mingw64\bin\git.exe'
if (-not (Test-Path $GitExePath)) { $GitExePath = 'git' }
$JavaExePath = 'C://Program Files\Eclipse Adoptium\jdk-17.0.19.10-hotspot\bin\java.exe'
$PythonExePath = 'C://Users//Administrator//.workbuddy//binaries//python//versions//3.13.12.old.3152//python.exe'
if (-not (Test-Path $PythonExePath)) { $PythonExePath = 'python' }
if (-not (Test-Path $JavaExePath)) { $JavaExePath = 'java' }

$CollectorExe = Join-Path $RepoRoot 'observability/otelcol-contrib.exe'
$CollectorConfig = Join-Path $RepoRoot 'test/observability/ai-insight-closure/collector-isolated.yaml'
$ProbeDiag = Join-Path $RepoRoot 'test/observability/ai-insight-closure/probe_diag.py'
$Reconcile = Join-Path $RepoRoot 'test/observability/ai-insight-closure/reconcile.py'
$ProbeAuth = Join-Path $RepoRoot 'test/observability/ai-insight-closure/probe_auth.py'

$LibPath = Join-Path $PSScriptRoot 'ai-insight-closure-lib.ps1'
$RegistryPath = Join-Path $RepoRoot 'test/observability/ai-insight-closure/case-registry.json'
if (-not (Test-Path -LiteralPath $LibPath -PathType Leaf)) { throw "runner library missing: $LibPath" }
. $LibPath
# 50 例口径、判定、进程身份与汇总全部在 lib 里；本脚本只负责“采集事实”。
Initialize-AicRunState -RunId $RunId -RunDir $RunDir -Mode $Mode -RegistryPath $RegistryPath

function As-Text($Value) {
    # Native commands can return ErrorRecord/PSObject graphs; coerce to a plain string before JSON.
    if ($null -eq $Value) { return $null }
    ([string]($Value | Out-String)).Trim()
}

function Get-Sha256([string]$Path) {
    # Directories (git reports them as one entry) have no file hash; never fail the whole preflight.
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return $null }
    # 独占文件不得让整轮中止（1030 F-1）；取不到就记 null + 降级账，不做假值。
    $fingerprint = Read-AicFileFingerprint -Path $Path -Mode 'Sha256'
    if ($fingerprint.unreadable) { Write-Warning "sha256 unavailable (locked): $Path"; return $null }
    $fingerprint.value
}

function Get-PortState([int]$Port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $async = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        if ($async.AsyncWaitHandle.WaitOne(400)) {
            try { $client.EndConnect($async); return 'OPEN' } catch { return 'closed' }
        }
        return 'closed'
    } catch { return 'closed' } finally { $client.Close() }
}

function Invoke-NoProxyHttp([string]$Url, [int]$TimeoutSec = 5) {
    try {
        $response = Invoke-WebRequest -Uri $Url -TimeoutSec $TimeoutSec -NoProxy -UseBasicParsing
        return [ordered]@{ ok = $true; status = [int]$response.StatusCode; body = "$($response.Content)" }
    } catch {
        $status = $null
        if ($_.Exception.Response) { $status = [int]$_.Exception.Response.StatusCode }
        return [ordered]@{ ok = $false; status = $status; error = $_.Exception.Message }
    }
}

# ---------------------------------------------------------------- Prepare ----

function Invoke-Prepare {
    Write-Step "Prepare: collecting the baseline into $RunDir (no process is started)"

    Write-Step 'prepare: git head'
    $gitHead = (Invoke-NativeText $GitExePath @('-C', $RepoRoot, 'rev-parse', 'HEAD')).stdout.Trim()
    Write-Step 'prepare: git status (dirty list)' 
    # M125-T03：status 必须**显式执行并赋值**——此前 lib 迁移遗漏赋值，
    # $gitStatus 未定义 → 解析器收到 $null → dirtyCount 恒 0（213145 假绿的根因）。
    $statusResult = Invoke-NativeText $GitExePath @('-C', $RepoRoot, '-c', 'core.quotepath=false', 'status', '--porcelain')
    if ($statusResult.timedOut) { Fail 'git status timed out；不折成净树（RUN-01 不可签）' }
    if ($statusResult.exitCode -ne 0) { Fail ("git status exit={0}；不折成净树" -f $statusResult.exitCode) }
    $gitStatus = $statusResult.stdout
    $dirtyFiles = ConvertFrom-AicPorcelain $RepoRoot $gitStatus

    Write-Step 'prepare: artifacts'
    $artifacts = [ordered]@{
        'collector'                     = $CollectorExe
        'collectorConfig'               = $CollectorConfig
        'agentJar'                      = (Join-Path $RepoRoot 'observability/opentelemetry-javaagent.jar')
        'schemaSql'                     = (Join-Path $RepoRoot 'observability/backend/src/main/resources/schema.sql')
        'demoSystemRegistrar'           = (Join-Path $RepoRoot 'observability/backend/src/main/java/com/observability/ingest/DemoSystemRegistrar.java')
        'mbankResourceAliasMigration'   = (Join-Path $RepoRoot 'observability/backend/src/main/java/com/observability/ingest/MbankResourceAliasMigration.java')
        'insightReadinessBar'           = (Join-Path $RepoRoot 'observability/frontend/src/components/InsightReadinessBar.jsx')
    }
    $artifactLedger = [ordered]@{}
    foreach ($key in $artifacts.Keys) {
        $path = $artifacts[$key]
        $artifactLedger[$key] = [ordered]@{
            path   = $path
            exists = (Test-Path $path)
            sha256 = (Get-Sha256 $path)
            mtime  = if (Test-Path $path) { (Get-Item $path).LastWriteTime.ToString('o') } else { $null }
        }
    }
    # 1030 五轮复核 §5.1：这些是受控运行输入闭包里的**必需**制品。
    # 存在但取不到内容（独占锁）⇒ sha 为 $null；这**不能**降级成"未知但仍算核对过"，
    # 必须失败关闭：Prepare 记 BLOCKED，且不得签 AIC-RUN-01。
    $requiredArtifacts = @($artifactLedger.Keys)
    $unreadableRequired = @($requiredArtifacts | Where-Object {
            $artifactLedger[$_].exists -and -not $artifactLedger[$_].sha256 })

    Write-Step 'prepare: versions'
    $h2Jar = $null
    $h2Candidates = @(Get-ChildItem "$env:USERPROFILE\.m2\repository\com\h2database\h2" -Recurse -Filter 'h2-*.jar' -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending)
    if ($h2Candidates.Count -gt 0) { $h2Jar = [string]$h2Candidates[0].Name }
    # 原生输出先收进变量再进管道：沙箱/宿主会拒绝「管道中的原生命令」。
    # 版本收集是信息性的：工具缺失记 (unavailable)，不让 Prepare 整体失败。
    $nodeVersionText = '(unavailable)'
    try { $nodeVersionText = As-Text ((Invoke-NativeText 'node' @('--version')).stdout | Select-Object -First 1) } catch { }
    $versions = [ordered]@{
        java       = As-Text (((Invoke-NativeText $JavaExePath @('-version')).stderr | Select-Object -First 1))
        collector  = As-Text (((Invoke-NativeText $CollectorExe @('--version')).stdout | Select-Object -First 1))
        node       = $nodeVersionText
        h2Jar      = $h2Jar
        os         = [string][System.Environment]::OSVersion.VersionString
        powershell = [string]$PSVersionTable.PSVersion.ToString()
    }

    Write-Step 'prepare: ports'
    $ports = [ordered]@{}
    foreach ($port in 14317, 14318, 19564, 19565, 18080, 19090, 19092, 18765) {
        # string key: an int key would bind OrderedDictionary's positional index overload
        $ports["$port"] = [string](Get-PortState $port)
    }
    $conflicts = @($ports.Keys | Where-Object { $ports["$_"] -eq 'OPEN' })

    # Shared resources we must not touch (recorded, never modified).
    $shared = [ordered]@{}
    foreach ($candidate in @('data/memory-20260827.db', 'observability/backend/data/observability.mv.db')) {
        $path = Join-Path $RepoRoot $candidate
        $exists = [bool](Test-Path -LiteralPath $path -PathType Leaf)
        $bytes = $null
        $mtime = $null
        if ($exists) {
            $item = Get-Item -LiteralPath $path
            $bytes = [long]$item.Length
            $mtime = [string]$item.LastWriteTime.ToString('o')
        }
        $shared[$candidate] = [ordered]@{
            exists = $exists
            sha256 = (Get-Sha256 $path)
            bytes  = $bytes
            mtime  = $mtime
        }
    }
    Write-Step 'prepare: protected processes'
    # Only id/name/start time: Path and CIM parent lookup can block or throw on foreign processes.
    $protectedProcesses = @(Get-Process java, node, otelcol-contrib -ErrorAction SilentlyContinue |
        ForEach-Object {
            [ordered]@{ pid = [int]$_.Id; name = [string]$_.ProcessName; startTime = [string]$_.StartTime.ToString('o') }
        })

    $registry = Get-AicRegistry
    $manifest = [ordered]@{
        runId            = $RunId
        mode             = $Mode
        repoRoot         = $RepoRoot
        evidenceDir      = $RunDir
        gitHead          = $gitHead
        dirtyFiles       = $dirtyFiles
        dirtyCount       = $dirtyFiles.Count
        # 1030 F-1：被独占而取不到内容的条目不得让 Prepare 中止，但也绝不能当"已核对"。
        # 这里把降级事实显式落盘：workingTreeComplete=false 时签收必须看 dirtyUnreadable。
        dirtyUnreadable  = @($dirtyFiles |
                Where-Object { $_.Contains('unreadable') -or $_.Contains('treeSha256Degraded') } |
                ForEach-Object { $_.path })
        hashDegradations = @($script:AicHashDegradations)
        workingTreeComplete = (@($script:AicHashDegradations).Count -eq 0)
        artifacts        = $artifactLedger
        versions         = $versions
        timezone         = [ordered]@{ local = [TimeZoneInfo]::Local.Id; offset = [TimeZoneInfo]::Local.BaseUtcOffset.ToString() }
        clockUtc         = (Get-Date).ToUniversalTime().ToString('o')
        configSources    = @(
            'observability/backend/src/main/resources/application.yml (base)',
            'observability/backend/src/main/resources/application-*.yml (profile)',
            '命令行 --spring.* / 环境变量（优先级最高，覆盖 yml）',
            'test/observability/ai-insight-closure/collector-isolated.yaml (collector)'
        )
        jvmArgs          = @('-XX:TieredStopAtLevel=1 (spring-boot:run 默认)', '--server.port=19090 --management.server.port=19092')
        profile          = 'default (no spring profile)'
        buildDirectory   = if ($IncrementalBuild) { 'tmp/test/maven-targets/stack-incremental' } else { '时间戳目录（全量，签收默认）' }
        credentialSource = 'environment only (OBS_INGEST_TOKEN / OBS_BOOTSTRAP_ADMIN_*)，不落盘、不记录值'
        ports            = $ports
        portConflicts    = $conflicts
        sharedBaseline   = $shared
        protectedProcesses = $protectedProcesses
        tasks            = @('T0', 'T1', 'T2', 'T3', 'T4', 'T5', 'T6')
        registryId       = $registry.registryId
        registryPath     = $registry.path
        registrySha256   = (Get-Sha256 $registry.path)
        registryTotal    = $registry.total
        # 固定 50 例：RUN-01..06 / DIAG-01..07 / INIT-01..09 / ING-01..06 / AUTH-01..09 /
        # UI-01..05 / PERF-01..05 / SHARED-01..03。不再有 RUN-07 / DIAG-08。
        caseIds          = $registry.order
    }
    Write-Step 'prepare: manifest'
    Save-Json 'manifest.json' $manifest | Out-Null
    Save-Json 'isolation-ledger.json' ([ordered]@{ runId = $RunId; ports = $ports; sharedBaseline = $shared; protectedProcesses = $protectedProcesses }) | Out-Null
    Save-Json 'process-ledger.json' ([ordered]@{ runId = $RunId; processes = $script:AicProcesses }) | Out-Null

    if (-not $gitHead) { Fail 'cannot read git HEAD; AIC-RUN-01 cannot be signed' }

    foreach ($entry in $artifactLedger.GetEnumerator()) {
        if (-not $entry.Value.exists) { Fail "artifact missing: $($entry.Key) -> $($entry.Value.path)" }
    }
    if ($unreadableRequired.Count -gt 0) {
        # 失败关闭：必需制品存在但内容不可读，等价于"没有可核对的候选"
        Fail ("required artifact unreadable (locked/exclusive): " + ($unreadableRequired -join ','))
    }

    # Collector config must validate with the current binary before any traffic is accepted.
    $validateDir = Join-Path $RunDir 'config-validate'
    New-Item -ItemType Directory -Force -Path $validateDir | Out-Null
    # `validate exit=0` 是“语法事实”，不是诊断链行为：它只作为 AIC-RUN-01 的前置腿
    # （collector-config-validate），既不给 AIC-DIAG-01 加分，也不占一个新 caseId（1022 §14.1）。
    $placeholderUsed = $false
    $validateExit = -1
    $validateEnv = @('AIC_EVIDENCE_DIR', 'AIC_BACKEND_ENDPOINT', 'OBS_INGEST_TOKEN')
    # 按「是否存在 + 原值」记账：空串与不存在要分开还原，否则这一轮会把不存在的键
    # 留成空串，下一轮 IsolatedIngest 读到空串会误判成「已配置」。
    Save-AicEnvironment -Name $validateEnv
    try {
        Set-AicEnvironment -Name 'AIC_EVIDENCE_DIR' -Value $validateDir
        Set-AicEnvironment -Name 'AIC_BACKEND_ENDPOINT' -Value 'http://127.0.0.1:19090'
        if (-not $env:OBS_INGEST_TOKEN) {
            # 占位 token 只供 validate 子进程做「必填项非空」校验；IsolatedIngest 绝不能继承它，
            # 所以这里也必须走 finally 精确还原（而不是「反正会被下一段覆盖」）。
            $placeholderUsed = $true
            Set-AicEnvironment -Name 'OBS_INGEST_TOKEN' -Value 'prepare-validation-placeholder'
        }
        $validateResult = Invoke-NativeText $CollectorExe @('validate', '--config', $CollectorConfig)
        $validateExit = $validateResult.exitCode
        $validateOutput = ($validateResult.stdout + $validateResult.stderr) -split "`r?`n"
        $validateOutput | Set-Content -Path (Join-Path $RunDir 'collector-validate.txt') -Encoding utf8
    } finally {
        Restore-AicEnvironment -Name $validateEnv | Out-Null
    }
    if ($validateExit -eq 0 -and $gitHead -and $unreadableRequired.Count -eq 0) {
        Add-Case 'AIC-RUN-01' 'PASS' ("manifest 非空 + gitHead/脏文件 SHA 可核对 + 前置腿 collector-config-validate 通过 + " +
            "必需制品全部可读（requiredArtifacts=$($requiredArtifacts.Count), unreadable=0）" +
            "（syntax only; placeholderToken=$placeholderUsed; 不据此签 AIC-DIAG-01）") 'collector-validate.txt' | Out-Null
    } elseif ($validateExit -eq 0 -and $unreadableRequired.Count -gt 0) {
        Add-Case 'AIC-RUN-01' 'BLOCKED' ("必需制品内容不可读（" + ($unreadableRequired -join ',') +
            "）：sha256 无法核对，候选不可签；非闭包内的不可读文件只记旁支缺口") 'manifest.json' | Out-Null
    } elseif ($validateExit -eq 0) {
        Add-Case 'AIC-RUN-01' 'FAIL' 'collector 配置校验通过，但 git HEAD 读不到：manifest 无法核对' 'manifest.json' | Out-Null
    } else {
        Add-Case 'AIC-RUN-01' 'FAIL' "前置腿 collector-config-validate 失败：config validation exit=$validateExit" 'collector-validate.txt'
        Fail 'collector config validation failed'
    }

    if ($conflicts.Count -gt 0) {
        Add-Case 'AIC-RUN-02' 'FAIL' ("端口已被占用，拒绝启动（未杀占用者）：" + ($conflicts -join ',')) 'isolation-ledger.json'
        Fail ("port conflicts: " + ($conflicts -join ','))
    } else {
        Add-Case 'AIC-RUN-02' 'PASS' '端口预检全部空闲；共享 sqlite/H2 只有基线记录，未被修改' 'isolation-ledger.json'
    }

    Add-Case 'AIC-RUN-03' 'NOT_RUN' 'Prepare 不启动进程，清理路径在 IsolatedIngest 中执行' '' -Placeholder | Out-Null
    Add-Case 'AIC-RUN-04' 'NOT_RUN' '探针矩阵在 IsolatedIngest 中执行' '' -Placeholder | Out-Null
    Write-CaseResults
    Write-Step "Prepare done. manifest=$RunDir/manifest.json failures=$($script:AicFailures.Count)"
}

# --------------------------------------------------------- IsolatedIngest ----

function Invoke-IsolatedIngest {
    Write-Step 'IsolatedIngest: starting this run own collector'
    Invoke-Prepare
    if ($script:AicFailures.Count -gt 0) {
        Fail 'preflight failed; refusing to start any process'
        Write-CaseResults
        return
    }

    # AIC_* 只在本次 IsolatedIngest 作用域内有效：整段（含 Start-Process 失败路径）包进 try，
    # finally 精确还原。子进程继承的是 set 进去的值，父进程退出前必然回到原样。
    $ingestEnv = @('AIC_EVIDENCE_DIR', 'AIC_BACKEND_ENDPOINT')
    Save-AicEnvironment -Name $ingestEnv
    Set-AicEnvironment -Name 'AIC_EVIDENCE_DIR' -Value $RunDir
    Set-AicEnvironment -Name 'AIC_BACKEND_ENDPOINT' -Value 'http://127.0.0.1:19090'
    try {
        if (-not $env:OBS_INGEST_TOKEN) { throw 'OBS_INGEST_TOKEN is required for the isolated ingest mode' }
        $probeExit = -1
        $reconcileExit = -1

            # ---- M125-T12：DIAG-06 故障轮（先于主探针；端口随后让给隔离 collector） ----
            $faultConfig = Join-Path $PSScriptRoot '..\..\test\observability\ai-insight-closure\collector-diag06-fault.yaml'
            $faultDriver = Join-Path $PSScriptRoot '..\..\test\observability\ai-insight-closure\diag06-fault-round.py'
            $faultRun = Invoke-NativeText $PythonExePath @($faultDriver,
                '--collector', $CollectorExe, '--config', $faultConfig,
                '--evidence-dir', $RunDir, '--wait-seconds', '4')
            ($faultRun.stdout + $faultRun.stderr) | Set-Content -LiteralPath (Join-Path $RunDir 'diag06-fault-stdout.txt') -Encoding utf8
            Write-Step ('diag06 fault round exit=' + $faultRun.exitCode)

        $collector = Start-Process -FilePath $CollectorExe -ArgumentList @('--config', $CollectorConfig) `
            -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $RunDir 'collector.out.log') `
            -RedirectStandardError (Join-Path $RunDir 'collector.err.log')
        # 创建时就登记整棵树（根 + 后代逐个带 pid/绝对 exe/UTC 创建时间/父身份/runId）。
        # 清理只认这份账本，绝不在停止时用当前值补造身份。
        $collectorRecord = Register-ProcessTree -RootPid $collector.Id
        if (-not $collectorRecord) { throw "cannot record the identity of collector pid $($collector.Id)" }
        if (-not $collectorRecord.identityComplete) {
            Fail ("collector identity ledger is incomplete (" + (@($collectorRecord.identityMissing) -join ',') + "); cleanup will refuse to stop it")
        }
        $script:AicProcesses += $collectorRecord
        Save-Json 'process-ledger.json' ([ordered]@{ runId = $RunId; processes = $script:AicProcesses }) | Out-Null
        Write-Step "collector pid=$($collector.Id)"

        try {
            $ready = $false
            for ($i = 0; $i -lt 40; $i++) {
                $health = Invoke-NoProxyHttp 'http://127.0.0.1:19565/'
                if ($health.ok) { $ready = $true; break }
                Start-Sleep -Milliseconds 500
            }
            # Readiness needs three independent facts, not one 200: the health endpoint, the ingest
            # port actually listening, and the very PID this run created still alive (AR-04).
            $ingestPortUp = (Get-PortState 14318) -eq 'OPEN'
            $healthPortUp = (Get-PortState 19565) -eq 'OPEN'
            $stillOurs = [bool](Get-Process -Id $collector.Id -ErrorAction SilentlyContinue)
            if ($ready -and $ingestPortUp -and $healthPortUp -and $stillOurs) {
                Add-Case 'AIC-RUN-04' 'PASS' '健康端点 200 + 14318/19565 监听 + 创建账本 PID 仍存活' 'process-ledger.json'
            } else {
                $detail = "ready=$ready ingest14318=$ingestPortUp health19565=$healthPortUp pidAlive=$stillOurs"
                Add-Case 'AIC-RUN-04' 'FAIL' "Collector 未达成三项就绪条件：$detail" 'collector.err.log'
                Fail "collector not ready: $detail"
            }

            $probeLog = Join-Path $RunDir 'probe-diag-stdout.txt'
            $probeResult = Join-Path $RunDir 'diag-probe-result.json'
            $probeRun = Invoke-NativeText $PythonExePath @($ProbeDiag, '--endpoint', 'http://127.0.0.1:14318', '--evidence-dir', $RunDir, '--wait-seconds', '8')
            $probeExit = $probeRun.exitCode
            ($probeRun.stdout + $probeRun.stderr) | Set-Content -Path $probeLog -Encoding utf8
            # Per-leg aggregation: DIAG-01..07 come from the probe's own checks, never from exit 0.
            # 每例 PASS 都要求注册表列出的必需 legId 全部 PASS；退出码与结果不一致会反向判负。
            $probeAggregate = Import-ProbeCases -ResultPath $probeResult `
                -CaseIds @('AIC-DIAG-01', 'AIC-DIAG-02', 'AIC-DIAG-03', 'AIC-DIAG-04', 'AIC-DIAG-05', 'AIC-DIAG-06', 'AIC-DIAG-07') `
                -Producer 'probe-diag' -ChildExitCode $probeExit
            # 探针自报 NOT_RUN/FAIL 时非零退出是**正确**的；它是否与证据一致由 AIC-RUN-06 判定。
            # 这里只对“契约层面出错”（未知 legId、缺必需腿、verdict 与逐腿不一致…）记 failure。
            if (@($probeAggregate.problems).Count -gt 0) {
                Fail ('diagnostic probe broke the per-leg contract: ' + (@($probeAggregate.problems) -join ' | '))
            }

            $reconcileRun = Invoke-NativeText $PythonExePath @($Reconcile, '--evidence-dir', $RunDir)
            $reconcileExit = $reconcileRun.exitCode
            ($reconcileRun.stdout + $reconcileRun.stderr) | Set-Content -Path (Join-Path $RunDir 'reconcile-stdout.txt') -Encoding utf8
            # 严格对账是公共检查：它不给任何单个 case 加分（缺文件/坏JSON/零样本一律判负），
            # 也不占 caseId。失败即整轮 partial + 非零。
            Add-GateCheck -Name 'strict-reconciliation' -Ok ($reconcileExit -eq 0) `
                -Detail "reconcile.py exit=$reconcileExit（errors/violations 见 reconciliation.json）" `
                -Evidence 'reconciliation.json' | Out-Null

            # This mode starts only the collector: main-chain persistence and drain accounting need a
            # real backend plus real business traffic. Partial execution must not look like a full
            # pass, so the mode is marked incomplete and exits non-zero (4).
            $script:AicIncomplete = $true
            $businessCases = @('AIC-ING-01', 'AIC-ING-02', 'AIC-ING-03', 'AIC-ING-04', 'AIC-ING-05', 'AIC-ING-06')
            if ($CollectorOnly) {
                Add-Case 'AIC-RUN-05' 'NOT_RUN' '-CollectorOnly：本模式只验证 Collector 侧诊断链，主链持久化未测' ''
                foreach ($id in $businessCases) {
                    Add-Case $id 'NOT_RUN' '-CollectorOnly：主动缩范围，未起隔离后端与真实业务流量' ''
                }
            } else {
                Add-Case 'AIC-RUN-05' 'BLOCKED' '隔离后端未就绪：无法证明主链持久化与排空守恒' ''
                foreach ($id in $businessCases) {
                    Add-Case $id 'BLOCKED' '需要隔离后端 + 真实业务流量（本模式未启动后端/未接 Agent）' ''
                }
            }
        } finally {
            $stopResult = Stop-OwnProcessTree -RootPid $collector.Id -LedgerRecord $collectorRecord
            Write-Step "cleanup: $($stopResult.note)"
            $script:AicProcesses += [ordered]@{
                pid     = $collector.Id
                cleanup = $stopResult
                at      = (Get-Date).ToString('o')
            }
            Save-Json 'process-ledger.json' ([ordered]@{ runId = $RunId; processes = $script:AicProcesses }) | Out-Null
        }

        # AIC-RUN-03 的判定要同时满足：账本身份逐个核过（无拒绝、无未认领后代）且 PID 真的消失。
        # 任何遗留/拒绝都不许签 PASS —— 这是 AR-04 里“只核根 PID”的正面修复。
        $survived = [bool](Get-Process -Id $collector.Id -ErrorAction SilentlyContinue)
        $cleanupDetail = "stopped=[$(@($stopResult.stopped) -join ',')] refused=[$(@($stopResult.refused) -join ' ; ')] " +
            "unclaimed=[$(@($stopResult.unclaimed) -join ' ; ')] survivedPid=$survived"
        if ($stopResult.ok -and -not $survived) {
            Add-Case 'AIC-RUN-03' 'PASS' "按创建账本逐核身份后停止并确认退出：$($stopResult.note)" 'process-ledger.json' | Out-Null
        } else {
            Add-Case 'AIC-RUN-03' 'FAIL' "清理未达标：$cleanupDetail" 'process-ledger.json' | Out-Null
            Fail "cleanup did not meet the identity/exit bar: $cleanupDetail"
        }

        # AIC-RUN-06 关心的是“退出码与证据是否一致”，不是“子命令必须 0”：
        # 探针自报 NOT_RUN/FAIL/BLOCKED 时非零才是对的；自报 PASS 却非零（或反之）才算不一致。
        # 判据在库里的 Test-AicChildExit：只比「零/非零」是否与自报 verdict 同号，
        # 不锁死 1 —— BLOCKED=2、部分执行=4 都是合法的非零。
        $probeVerdict = $null
        if (Test-Path -LiteralPath $probeResult -PathType Leaf) {
            try { $probeVerdict = [string](Get-Content -LiteralPath $probeResult -Raw | ConvertFrom-Json).verdict } catch { $probeVerdict = $null }
        }
        $exitCheck = Test-AicChildExit -ExitCode $probeExit -Verdict $probeVerdict
        $badLegs = @()
        if (-not $exitCheck.ok) {
            $badLegs += "probe-diag=$probeExit vs selfReported=$probeVerdict"
        }
        if ($reconcileExit -ne 0) { $badLegs += "reconcile=$reconcileExit (expected 0)" }
        $rendered = "probe-diag=$probeExit(selfReported=$probeVerdict),reconcile=$reconcileExit"
        if ($badLegs.Count -eq 0) {
            Add-Case 'AIC-RUN-06' 'PASS' "退出码与证据一致（probeSelfReported=$probeVerdict）: $rendered" 'case-results.json' | Out-Null
        } else {
            Add-Case 'AIC-RUN-06' 'FAIL' "退出码不符: $rendered" 'case-results.json'
            Fail 'subcommand exit codes did not match expectations'
        }
        Write-CaseResults
    } finally {
        # 无论探针/对账是否抛错，AIC_* 都必须回到进入本函数前的样子。
        $restored = Restore-AicEnvironment -Name $ingestEnv
        Write-Step ("env restored: " + ((@($restored | ForEach-Object { $_.name }) -join ',')))
    }
}

# ---------------------------------------------------------------- others ----

function Invoke-ScopeUi {
    $backend = Invoke-NoProxyHttp 'http://127.0.0.1:19090/api/v1/auth/csrf'
    $frontend = Invoke-NoProxyHttp 'http://127.0.0.1:18765/'
    if (-not $backend.ok -or -not $frontend.ok) {
        foreach ($id in 'AIC-AUTH-04', 'AIC-AUTH-05', 'AIC-AUTH-06', 'AIC-AUTH-07', 'AIC-AUTH-08', 'AIC-AUTH-09',
            'AIC-UI-02', 'AIC-UI-03', 'AIC-UI-04', 'AIC-UI-05') {
            Add-Case $id 'BLOCKED' "ScopeUi 需要隔离后端(19090)与独立前端(18765)同时在线；当前 backend=$($backend.ok) frontend=$($frontend.ok)" ''
        }
        $script:AicIncomplete = $true
        Write-CaseResults
        return
    }
    Write-Step 'ScopeUi: 账号夹具由 test/observability/ai-insight-closure/prepare-scope.mjs 创建（需管理员 cookie）'
    # AR-04: the fixture/probe/page-check chain is not implemented yet. It must exit non-zero so a
    # partially executed mode can never be mistaken for a clean run.
    Add-Case 'AIC-AUTH-04' 'NOT_RUN' '范围夹具（U-A/U-AB/U-0/U-N）需先建账号与授权' ''
    $script:AicIncomplete = $true
    Write-CaseResults
}

function Invoke-ColdCopy {
    if (-not $SourceBackup -or -not (Test-Path $SourceBackup)) {
        foreach ($id in 'AIC-PERF-01', 'AIC-PERF-02', 'AIC-PERF-03', 'AIC-PERF-04', 'AIC-PERF-05') {
            Add-Case $id 'BLOCKED' '-SourceBackup 未提供：没有一致性副本就不做冷构建诊断（不使用 CHECKPOINT 后复制活库）' ''
        }
        $script:AicIncomplete = $true
        Write-CaseResults
        return
    }
    $ledger = [ordered]@{
        runId          = $RunId
        sourceBackup   = (Resolve-Path $SourceBackup).Path
        sha256         = (Get-Sha256 $SourceBackup)
        bytes          = (Get-Item $SourceBackup).Length
        copiedAt       = (Get-Date).ToString('o')
    }
    # A live .mv.db must never be copied; the caller must hand over a closed or BACKUP TO artifact.
    $owner = @(Get-Process java -ErrorAction SilentlyContinue | ForEach-Object { Get-ProcessRecord $_.Id })
    $ledger['javaHoldersAtCopy'] = $owner
    Save-Json 'coldcopy-ledger.json' $ledger | Out-Null
    # AR-04: recording the copy's path/size/SHA is provenance only. No cold build was measured, so
    # PERF-01 is NOT_RUN -- not a pass.
    Add-Case 'AIC-PERF-01' 'NOT_RUN' '副本来源/大小/SHA/复制时刻已登记；但本模式未做冷构建，provenance 不等于分段耗时结论' 'coldcopy-ledger.json'
    foreach ($id in 'AIC-PERF-02', 'AIC-PERF-03', 'AIC-PERF-04', 'AIC-PERF-05') {
        Add-Case $id 'NOT_RUN' '分段诊断需要隔离实例 + 代码级计时（本批未实现 PERF-03 计时分支）' ''
    }
    $script:AicIncomplete = $true
    Write-CaseResults
}

function Invoke-SharedVerify {
    if (-not $SharedAuthorizationFile -or -not (Test-Path $SharedAuthorizationFile)) {
        foreach ($id in 'AIC-SHARED-01', 'AIC-SHARED-02', 'AIC-SHARED-03') {
            Add-Case $id 'BLOCKED' '共享环境需要独立授权文件；命令参数本身不是授权（1022 §9）' ''
        }
        Write-CaseResults
        Write-Host '[blocked] SharedVerify requires -SharedAuthorizationFile' -ForegroundColor Yellow
        exit 3
    }
    $auth = Get-Content $SharedAuthorizationFile -Raw
    if ($auth -notmatch '允许|authorized') {
        foreach ($id in 'AIC-SHARED-01', 'AIC-SHARED-02', 'AIC-SHARED-03') {
            Add-Case $id 'BLOCKED' '授权文件未包含明确的允许范围' ''
        }
        Write-CaseResults
        exit 3
    }
    Add-Case 'AIC-SHARED-01' 'NOT_RUN' '授权文件已提供，但共享核查需要只读现状清单，本批未执行' ''
    $script:AicIncomplete = $true
    Write-CaseResults
}

try {
    switch ($Mode) {
        'Prepare' { Invoke-Prepare }
        'IsolatedIngest' { Invoke-IsolatedIngest }
        'ScopeUi' { Invoke-ScopeUi }
        'ColdCopy' { Invoke-ColdCopy }
        'SharedVerify' { Invoke-SharedVerify }
    }
} catch {
    Write-Host "[error] $($_.Exception.Message)" -ForegroundColor Red
    Write-Host $_.ScriptStackTrace
    Write-CaseResults
    exit 2
}

$exitCode = Get-AicExitCode
Write-Host "[done] mode=$Mode runId=$RunId failures=$($script:AicFailures.Count) incomplete=$($script:AicIncomplete) complete=$($script:AicComplete) evidence=$RunDir"
exit $exitCode
