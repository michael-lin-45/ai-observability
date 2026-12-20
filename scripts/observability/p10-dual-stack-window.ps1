# P10 双栈开窗启动器（默认只校验，不启动任何进程）
#
# 用法：
#   pwsh -File scripts/observability/p10-dual-stack-window.ps1                       # 默认 validate：只解析+核端口+核产物，不起进程
#   pwsh -File scripts/observability/p10-dual-stack-window.ps1 -Mode selfcheck        # 离线自检：语法解析、端口冲突、所有权/回收 dry-run
#   pwsh -File scripts/observability/p10-dual-stack-window.ps1 -Mode window -ConfirmRun  # 真开窗（必须显式确认）
#
# 硬约束：
#   - 没有 -ConfirmRun 时，任何 mode 都不调用 Start-OwnedProcess。
#   - 复用 scripts/observability/window-ownership.ps1（逐字抽取自 run-p05-sse-window.ps1 的同一套判据）。
#   - 复用现有 ~/.m2/repository 与现有 release/构建产物，不复制私有 m2 副本。
#   - 只写 tmp/test 下本窗口自己登记的目录；不删除任何既有文件。
#   - 不触碰共享 6379：只观察，不连不写不停。

param(
  [ValidateSet('validate', 'selfcheck', 'window')][string]$Mode = 'validate',
  [switch]$ConfirmRun,
  [string]$RunId = (Get-Date -Format 'yyyyMMdd-HHmmss'),
  [string]$MavenRepo = (Join-Path $env:USERPROFILE '.m2\repository'),
  [string]$ReleaseDir = '',
  [string]$LegacyJar = '',
  [string]$WorkflowJar = '',
  [string]$LegacyUiRoot = 'D:\GitHub\mobile-ai-bank-ui',
  [string]$FixtureDataset = '',
  # 接缝数据集：默认由契约构建器逐栈生成；-FixtureDataset 仅作显式覆盖（仍需结构校验）
  [switch]$SkipDatasetBuild,
  # 嵌套依赖新鲜度：参照本次 reactor 构建的上游 common jar（不写死哈希）
  [string]$NestedCommonRefJar = '',
  # 平台侧（观测平台后端 + OTel collector）
  [string]$BackendJar = '',
  [string]$CollectorExe = '',
  [string]$CollectorConfig = '',
  [string]$IngestTokenFile = '',
  [string]$OtlpEndpoint = 'http://127.0.0.1:4317',
  [switch]$SkipPlatform,
  # 平台后端端口：9090/9092 可能被其他会话/窗口占用，默认用隔离端口，不停止未知进程
  [int]$PlatformBackendPort = 19090,
  [int]$PlatformMgmtPort = 19092,
  [string]$TraceId = '',
  [string]$SessionId = '',
  # 账户真源：显式注入绝对路径，禁止正式窗落到 AUTO_DISCOVERED
  [string]$AccountDbPath = '',
  [int]$ReadyTimeoutSec = 300,
  [int]$AgentReadyTimeoutSec = 180,
  [int]$MemoryFloorMB = 4000,
  [switch]$BuildLegacy,
  [switch]$SkipAgents,
  [switch]$SharedProductRag,
  [int]$FixtureModelPort = 19399,
  # 开关关闭的一次对照窗：P10_FIXTURE_ENABLED=false，用于 restore 证明（与开窗输出对比）
  [switch]$SwitchOff,
  # 两栈原 UI 真实渲染 DOM 抓取（只在 window READY 后执行；validate 只出计划，不启动浏览器）
  [switch]$CaptureDom,
  [string]$DomPlanFile = '',
  [int]$DomTimeoutSec = 180
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'window-ownership.ps1')

$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$scriptName = 'p10-dual-stack-window.ps1'

# 声明端口（与 fixtures/p10_dual_stack_contract.json 的 ports 段一致）
# platform 段为本轮新增：观测平台后端隔离端口 + collector 4317(OTLP gRPC)/4318(OTLP HTTP)/13133(health)/9464(prom)
$DECLARED = [ordered]@{
  legacy = @(8080, 18180)
  jiuwen = @(18411, 15173, 18199) + @(18500..18507)
  model = @($FixtureModelPort)
  platform = @($PlatformBackendPort, $PlatformMgmtPort, 4317, 4318, 13133, 9464)
}
$ALL_DECLARED = @($DECLARED.legacy + $DECLARED.jiuwen + $DECLARED.model + $DECLARED.platform)
$FORBIDDEN = @(6379)
$SHARED_WITH_P05 = @(18411)
$OTHER_WINDOW = @(18200..18204)

$script:Started = @()

# 常量（窗口输入与平台侧约定）
$DATASET_BUILDER = Join-Path $repoRoot 'test/observability/p10_dataset_load.py'
$INGEST_TOKEN_FILE = $(if ($IngestTokenFile) { [IO.Path]::GetFullPath($IngestTokenFile) } else { Join-Path $repoRoot 'observability/backend/data/obs-ingest-token.txt' })
$COLLECTOR_CONFIG = $(if ($CollectorConfig) { [IO.Path]::GetFullPath($CollectorConfig) } else { Join-Path $repoRoot 'observability/otel-collector/config-demo.yaml' })
# workflow-bank fat jar 内嵌的上游 common jar；新鲜度靠「与 reactor 参照 jar 的 sha 相等」证明，不写死哈希
$NESTED_COMMON_ENTRY = 'BOOT-INF/lib/bank-acceptance-demo-common-0.1.2.jar'
$P10_FIXTURE_CLASS = 'com/openjiuwen/example/bankintent/agent/P10FixtureDataset.class'
$FRESH_WF_OUTPUT_DIR = Join-Path $repoRoot 'tmp/test/workflow-bank-build/final/adapter/workflow-bank/target'
$PLATFORM_REDIS_PORT = 16390
$PLATFORM_SEED_DB = Join-Path $repoRoot 'observability/backend/data/observability.mv.db'
# 平台登记数据：窗口自有副本在起服前幂等应用（system_key 归属 + producer 映射）
$PLATFORM_SYSTEMS_SQL = Join-Path $repoRoot 'test/observability/fixtures/mobile-bank-jiuwen-java-systems.sql'
$H2_TOOL_VERSION = '2.3.232'
# 账户真源绝对路径：命令行参数与环境变量双注入；启动回执必须 source=CONFIGURED
$ACCOUNT_DB_PATH = $(if ($AccountDbPath) { [IO.Path]::GetFullPath($AccountDbPath) } else { Join-Path $repoRoot 'scripts/wealth/db/customer_risk.db' })

# ---------- 工具 ----------

function Get-FreeMemoryMB {
  if (-not ([System.Management.Automation.PSTypeName]'P10Mem').Type) {
    Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public class P10Mem {
  [StructLayout(LayoutKind.Sequential)]
  public struct MS { public uint dwLength; public uint dwMemoryLoad; public ulong ullTotalPhys; public ulong ullAvailPhys;
    public ulong ullTotalPageFile; public ulong ullAvailPageFile; public ulong ullTotalVirtual; public ulong ullAvailVirtual; public ulong ullAvailExtendedVirtual; }
  [DllImport("kernel32.dll", SetLastError=true)]
  public static extern bool GlobalMemoryStatusEx(ref MS m);
  public static long FreeMB() {
    MS m = new MS(); m.dwLength = (uint)Marshal.SizeOf(typeof(MS));
    if (!GlobalMemoryStatusEx(ref m)) return -1;
    return (long)(m.ullAvailPhys / 1048576UL);
  }
  public static long TotalMB() {
    MS m = new MS(); m.dwLength = (uint)Marshal.SizeOf(typeof(MS));
    if (!GlobalMemoryStatusEx(ref m)) return -1;
    return (long)(m.ullTotalPhys / 1048576UL);
  }
}
'@
  }
  return [pscustomobject]@{ freeMB = [P10Mem]::FreeMB(); totalMB = [P10Mem]::TotalMB() }
}

function Resolve-FirstFile([string[]]$Patterns) {
  foreach ($p in $Patterns) {
    $hit = @(Get-ChildItem -Path $p -File -ErrorAction SilentlyContinue)
    if ($hit.Count -gt 0) { return ($hit | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName }
  }
  return $null
}

function Get-AgentArtifact([string]$module, [string]$jarPrefix) {
  $target = Join-Path $repoRoot "demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/$module/target"
  return Resolve-FirstFile @((Join-Path $target "$jarPrefix-*.jar"))
}

function Get-ComponentSpecs {
  $specs = @()

  # 0 Jiuwen agent 模式所需的回环确定性模型（19399；不进 FE-11 业务真值）
  $pyScript = Join-Path $repoRoot 'demo/mobile-bank-jiuwen-java/adapter/testing/deterministic_model.py'
  $pyExe = (Get-Command python -ErrorAction SilentlyContinue).Source
  $specs += [pscustomobject]@{
    name = 'fixture-model'; stack = 'jiuwen'; ports = @($FixtureModelPort); order = 0
    file = $(if ($pyExe) { $pyExe } else { 'python' })
    args = @($(if (Test-Path $pyScript) { $pyScript } else { '<FIXTURE_MODEL_MISSING>' }), '--port', "$FixtureModelPort")
    workdir = $repoRoot; artifact = $(if ((Test-Path $pyScript) -and $pyExe) { $pyScript } else { $null })
    readyKind = 'http'; readyUrl = "http://127.0.0.1:$FixtureModelPort/health"; readyRule = 'body.modelMode=A'
  }

  # 0.5 上游 mock reranker（18199；契约声明端口；8 个 agent 的 carrier YAML 指向这里）
  $rerankerScript = Join-Path $repoRoot 'demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/mock_reranker.py'
  $specs += [pscustomobject]@{
    name = 'mock-reranker'; stack = 'jiuwen'; ports = @(18199); order = 0.5
    file = $(if ($pyExe) { $pyExe } else { 'python' })
    args = @($(if (Test-Path $rerankerScript) { $rerankerScript } else { '<RERANKER_SCRIPT_MISSING>' }), '18199')
    workdir = $repoRoot; artifact = $(if ((Test-Path $rerankerScript) -and $pyExe) { $rerankerScript } else { $null })
    readyKind = 'tcp'; readyUrl = $null; readyRule = 'tcp 18199'
  }

  # 1 原栈后端 8080（Spring Boot；yml 未显式声明 server.port，即默认 8080）
  $legacyJarPath = if ($LegacyJar) { [IO.Path]::GetFullPath($LegacyJar) } else { Resolve-FirstFile @((Join-Path $repoRoot 'demo/mobile-bank-spring-ai/target/mobile-ai-demo-0.0.1-SNAPSHOT.jar')) }
  $specs += [pscustomobject]@{
    name = 'legacy-backend'; stack = 'legacy'; ports = @(8080); order = 1
    # 账户真源：命令行参数显式注入（Spring 侧 AccountTruthEnvironmentBinder 已认 commandLineArgs）
    file = 'java'; args = @('-jar', $(if ($legacyJarPath) { $legacyJarPath } else { '<LEGACY_JAR_MISSING>' }), '--server.port=8080', "--workflow.bank.account.db=$ACCOUNT_DB_PATH")
    workdir = $repoRoot; artifact = $legacyJarPath
    readyKind = 'http'; readyUrl = 'http://127.0.0.1:8080/actuator/health'
    readyRule = "body.status=UP"
  }

  # 2 原栈 UI 18180（vite dev server，手机银行 UI 主仓）
  $uiScript = Join-Path $LegacyUiRoot 'node_modules/vite/bin/vite.js'
  $specs += [pscustomobject]@{
    name = 'legacy-ui'; stack = 'legacy'; ports = @(18180); order = 2
    file = 'node'; args = @($(if (Test-Path $uiScript) { $uiScript } else { '<VITE_BIN_MISSING>' }), '--host', '127.0.0.1', '--port', '18180')
    workdir = $LegacyUiRoot; artifact = $(if (Test-Path $uiScript) { $uiScript } else { $null })
    readyKind = 'http'; readyUrl = 'http://127.0.0.1:18180/'; readyRule = 'status 200'
  }

  # 2.5 Jiuwen 新框架 UI 15173（同一份原 UI 源码，代理指 18411 与 jiuwen 路径）
  #     环境变量在 Invoke-Window 里按组件注入；这里只登记启动命令与产物。
  $specs += [pscustomobject]@{
    name = 'jiuwen-ui'; stack = 'jiuwen'; ports = @(15173); order = 2.5
    file = 'node'; args = @($(if (Test-Path $uiScript) { $uiScript } else { '<VITE_BIN_MISSING>' }), '--host', '127.0.0.1', '--port', '15173')
    workdir = $LegacyUiRoot; artifact = $(if (Test-Path $uiScript) { $uiScript } else { $null })
    readyKind = 'http'; readyUrl = 'http://127.0.0.1:15173/'; readyRule = 'status 200'
  }

  # 3 Jiuwen workflow-bank 18411
  # 产物优先级：显式 -WorkflowJar → -ReleaseDir → 本轮隔离构建输出（新 nested common）→ 仓库 target。
  $wfJarPath = if ($WorkflowJar) { [IO.Path]::GetFullPath($WorkflowJar) }
               elseif ($ReleaseDir) { Resolve-FirstFile @((Join-Path $ReleaseDir 'workflow-bank-*.jar')) }
               else {
                 $fresh = Resolve-FirstFile @((Join-Path $FRESH_WF_OUTPUT_DIR 'workflow-bank-*.jar'))
                 if ($fresh) { $fresh } else { Resolve-FirstFile @((Join-Path $repoRoot 'demo/mobile-bank-jiuwen-java/adapter/workflow-bank/target/workflow-bank-*.jar')) }
               }
  $specs += [pscustomobject]@{
    name = 'jiuwen-workflow'; stack = 'jiuwen'; ports = @(18411); order = 3
    # token 走环境变量（WORKFLOW_BANK_INGEST_TOKEN），不进命令行；otlp/data-dir/producer 归属由 Invoke-Window 追加真实值
    file = 'java'; args = @('-jar', $(if ($wfJarPath) { $wfJarPath } else { '<WORKFLOW_JAR_MISSING>' }), '--server.port=18411', '--workflow.bank.execution-mode=agent', '--workflow.bank.owner-registered=true', "--workflow.bank.platform-base-url=http://127.0.0.1:$PlatformBackendPort")
    workdir = $repoRoot; artifact = $wfJarPath
    readyKind = 'http'; readyUrl = 'http://127.0.0.1:18411/api/jiuwen/workflow-bank/runtime-info'; readyRule = 'body.ready=true'
  }

  # 4 八个 Jiuwen agent 18500–18507（端口 = 上游默认 18200–18207 + 300）
  $agents = @(
    @{ module = 'intent-agent-runtime';           jar = 'bank-intent-agent-runtime';           port = 18500 },
    @{ module = 'balance-agent-runtime';          jar = 'bank-balance-agent-runtime';          port = 18501 },
    @{ module = 'transfer-agent-runtime';         jar = 'bank-transfer-agent-runtime';         port = 18502 },
    @{ module = 'wealth-advisor-agent-runtime';   jar = 'bank-wealth-advisor-agent-runtime';   port = 18503 },
    @{ module = 'wealth-purchase-agent-runtime';  jar = 'bank-wealth-purchase-agent-runtime';  port = 18504 },
    @{ module = 'general-assistant-agent-runtime';jar = 'bank-general-assistant-agent-runtime';port = 18505 },
    @{ module = 'debit-agent-runtime';            jar = 'bank-debit-agent-runtime';            port = 18506 },
    @{ module = 'credit-agent-runtime';           jar = 'bank-credit-agent-runtime';           port = 18507 }
  )
  if (-not $SkipAgents) {
    $i = 4
    foreach ($a in $agents) {
      $jarPath = Get-AgentArtifact $a.module $a.jar
      $specs += [pscustomobject]@{
        name = "jiuwen-agent-$($a.port)"; stack = 'jiuwen'; ports = @($a.port); order = $i
        file = 'java'; args = @('-Xmx768m', '-jar', $(if ($jarPath) { $jarPath } else { "<AGENT_JAR_MISSING:$($a.jar)>" }), "--server.port=$($a.port)")
        workdir = $repoRoot; artifact = $jarPath
        readyKind = 'tcp'; readyUrl = $null; readyRule = "tcp $($a.port)"
        # 上游按 optional:file:./application-intent_local.yml 从工作目录读 ⇒ 每个 agent 一个 work 目录
        needsBankConfig = $true
      }
      $i++
    }
  }
  return $specs
}

function Get-PlatformSpecs {
  # 观测平台后端 + OTel collector：观测面先起，业务栈启动时 OTLP 已可接收。
  if ($SkipPlatform) { return @() }
  $backendJar = if ($BackendJar) { [IO.Path]::GetFullPath($BackendJar) } else { $null }
  if (-not $backendJar) {
    $backendJar = Resolve-FirstFile @(
      (Join-Path $repoRoot 'observability/backend/target/observability-backend-*.jar'),
      (Join-Path $repoRoot 'tmp/test/releases/*/observability-backend-*.jar'),
      (Join-Path $repoRoot 'tmp/test/workflow-bank-build/final/observability/backend/target/observability-backend-*.jar')
    )
  }
  $collectorExe = if ($CollectorExe) { [IO.Path]::GetFullPath($CollectorExe) } else { $null }
  if (-not $collectorExe) {
    $collectorExe = Resolve-FirstFile @(
      (Join-Path $repoRoot 'observability/otel-collector/otelcol*.exe'),
      (Join-Path $repoRoot 'tmp/test/releases/*/otelcol*.exe'),
      (Join-Path $repoRoot 'tmp/test/workflow-bank-build/final/**/otelcol*.exe')
    )
  }
  $specs = @()
  $specs += [pscustomobject]@{
    name = 'platform-backend'; stack = 'platform'; ports = @($PlatformBackendPort, $PlatformMgmtPort); order = -2
    file = 'java'; args = @('-jar', $(if ($backendJar) { $backendJar } else { '<BACKEND_JAR_MISSING>' }), "--server.port=$PlatformBackendPort", "--management.server.port=$PlatformMgmtPort")
    workdir = $repoRoot; artifact = $backendJar
    readyKind = 'http'; readyUrl = "http://127.0.0.1:$PlatformBackendPort/health"; readyRule = 'body.code=0'
    needsPlatformCwd = $true; needsIngestToken = $true
  }
  $specs += [pscustomobject]@{
    name = 'platform-collector'; stack = 'platform'; ports = @(4317, 4318, 13133, 9464); order = -1
    file = $(if ($collectorExe) { $collectorExe } else { '<OTELCOL_MISSING>' })
    args = @('--config', $COLLECTOR_CONFIG)
    workdir = $repoRoot; artifact = $collectorExe
    readyKind = 'http'; readyUrl = 'http://127.0.0.1:13133/'; readyRule = 'status 2xx'
    needsIngestToken = $true
  }
  return $specs
}

function Get-SeamEnv([string]$datasetPath) {
  if ($SwitchOff) {
    # 显式写入 false：进程环境下可核，且与「未设置」区分
    return @{ P10_FIXTURE_ENABLED = 'false' }
  }
  if (-not $datasetPath) { return @{} }
  return @{
    P10_FIXTURE_ENABLED = 'true'
    P10_FIXTURE_DATASET = $datasetPath
    # Spring 宽松绑定：p10.fixture.dataset-path 的规范环境名是 P10_FIXTURE_DATASET_PATH；
    # 只设 P10_FIXTURE_DATASET 会被绑定成 p10.fixture.dataset（不存在），导致路径缺失。
    P10_FIXTURE_DATASET_PATH = $datasetPath
  }
}

# ---------- 数据集制品（契约构建器） ----------

function Get-PythonExe {
  $py = Get-Command python -ErrorAction SilentlyContinue
  return $(if ($py) { $py.Source } else { $null })
}

function Invoke-DatasetBuild {
  # 调契约构建器把夹具包装成契约制品；禁止直接把平铺夹具当 dataset.json。
  param([string]$Target, [string]$OutDir, [switch]$Reset)
  $py = Get-PythonExe
  $base = [ordered]@{
    target = $Target; outDir = $OutDir; exit = -1; status = $null; reason = $null
    datasetPath = $null; receiptPath = $null; datasetSha256 = $null; raw = ''
  }
  if (-not $py) { $base.status = 'PYTHON_MISSING'; return $base }
  if (-not (Test-Path $DATASET_BUILDER)) { $base.status = 'BUILDER_MISSING'; return $base }
  $buildArgs = @($DATASET_BUILDER, 'build', '--target', $Target, '--out-dir', $OutDir)
  if ($Reset) { $buildArgs += '--reset' }
  $raw = @(& $py @buildArgs 2>&1)
  $code = $LASTEXITCODE
  $parsed = $null
  foreach ($line in $raw) {
    $text = [string]$line
    if ($text.TrimStart().StartsWith('{')) { try { $parsed = $text | ConvertFrom-Json } catch { } }
  }
  $datasetPath = Join-Path $OutDir 'dataset.json'
  $receiptPath = Join-Path $OutDir 'load-receipt.json'
  $base.exit = $code
  $base.status = $(if ($parsed) { $parsed.status } else { 'UNPARSED_STDOUT' })
  $base.reason = $(if ($parsed) { $parsed.reason } else { $null })
  $base.datasetSha256 = $(if ($parsed) { $parsed.datasetSha256 } else { $null })
  $base.datasetPath = $(if (Test-Path $datasetPath) { $datasetPath } else { $null })
  $base.receiptPath = $(if (Test-Path $receiptPath) { $receiptPath } else { $null })
  $base.raw = ($raw -join "`n")
  return $base
}

function Test-DatasetStructure {
  # 窗口输入的结构闸：expectationSource=fixture + records.account 对象 + records.products 非空数组。
  param([string]$Path)
  $checks = [ordered]@{
    path = $Path; exists = $false; expectationSource = $null
    hasAccount = $false; hasProducts = $false; productCount = 0; datasetSha256 = $null
  }
  $defects = @()
  if (-not $Path -or -not (Test-Path $Path)) {
    $defects += "DATASET_STRUCTURE_INVALID: file missing ($Path)"
    return [ordered]@{ ok = $false; defects = $defects; checks = $checks }
  }
  try { $doc = Get-Content -Path $Path -Raw -Encoding utf8 | ConvertFrom-Json }
  catch {
    $defects += "DATASET_STRUCTURE_INVALID: unreadable JSON ($($_.Exception.Message))"
    return [ordered]@{ ok = $false; defects = $defects; checks = $checks }
  }
  $checks.exists = $true
  $checks.expectationSource = $doc.expectationSource
  $checks.datasetSha256 = $doc.datasetSha256
  if ($doc.expectationSource -cne 'fixture') { $defects += "DATASET_STRUCTURE_INVALID: expectationSource=$($doc.expectationSource)" }
  $records = $doc.records
  if (-not $records) {
    $defects += 'DATASET_STRUCTURE_INVALID: records missing'
  } else {
    if ($records.account -is [System.Management.Automation.PSCustomObject] -or $records.account -is [hashtable]) { $checks.hasAccount = $true }
    if (-not $checks.hasAccount) { $defects += 'DATASET_STRUCTURE_INVALID: records.account missing' }
    $items = @($records.products)
    $checks.productCount = $items.Count
    if ($items.Count -ge 1 -and $null -ne $items[0]) { $checks.hasProducts = $true }
    if (-not $checks.hasProducts) { $defects += 'DATASET_STRUCTURE_INVALID: records.products missing|empty' }
  }
  return [ordered]@{ ok = ($defects.Count -eq 0); defects = $defects; checks = $checks }
}

# ---------- 嵌套依赖新鲜度（对比 reactor 构建，不写死哈希） ----------

function Get-ZipEntrySha256 {
  param([string]$ZipPath, [string]$EntryName)
  $zip = $null
  try {
    $zip = [System.IO.Compression.ZipFile]::OpenRead($ZipPath)
    $entry = $null
    foreach ($e in $zip.Entries) { if ($e.FullName -ceq $EntryName) { $entry = $e; break } }
    if (-not $entry) { return [ordered]@{ found = $false; sha256 = $null; length = 0 } }
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
      $stream = $entry.Open()
      try { $hash = $sha.ComputeHash($stream) } finally { $stream.Dispose() }
    } finally { $sha.Dispose() }
    return [ordered]@{
      found = $true; length = $entry.Length
      sha256 = ([BitConverter]::ToString($hash) -replace '-', '').ToLowerInvariant()
    }
  } catch {
    return [ordered]@{ found = $false; sha256 = $null; length = 0; error = $_.Exception.Message }
  } finally {
    if ($zip) { $zip.Dispose() }
  }
}

function Get-ZipClassInfo {
  param([string]$ZipPath)
  $zip = $null
  try {
    $zip = [System.IO.Compression.ZipFile]::OpenRead($ZipPath)
    $count = 0; $has = $false
    foreach ($e in $zip.Entries) {
      if ($e.FullName -like '*.class') { $count++ }
      if ($e.FullName -ceq $P10_FIXTURE_CLASS) { $has = $true }
    }
    return [ordered]@{ ok = $true; classCount = $count; hasP10FixtureDataset = $has }
  } catch {
    return [ordered]@{ ok = $false; classCount = 0; hasP10FixtureDataset = $false; error = $_.Exception.Message }
  } finally {
    if ($zip) { $zip.Dispose() }
  }
}

function Resolve-NestedCommonRefJar {
  # 参照物 = 本次 reactor 刚构建的上游 common jar（隔离构建输出优先，其次仓库 target，最后 m2）。
  if ($NestedCommonRefJar) {
    $full = [IO.Path]::GetFullPath($NestedCommonRefJar)
    if (Test-Path $full) { return $full }
  }
  $hits = @(Get-ChildItem -Path (Join-Path $repoRoot 'tmp/test/workflow-bank-build/final') -Recurse `
      -Filter 'bank-acceptance-demo-common-*.jar' -File -ErrorAction SilentlyContinue)
  if ($hits.Count -gt 0) { return ($hits | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName }
  $repoJar = Resolve-FirstFile @((Join-Path $repoRoot 'demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/bank-demo-common/target/bank-acceptance-demo-common-*.jar'))
  if ($repoJar) { return $repoJar }
  $m2 = @(Get-ChildItem -Path $MavenRepo -Recurse -Filter 'bank-acceptance-demo-common-0.1.2.jar' -File -ErrorAction SilentlyContinue)
  if ($m2.Count -gt 0) { return ($m2 | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName }
  return $null
}

function Test-NestedCommonFreshness {
  # 判据三条全成立才算 fresh：nested sha == 参照 jar sha、类数相等、含 P10FixtureDataset。
  param([string]$FatJarPath)
  $result = [ordered]@{
    fatJar = $FatJarPath; fatJarSha256 = $null
    nestedSha256 = $null; nestedLength = 0
    refJar = $null; refSha256 = $null
    nestedClassCount = 0; refClassCount = 0; hasP10FixtureDataset = $false
    verdict = 'NOT_RUN'; defects = @()
  }
  if (-not $FatJarPath -or -not (Test-Path $FatJarPath)) {
    $result.verdict = 'FAIL'
    $result.defects += "NESTED_COMMON_JAR_UNREADABLE: fat jar missing ($FatJarPath)"
    return $result
  }
  $result.fatJarSha256 = (Get-FileHash -Path $FatJarPath -Algorithm SHA256).Hash.ToLowerInvariant()
  $nested = Get-ZipEntrySha256 -ZipPath $FatJarPath -EntryName $NESTED_COMMON_ENTRY
  if (-not $nested.found) {
    $result.verdict = 'FAIL'
    $why = $(if ($nested.error) { $nested.error } else { 'entry missing' })
    $result.defects += "NESTED_COMMON_ENTRY_MISSING: $NESTED_COMMON_ENTRY（$why）"
    return $result
  }
  $result.nestedSha256 = $nested.sha256
  $result.nestedLength = $nested.length

  # 解出 nested jar 到临时文件后统计类与夹具类存在性
  $tmpJar = Join-Path ([IO.Path]::GetTempPath()) ("p10-nested-" + [guid]::NewGuid().ToString('N') + '.jar')
  try {
    $zip = $null
    try {
      $zip = [System.IO.Compression.ZipFile]::OpenRead($FatJarPath)
      $entry = $null
      foreach ($e in $zip.Entries) { if ($e.FullName -ceq $NESTED_COMMON_ENTRY) { $entry = $e; break } }
      [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $tmpJar, $true)
    } finally {
      if ($zip) { $zip.Dispose() }
    }
    $nestedInfo = Get-ZipClassInfo $tmpJar
    $result.nestedClassCount = $nestedInfo.classCount
    $result.hasP10FixtureDataset = $nestedInfo.hasP10FixtureDataset
  } catch {
    $result.verdict = 'FAIL'
    $result.defects += "NESTED_COMMON_JAR_UNREADABLE: $($_.Exception.Message)"
    return $result
  } finally {
    if (Test-Path $tmpJar) { Remove-Item $tmpJar -Force -ErrorAction SilentlyContinue }
  }

  $ref = Resolve-NestedCommonRefJar
  if (-not $ref) {
    $result.verdict = 'FAIL'
    $result.defects += 'NESTED_COMMON_REF_MISSING: 未找到 reactor 构建的 bank-acceptance-demo-common jar（可用 -NestedCommonRefJar 指定）'
    return $result
  }
  $result.refJar = $ref
  $result.refSha256 = (Get-FileHash -Path $ref -Algorithm SHA256).Hash.ToLowerInvariant()
  $refInfo = Get-ZipClassInfo $ref
  $result.refClassCount = $refInfo.classCount
  if ($result.nestedSha256 -ne $result.refSha256) {
    $result.defects += ("NESTED_COMMON_STALE: nested={0} ref={1} classes={2}/{3}" -f $result.nestedSha256, $result.refSha256, $result.nestedClassCount, $result.refClassCount)
  }
  if ($result.nestedClassCount -ne $result.refClassCount -or -not $result.hasP10FixtureDataset) {
    $result.defects += ("NESTED_COMMON_STRUCTURE_MISMATCH: classes={0}/{1} hasP10FixtureDataset={2}" -f $result.nestedClassCount, $result.refClassCount, $result.hasP10FixtureDataset)
  }
  $result.verdict = $(if ($result.defects.Count -eq 0) { 'PASS' } else { 'FAIL' })
  return $result
}

# ---------- 平台侧（token 掩码 / 探针） ----------

function Get-IngestTokenInfo {
  # token 只用于注入，evidence 里只出现 sha 前缀与长度。
  param([string]$Path = $INGEST_TOKEN_FILE)
  if (-not (Test-Path $Path)) { return [ordered]@{ ok = $false; source = $Path; reason = 'PLATFORM_TOKEN_FILE_MISSING'; token = $null; sha256 = $null; length = 0 } }
  $raw = $null
  try { $raw = (Get-Content -Path $Path -Raw -Encoding utf8).Trim() } catch { }
  if (-not $raw) { return [ordered]@{ ok = $false; source = $Path; reason = 'PLATFORM_TOKEN_EMPTY'; token = $null; sha256 = $null; length = 0 } }
  $bytes = [Text.Encoding]::UTF8.GetBytes($raw)
  $sha = [System.Security.Cryptography.SHA256]::Create()
  try { $hex = ([BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').ToLowerInvariant() } finally { $sha.Dispose() }
  return [ordered]@{ ok = $true; source = $Path; reason = $null; token = $raw; sha256 = $hex; length = $bytes.Length }
}

function Get-MaskedEnvValue {
  # 只掩码凭据类键（TOKEN/SECRET/PASSWORD/CREDENTIAL）；API_KEY 之类演示值保持可读。
  param([string]$Key, [string]$Value)
  if ($Key -match '(?i)(TOKEN|SECRET|PASSWORD|CREDENTIAL)') {
    $bytes = [Text.Encoding]::UTF8.GetBytes([string]$Value)
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { $hex = ([BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').ToLowerInvariant() } finally { $sha.Dispose() }
    return ("[masked sha256:{0} len={1}]" -f $hex.Substring(0, 12), $bytes.Length)
  }
  return [string]$Value
}

function Get-ArtifactFingerprint {
  # 大文件（如 394MB collector exe）不逐字节算 sha：只记大小与 mtime，避免 validate 变成分钟级
  param([string]$Path)
  if (-not $Path -or -not (Test-Path $Path) -or (Test-Path $Path -PathType Container)) {
    return [ordered]@{ sha256 = $null; bytes = 0; mtime = $null; note = 'missing' }
  }
  $item = Get-Item $Path
  $fp = [ordered]@{ sha256 = $null; bytes = $item.Length; mtime = $item.LastWriteTime.ToUniversalTime().ToString('o'); note = $null }
  if ($item.Length -gt 200MB) { $fp.note = 'sha256 skipped (>200MB)'; return $fp }
  $fp.sha256 = (Get-FileHash -Path $Path -Algorithm SHA256).Hash.ToLowerInvariant()
  return $fp
}

function Get-AccountTruthReceipt {
  # 从 legacy-backend 启动日志解析账户真源回执，对照启动器计划注入的绝对路径与 sha256。
  # 只读日志；断言不通过记为 FAIL，不阻断窗口（进程可用性由 READY 单独判定）。
  param([string]$LogPath, [string]$ExpectedPath, [string]$ExpectedSha256, [int]$WaitSec = 10)
  $result = [ordered]@{
    log = $LogPath; logExists = (Test-Path $LogPath)
    parsed = $null; binding = $null; defects = @()
    expected = [ordered]@{ path = $ExpectedPath; sha256 = $ExpectedSha256 }
    verdict = 'NOT_RUN'; reason = $null
  }
  if (-not $result.logExists) { $result.reason = 'LOG_MISSING'; return $result }
  $deadline = (Get-Date).AddSeconds($WaitSec)
  $receiptLine = $null
  while ((Get-Date) -lt $deadline) {
    $lines = @(Get-Content -LiteralPath $LogPath -ErrorAction SilentlyContinue)
    $receiptLine = $lines | Where-Object { $_ -match '\[AccountTruth\] receipt ' } | Select-Object -Last 1
    $result.binding = $lines | Where-Object { $_ -match '\[AccountTruth\] Spring Environment binding' } | Select-Object -Last 1
    if ($receiptLine) { break }
    Start-Sleep -Milliseconds 500
  }
  if (-not $receiptLine) { $result.reason = 'RECEIPT_LINE_MISSING'; return $result }
  $m = [regex]::Match([string]$receiptLine, '\[AccountTruth\] receipt db=(?<db>\S+) sha256=(?<sha>\S+) source=(?<source>\S+)(?:\s+origin=(?<origin>\S+))?')
  if (-not $m.Success) { $result.reason = 'RECEIPT_FORMAT_UNRECOGNIZED'; $result.parsed = [string]$receiptLine; return $result }
  $result.parsed = [ordered]@{
    line = [string]$receiptLine
    db = $m.Groups['db'].Value
    sha256 = $m.Groups['sha'].Value
    source = $m.Groups['source'].Value
    origin = $(if ($m.Groups['origin'].Success) { $m.Groups['origin'].Value } else { $null })
  }
  if ($result.parsed.source -ne 'CONFIGURED') { $result.defects += "SOURCE_NOT_CONFIGURED: $($result.parsed.source)" }
  if ($ExpectedSha256 -and $result.parsed.sha256 -ne $ExpectedSha256) {
    $result.defects += "SHA_MISMATCH: actual=$($result.parsed.sha256) expected=$ExpectedSha256"
  }
  if ($ExpectedPath -and -not [string]::Equals([string]$result.parsed.db, $ExpectedPath, [StringComparison]::OrdinalIgnoreCase)) {
    $result.defects += "DB_PATH_MISMATCH: actual=$($result.parsed.db) expected=$ExpectedPath"
  }
  $result.verdict = $(if ($result.defects.Count -eq 0) { 'PASS' } else { 'FAIL' })
  return $result
}

function Resolve-H2Jar {
  $dir = Join-Path $env:USERPROFILE ".m2\repository\com\h2database\h2\$H2_TOOL_VERSION"
  $p = Resolve-FirstFile @((Join-Path $dir 'h2-*.jar'))
  if ($p) { return $p }
  return Resolve-FirstFile @((Join-Path $env:USERPROFILE '.m2\repository\com\h2database\h2\*\h2-*.jar'))
}

function Invoke-H2Scalar {
  param([string]$H2Jar, [string]$Url, [string]$Sql)
  $raw = @(& java -cp $H2Jar org.h2.tools.Shell -url $Url -user sa -password '' -sql $Sql 2>&1)
  $code = $LASTEXITCODE
  $text = ($raw -join "`n")
  $m = [regex]::Match($text, '(?m)^\s*(-?\d+)\s*$')
  return [ordered]@{
    exit = $code
    value = $(if ($m.Success) { [int]$m.Groups[1].Value } else { $null })
    raw = $text
  }
}

function Invoke-PlatformRegistration {
  # 把登记 SQL 幂等应用到窗口自有 H2 副本，并在起服前断言 system_key 归属与 producer 映射已登记。
  # 断言不过返回 verdict=FAIL，由调用方中止开窗（不起平台后端）。
  param([string]$DbFile, [string]$RunDir)
  $result = [ordered]@{
    dbFile = $DbFile; dbExists = (Test-Path $DbFile)
    sqlFile = $null; sqlSha256 = $null; h2Jar = $null
    applyExit = $null; assertions = @(); verdict = 'NOT_RUN'; reason = $null
  }
  if (-not $result.dbExists) { $result.reason = 'DB_COPY_MISSING'; return $result }
  $h2 = Resolve-H2Jar
  $result.h2Jar = $h2
  if (-not $h2) { $result.reason = 'H2_JAR_MISSING'; return $result }
  if (-not (Test-Path $PLATFORM_SYSTEMS_SQL)) { $result.reason = 'REGISTRATION_SQL_MISSING'; return $result }

  $sqlText = Get-Content -LiteralPath $PLATFORM_SYSTEMS_SQL -Raw -Encoding utf8
  $extra = @"

-- 窗口侧补登：workflow 生产者 → 系统归属（幂等；只作用于窗口自有副本）
INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'mobile-bank-jiuwen-java-workflow', 'mobile-bank-jiuwen-java', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'mobile-bank-jiuwen-java-workflow');
"@
  $sqlOut = Join-Path $RunDir 'platform-data\registration.sql'
  Set-Content -LiteralPath $sqlOut -Value ($sqlText + $extra) -Encoding utf8
  $result.sqlFile = $sqlOut
  $result.sqlSha256 = (Get-FileHash -Path $sqlOut -Algorithm SHA256).Hash.ToLowerInvariant()

  $dbBase = $DbFile -replace '\.mv\.db$', ''
  $url = "jdbc:h2:file:$dbBase;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
  $applyRaw = @(& java -cp $h2 org.h2.tools.RunScript -url $url -user sa -password '' -script $sqlOut 2>&1)
  $result.applyExit = $LASTEXITCODE
  if ($result.applyExit -ne 0) {
    $result.reason = 'REGISTRATION_APPLY_FAILED: ' + (($applyRaw | Select-Object -Last 3) -join ' | ')
    return $result
  }

  $checks = @(
    [ordered]@{
      id = 'obs_system.resource_service_names'
      sql = "SELECT COUNT(*) FROM obs_system WHERE system_key='mobile-bank-jiuwen-java' AND resource_service_names LIKE '%mobile-bank-jiuwen-java-workflow%'"
      expected = 1
    },
    [ordered]@{
      id = 'obs_system_producer.workflow'
      sql = "SELECT COUNT(*) FROM obs_system_producer WHERE producer='mobile-bank-jiuwen-java-workflow' AND system_key='mobile-bank-jiuwen-java'"
      expected = 1
    }
  )
  foreach ($c in $checks) {
    $r = Invoke-H2Scalar -H2Jar $h2 -Url $url -Sql $c.sql
    $ok = ($r.exit -eq 0 -and $r.value -eq $c.expected)
    $result.assertions += [ordered]@{ id = $c.id; sql = $c.sql; exit = $r.exit; value = $r.value; expected = $c.expected; ok = $ok }
    if (-not $ok) {
      $result.reason = "REGISTRATION_ASSERT_FAILED: $($c.id) value=$($r.value)"
      return $result
    }
  }
  $result.verdict = 'PASS'
  return $result
}

function Invoke-RestProbe {
  param([string]$Url, [int]$TimeoutSec = 10)
  try {
    $resp = Invoke-WebRequest -Uri $Url -Method 'GET' -TimeoutSec $TimeoutSec -SkipHttpErrorCheck
    $text = [string]$resp.Content
    if ($text.Length -gt 2000) { $text = $text.Substring(0, 2000) + '...[truncated]' }
    $body = $null
    try { $body = $text | ConvertFrom-Json } catch { }
    return [ordered]@{
      url = $Url; status = [int]$resp.StatusCode
      ok = ([int]$resp.StatusCode -ge 200 -and [int]$resp.StatusCode -lt 300)
      contentType = [string]$resp.Headers['Content-Type']; body = $(if ($null -ne $body) { $body } else { $text }); error = $null
    }
  } catch {
    return [ordered]@{ url = $Url; status = $null; ok = $false; body = $null; error = $_.Exception.Message }
  }
}

function Invoke-PlatformProbes {
  # 平台查询证据：进程活着不算证据，逐条记录实际 HTTP 返回。
  param([string]$RunDir, [string]$BackendUrl = 'http://127.0.0.1:9090', [string]$CollectorHealthUrl = 'http://127.0.0.1:13133/')
  $dir = Join-Path $RunDir 'evidence\platform'
  New-Item -ItemType Directory -Path $dir -Force | Out-Null
  $health = Invoke-RestProbe -Url "$BackendUrl/health"
  Write-JsonFile (Join-Path $dir 'health.json') $health
  $collectorHealth = Invoke-RestProbe -Url $CollectorHealthUrl
  Write-JsonFile (Join-Path $dir 'collector-health.json') $collectorHealth

  $targets = @(
    @{ name = 'diagnostics-dead-keys'; url = "$BackendUrl/diagnostics/dead-keys" },
    @{ name = 'settings-collection'; url = "$BackendUrl/settings/collection" }
  )
  if ($TraceId) { $targets += @{ name = "trace-$TraceId"; url = "$BackendUrl/api/v1/traces/$TraceId" } }
  if ($SessionId) { $targets += @{ name = "session-$SessionId"; url = "$BackendUrl/api/v1/sessions/$SessionId" } }
  $queries = @()
  foreach ($t in $targets) {
    $r = Invoke-RestProbe -Url $t.url
    $queries += [ordered]@{
      name = $t.name; url = $t.url; status = $r.status; ok = $r.ok
      verdict = $(if ($r.ok) { 'OK' } else { 'ENDPOINT_NOT_AVAILABLE' })
      body = $r.body; error = $r.error
    }
  }
  $healthOk = $health.ok -and ($health.body -is [System.Management.Automation.PSCustomObject]) -and ($health.body.code -eq 0)
  $receipt = [ordered]@{
    at = (Get-Date).ToUniversalTime().ToString('o')
    health = $health; collectorHealth = $collectorHealth
    healthVerdict = $(if ($healthOk) { 'PASS' } else { 'FAIL' })
    collectorHealthVerdict = $(if ($collectorHealth.ok) { 'PASS' } else { 'FAIL' })
    queries = $queries
    note = '进程存活不等于数据可用；非 2xx 记 ENDPOINT_NOT_AVAILABLE，不冒充查询成功'
  }
  Write-JsonFile (Join-Path $dir 'platform-probe.json') $receipt
  return $receipt
}

# ---------- 校验 ----------

function Invoke-Validate {
  param([object[]]$Specs)
  $defects = @()

  # a) 端口
  $snapshot = @(Get-Listeners $ALL_DECLARED)
  $declaredOccupied = @(Get-Occupancy $ALL_DECLARED $snapshot)
  $forbiddenOccupied = @(Get-Occupancy $FORBIDDEN $snapshot)
  $p05Occupied = @(Get-Occupancy $SHARED_WITH_P05 $snapshot)
  $otherWindow = @(Get-Occupancy $OTHER_WINDOW $snapshot)
  if ($declaredOccupied.Count -gt 0) { $defects += "PORT_OCCUPIED: $($declaredOccupied.port -join ',')" }
  if ($p05Occupied.Count -gt 0) { $defects += "P05_SHARED_PORT_OCCUPIED: 18411（P05 未收尾）" }

  # b) 产物与启动路径
  $componentList = @()
  foreach ($s in $Specs) {
    if (-not $s.artifact) {
      if ($s.stack -eq 'platform') {
        $defects += "PLATFORM_ARTIFACT_MISSING: $($s.name)"
      } elseif ($s.name -eq 'legacy-backend' -and (Test-Path (Join-Path $repoRoot 'pom.xml'))) {
        $defects += "BUILD_REQUIRED: legacy-backend（target 无 jar，需 mvn package 且复用现有 m2；本模式不执行构建）"
      } else {
        $defects += "ARTIFACT_MISSING: $($s.name)"
      }
    }
    elseif ($s.name -eq 'legacy-ui' -and -not (Test-Path $s.artifact)) { $defects += "UI_DEPS_MISSING: $($s.artifact)" }
    if (-not (Test-Path $s.workdir)) { $defects += "WORKDIR_MISSING: $($s.name)=$($s.workdir)" }
    $componentList += [ordered]@{
      name = $s.name; stack = $s.stack; ports = $s.ports; artifact = $s.artifact; ready = $s.readyRule
      fingerprint = (Get-ArtifactFingerprint $s.artifact)
    }
  }

  # b2) nested 依赖新鲜度：fat jar 内嵌 common jar 必须等于本次 reactor 构建的参照 jar
  $wfSpec = $Specs | Where-Object { $_.name -eq 'jiuwen-workflow' } | Select-Object -First 1
  $freshness = $null
  if ($wfSpec -and $wfSpec.artifact) {
    $freshness = Test-NestedCommonFreshness -FatJarPath $wfSpec.artifact
    foreach ($d in $freshness.defects) { $defects += $d }
  } else {
    $freshness = [ordered]@{ verdict = 'NOT_RUN'; reason = 'workflow artifact missing'; defects = @() }
  }

  # c) m2 复用（不建私有副本）
  $m2Ok = Test-Path $MavenRepo
  if (-not $m2Ok) { $defects += "MAVEN_REPO_MISSING: $MavenRepo" }

  # d) 接缝数据集：默认逐栈构建；显式 -FixtureDataset 只作覆盖且必须过结构闸
  $datasetOk = $true
  $datasetInfo = [ordered]@{ mode = $(if ($FixtureDataset) { 'explicit' } else { 'built' }); path = $FixtureDataset; stacks = @(); ok = $true }
  if ($SwitchOff) {
    $datasetInfo.mode = 'disabled-by-switch-off'
    $datasetInfo.ok = $true
  } elseif ($FixtureDataset) {
    $full = [IO.Path]::GetFullPath($FixtureDataset)
    if (-not $full.StartsWith((Join-Path $repoRoot 'tmp\test'), [StringComparison]::OrdinalIgnoreCase)) {
      $defects += "FIXTURE_DATASET_OUTSIDE_TMP_TEST: $full"; $datasetOk = $false
    } elseif (-not (Test-Path $full)) {
      $defects += "FIXTURE_DATASET_MISSING: $full"; $datasetOk = $false
    } else {
      $struct = Test-DatasetStructure $full
      $datasetInfo.stacks += [ordered]@{ stack = 'both'; dataset = $full; structure = $struct.checks; defects = $struct.defects }
      if (-not $struct.ok) { $defects += $struct.defects; $datasetOk = $false }
    }
    $datasetInfo.ok = $datasetOk
  } elseif ($SkipDatasetBuild) {
    $defects += 'DATASET_BUILD_DISABLED_NO_SOURCE: -SkipDatasetBuild 只能与 -FixtureDataset 同时使用'
    $datasetOk = $false; $datasetInfo.ok = $false
  } else {
    $previewRoot = Join-Path $repoRoot "tmp/test/p10-dual-stack-window-1108/dataset-preview/$RunId"
    foreach ($stack in @('legacy', 'jiuwen')) {
      $outDir = Join-Path $previewRoot "$stack-data"
      $build = Invoke-DatasetBuild -Target $stack -OutDir $outDir
      if ($build.exit -ne 0) {
        $defects += ("DATASET_BUILD_FAILED: {0} exit={1} status={2} reason={3}" -f $stack, $build.exit, $build.status, $build.reason)
        $datasetOk = $false
        $datasetInfo.stacks += [ordered]@{ stack = $stack; build = $build; structure = $null; defects = @() }
        continue
      }
      $struct = Test-DatasetStructure $build.datasetPath
      $datasetInfo.stacks += [ordered]@{ stack = $stack; build = $build; structure = $struct.checks; defects = $struct.defects }
      if (-not $struct.ok) { $defects += $struct.defects; $datasetOk = $false }
    }
    $datasetInfo.ok = $datasetOk
  }

  # d2) 平台侧：制品、token、H2 种子库、Redis 降级原因（不触碰共享 6379）
  $platformInfo = [ordered]@{ enabled = (-not $SkipPlatform); artifacts = @(); config = $null; token = $null; seedDb = $null; redis = $null; ok = $true }
  if (-not $SkipPlatform) {
    foreach ($s in @($Specs | Where-Object { $_.stack -eq 'platform' })) {
      $platformInfo.artifacts += [ordered]@{
        name = $s.name; artifact = $s.artifact; exists = [bool]($s.artifact -and (Test-Path $s.artifact))
        fingerprint = (Get-ArtifactFingerprint $s.artifact)
      }
    }
    $platformInfo.config = [ordered]@{ path = $COLLECTOR_CONFIG; exists = (Test-Path $COLLECTOR_CONFIG) }
    if (-not (Test-Path $COLLECTOR_CONFIG)) { $defects += "PLATFORM_ARTIFACT_MISSING: collector-config=$COLLECTOR_CONFIG"; $platformInfo.ok = $false }
    $tokenInfo = Get-IngestTokenInfo
    $platformInfo.token = [ordered]@{
      source = $tokenInfo.source; ok = [bool]$tokenInfo.ok; reason = $tokenInfo.reason
      sha256Prefix = $(if ($tokenInfo.sha256) { $tokenInfo.sha256.Substring(0, 12) } else { $null }); length = $tokenInfo.length
    }
    if (-not $tokenInfo.ok) { $defects += $tokenInfo.reason; $platformInfo.ok = $false }
    $platformInfo.seedDb = [ordered]@{ path = $PLATFORM_SEED_DB; exists = (Test-Path $PLATFORM_SEED_DB); bytes = $(if (Test-Path $PLATFORM_SEED_DB) { (Get-Item $PLATFORM_SEED_DB).Length } else { 0 }) }
    if (-not (Test-Path $PLATFORM_SEED_DB)) { $defects += 'PLATFORM_SEED_DB_MISSING'; $platformInfo.ok = $false }
    $platformInfo.registration = [ordered]@{
      sql = $PLATFORM_SYSTEMS_SQL; exists = (Test-Path $PLATFORM_SYSTEMS_SQL)
      sha256 = $(if (Test-Path $PLATFORM_SYSTEMS_SQL) { (Get-FileHash -Path $PLATFORM_SYSTEMS_SQL -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null })
      h2Tool = (Resolve-H2Jar)
      appliedTo = 'window-owned copy only'
      assertions = @('obs_system.resource_service_names contains mobile-bank-jiuwen-java-workflow', 'obs_system_producer maps mobile-bank-jiuwen-java-workflow -> mobile-bank-jiuwen-java')
      gate = 'REGISTRATION_ASSERT_FAILED 时中止开窗，不起平台后端'
    }
    if (-not (Test-Path $PLATFORM_SYSTEMS_SQL)) { $defects += "PLATFORM_REGISTRATION_SQL_MISSING: $PLATFORM_SYSTEMS_SQL"; $platformInfo.ok = $false }
    if (-not (Resolve-H2Jar)) { $defects += "H2_TOOL_JAR_MISSING: $H2_TOOL_VERSION"; $platformInfo.ok = $false }
    $platformInfo.redis = [ordered]@{
      host = '127.0.0.1'; port = $PLATFORM_REDIS_PORT; database = 6; started = $false
      reason = 'NOT_STARTED: NO_OWNED_REDIS_BINARY + SHARED_6379_FORBIDDEN'
    }
    # 9090/9092 若被其他会话占用，只记录观察结果，不停止未知进程；本窗改用隔离端口
    $platformInfo.portIsolation = [ordered]@{
      backend = $PlatformBackendPort; management = $PlatformMgmtPort
      reason = '默认端口可能被其他会话占用；本窗只使用隔离端口，不停止未知进程'
      foreign = @($snapshot | Where-Object { $_.port -in @(9090, 9092) } | ForEach-Object {
          [ordered]@{ port = $_.port; pid = $_.pid; processName = $_.processName; createdAt = $_.createdAt }
        })
    }
  }

  # d3) 账户真源：启动器计划双注入（命令行参数 + 环境变量），路径必须是存在的绝对路径
  $accountDbInfo = [ordered]@{
    path = $ACCOUNT_DB_PATH
    isAbsolute = [IO.Path]::IsPathRooted($ACCOUNT_DB_PATH)
    exists = (Test-Path $ACCOUNT_DB_PATH)
    sha256 = $(if (Test-Path $ACCOUNT_DB_PATH) { (Get-FileHash -Path $ACCOUNT_DB_PATH -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null })
    injected = [ordered]@{
      commandLineArg = "--workflow.bank.account.db=$ACCOUNT_DB_PATH"
      environmentVariable = [ordered]@{ name = 'WORKFLOW_BANK_ACCOUNT_DB'; value = $ACCOUNT_DB_PATH }
    }
    expectedReceipt = 'source=CONFIGURED'
    ok = $true
  }
  if (-not $accountDbInfo.isAbsolute) { $defects += "ACCOUNT_DB_NOT_ABSOLUTE: $ACCOUNT_DB_PATH"; $accountDbInfo.ok = $false }
  if (-not $accountDbInfo.exists) { $defects += "ACCOUNT_DB_MISSING: $ACCOUNT_DB_PATH"; $accountDbInfo.ok = $false }

  # e) 内存（只报数；是否放行由 window 分支判定）
  $mem = Get-FreeMemoryMB

  # f) DOM 抓取能力：只解析参数与计划，不启动浏览器、不占端口
  $domPlan = @()
  if ($CaptureDom) {
    $nodeExe = (Get-Command node -ErrorAction SilentlyContinue)?.Source
    $domScript = Join-Path $PSScriptRoot 'p10-capture-dom.mjs'
    $planPath = $null
    if ($DomPlanFile) {
      $planPath = [IO.Path]::GetFullPath($DomPlanFile)
      if (-not (Test-Path $planPath)) { $defects += "DOM_PLAN_FILE_MISSING: $planPath" }
    }
    if (-not $nodeExe) { $defects += 'DOM_CAPTURE_NODE_MISSING: node 不在 PATH' }
    if (-not (Test-Path $domScript)) { $defects += "DOM_CAPTURE_SCRIPT_MISSING: $domScript" }
    if ($nodeExe -and (Test-Path $domScript) -and (-not $planPath -or (Test-Path $planPath))) {
      $planDir = Join-Path $repoRoot 'tmp/test/p10-dual-stack-window-1108/dom/plans'
      New-Item -ItemType Directory -Path $planDir -Force | Out-Null
      foreach ($t in @(
          @{ tag = 'legacy'; url = 'http://127.0.0.1:18180/' },
          @{ tag = 'jiuwen'; url = 'http://127.0.0.1:15173/' }
        )) {
        $planOut = Join-Path $planDir ("{0}-ui.json" -f $t.tag)
        $planArgs = @($domScript, '--url', $t.url, '--tag', $t.tag, '--out', $planOut, '--dry-run')
        if ($planPath) { $planArgs += @('--plan', $planPath) }
        $raw = @(& $nodeExe @planArgs 2>&1)
        $code = $LASTEXITCODE
        $dryFile = "$planOut.dryrun.json"
        $domPlan += [ordered]@{
          tag = $t.tag; url = $t.url; exit = $code
          dryRunReceipt = $(if (Test-Path $dryFile) { $dryFile } else { $null })
          output = ($raw -join "`n")
        }
        if ($code -ne 0) { $defects += "DOM_CAPTURE_PLAN_FAILED: $($t.tag) exit=$code" }
      }
    }
  }

  return [ordered]@{
    verdict = $(if ($defects.Count -eq 0) { 'PASS' } else { 'FAIL' })
    defects = $defects
    ports = [ordered]@{
      declared = $ALL_DECLARED; declaredOccupied = $declaredOccupied; forbiddenOccupied = $forbiddenOccupied
      p05SharedOccupied = $p05Occupied; otherWindowOccupied = $otherWindow
      note = '只读 netstat 快照；6379 属共享资源，只观察'
    }
    memory = [ordered]@{ freeMB = $mem.freeMB; totalMB = $mem.totalMB; floorMB = $MemoryFloorMB; passed = ($mem.freeMB -ge $MemoryFloorMB) }
    maven = [ordered]@{ repo = $MavenRepo; reused = $m2Ok; privateCopy = $false }
    dataset = $datasetInfo
    freshness = $freshness
    accountDb = $accountDbInfo
    platform = $platformInfo
    switch = [ordered]@{ off = [bool]$SwitchOff; fixtureEnabled = (-not $SwitchOff) }
    domCapture = [ordered]@{
      requested = [bool]$CaptureDom; mode = 'plan-only'; browserLaunched = $false; portsTouched = @()
      targets = $domPlan
      note = 'validate 只解析参数并输出抓取计划；真实渲染只在 window READY 后执行'
    }
    components = $componentList
    runtime = 'NOT_RUN'
  }
}

# ---------- 回收 ----------

# owners.json 的 createdAt 由 Get-CimTime 记为 UTC(ISO)。落盘后再次读取时，PowerShell 7 的
# ConvertFrom-Json 会把它自动转成 [datetime]（Kind=Utc），一旦 [string] 化就变成无时区标记的
# 本地化文本；Test-PidIdentity 用 [datetime]::Parse 直接解析这种文本会被当成本地时间，
# 与本地的进程 CreationDate 相差一个时区（本机 8 小时），导致整批 SKIPPED_IDENTITY_MISMATCH。
# 这里统一升到 UTC 再比较，只做时区归一，不改任何归属判据（pid_not_found / ±1s 容差保持不变）。
function ConvertTo-UtcInstant([object]$Value) {
  if ($null -eq $Value) { return $null }
  if ($Value -is [datetime]) { return $Value.ToUniversalTime() }
  if ($Value -is [datetimeoffset]) { return $Value.UtcDateTime }
  $text = [string]$Value
  if ([string]::IsNullOrWhiteSpace($text)) { return $null }
  # 无时区标记的字符串按 UTC 解释（owners.json 的唯一写入方 Get-CimTime 就是 UTC）。
  return [datetime]::Parse($text, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::AssumeUniversal)
}

function Invoke-P10Recycle {
  param([string]$RunDir, [int[]]$Ports, [object[]]$Started)
  # 与 P05 同一判据：先核 PID+创建时刻，再停进程树；只停本轮登记过的进程，绝不按名字或端口乱杀。
  $receipt = [ordered]@{
    startedAt = (Get-Date).ToUniversalTime().ToString('o')
    order = @('jiuwen-agent-*', 'jiuwen-workflow', '*-ui', 'mock-reranker', 'fixture-model', 'platform-collector', 'platform-backend')
    stopped = @(); skipped = @(); pidsAfter = @(); portsAfter = @(); verified = $false
  }
  $sorted = @($Started | Sort-Object { $_.name } )
  # 反向启动顺序：最后起的先停
  $sorted = @($sorted | Sort-Object -Property @{ Expression = { if ($_.name -like 'jiuwen-agent-*') { 0 } elseif ($_.name -eq 'jiuwen-workflow') { 1 } elseif ($_.name -like '*-ui') { 2 } elseif ($_.name -eq 'mock-reranker') { 3 } elseif ($_.name -eq 'fixture-model') { 4 } elseif ($_.name -eq 'platform-collector') { 5 } elseif ($_.name -eq 'platform-backend') { 6 } else { 7 } } })
  foreach ($entry in $sorted) {
    # 统一归一为 UTC 再比较（见 ConvertTo-UtcInstant 说明）；判据本身仍由 Test-PidIdentity 执行。
    $expectedUtc = ConvertTo-UtcInstant $entry.createdAt
    $identity = Test-PidIdentity $entry.pid $(if ($expectedUtc) { $expectedUtc.ToString('o') } else { $null })
    if ($identity.reason -eq 'pid_not_found') {
      $receipt.stopped += [ordered]@{ name = $entry.name; pid = $entry.pid; alreadyExited = $true }
      continue
    }
    if (-not $identity.ok) {
      $receipt.skipped += [ordered]@{ name = $entry.name; pid = $entry.pid; reason = "IDENTITY_MISMATCH: $($identity.reason)"; expected = $identity.expected; actual = $identity.actual }
      continue
    }
    $tree = @(Get-ProcessTreeIds $entry.pid)
    foreach ($treePid in ($tree | Sort-Object -Descending)) {
      Stop-Process -Id $treePid -Force -ErrorAction SilentlyContinue
    }
    Start-Sleep -Milliseconds 500
    $receipt.stopped += [ordered]@{
      name = $entry.name; pid = $entry.pid; startedAt = $entry.startedAt
      stoppedAt = (Get-Date).ToUniversalTime().ToString('o'); treeSize = $tree.Count
      aliveAfter = [bool](Get-ProcessInfo $entry.pid)
    }
  }
  $deadline = (Get-Date).AddSeconds(30)
  do {
    $snapshot = @(Get-Listeners $Ports)
    if (-not ($snapshot | Where-Object { $FORBIDDEN -notcontains $_.port })) { break }
    Start-Sleep -Seconds 2
  } while ((Get-Date) -lt $deadline)
  foreach ($entry in $Started) { $receipt.pidsAfter += [ordered]@{ name = $entry.name; pid = $entry.pid; alive = [bool](Get-ProcessInfo $entry.pid) } }
  $snapshot = @(Get-Listeners $Ports)
  $receipt.portsAfter = @($Ports | ForEach-Object {
      $p = $_
      [ordered]@{ port = $p; listening = [bool]($snapshot | Where-Object { $_.port -eq $p }) }
    })
  $residuePorts = @($receipt.portsAfter | Where-Object { $_.listening })
  $residuePids = @($receipt.pidsAfter | Where-Object { $_.alive })
  $receipt.verified = ($residuePorts.Count -eq 0 -and $residuePids.Count -eq 0 -and $receipt.skipped.Count -eq 0)
  $receipt.endedAt = (Get-Date).ToUniversalTime().ToString('o')
  if ($RunDir) { Write-JsonFile (Join-Path $RunDir 'evidence\recycle-receipt.json') $receipt }
  return $receipt
}

# ---------- 开窗 ----------

function Invoke-Window {
  param([object[]]$Specs, [object]$Validation)
  if (-not $ConfirmRun) { throw 'WINDOW_CONFIRM_REQUIRED: 缺少 -ConfirmRun，拒绝启动任何进程' }
  if ($Validation.verdict -ne 'PASS') { throw "PREFLIGHT_FAIL: $($Validation.defects -join '; ')" }
  if (-not $Validation.memory.passed) {
    throw ("MEMORY_FLOOR_NOT_MET: free={0}MB floor={1}MB（不降门槛硬开）" -f $Validation.memory.freeMB, $Validation.memory.floorMB)
  }

  $runBase = Join-Path $repoRoot "tmp/test/p10-window-A-$RunId"
  $lockPath = Enter-RunLock $runBase $scriptName
  $runRoot = $null
  $failedAt = $null
  try {
    $runRoot = Claim-RunRoot $runBase $scriptName
    foreach ($d in @('legacy-data', 'legacy-logs', 'jiuwen-data', 'jiuwen-outbox', 'jiuwen-logs', 'runtime-data',
        'platform-data', 'platform-data\data', 'evidence', 'evidence\logs',
        'evidence\dom', 'evidence\agents', 'evidence\pl', 'evidence\restore', 'evidence\collector', 'evidence\platform', 'browser-profile')) {
      New-Item -ItemType Directory -Path (Join-Path $runRoot $d) -Force | Out-Null
    }
    # 明确不建 m2：复用现有仓库
    Write-JsonFile (Join-Path $runRoot 'evidence\preflight.json') $Validation

    # 接缝数据集：逐栈用契约构建器生成（不再直接把平铺夹具当制品）
    $datasets = @{}
    $datasetReceipts = @()
    if (-not $SwitchOff) {
      if ($FixtureDataset) {
        $full = [IO.Path]::GetFullPath($FixtureDataset)
        $struct = Test-DatasetStructure $full
        if (-not $struct.ok) { throw ("DATASET_STRUCTURE_INVALID: explicit {0} -> {1}" -f $full, ($struct.defects -join '; ')) }
        $datasets['legacy'] = $full; $datasets['jiuwen'] = $full
        $datasetReceipts += [ordered]@{ stack = 'both'; mode = 'explicit'; dataset = $full; structure = $struct.checks }
      } else {
        foreach ($stack in @('legacy', 'jiuwen')) {
          $outDir = Join-Path $runRoot "$stack-data"
          $build = Invoke-DatasetBuild -Target $stack -OutDir $outDir
          if ($build.exit -ne 0) {
            Write-JsonFile (Join-Path $runRoot "evidence\dataset-$stack.json") $build
            throw ("DATASET_BUILD_FAILED: {0} exit={1} status={2} reason={3}" -f $stack, $build.exit, $build.status, $build.reason)
          }
          $struct = Test-DatasetStructure $build.datasetPath
          $datasetReceipts += [ordered]@{ stack = $stack; mode = 'built'; build = $build; structure = $struct.checks; defects = $struct.defects }
          Write-JsonFile (Join-Path $runRoot "evidence\dataset-$stack.json") $datasetReceipts[-1]
          if (-not $struct.ok) { throw ("DATASET_STRUCTURE_INVALID: {0} -> {1}" -f $stack, ($struct.defects -join '; ')) }
          $datasets[$stack] = $build.datasetPath
        }
      }
    }
    Write-JsonFile (Join-Path $runRoot 'evidence\datasets.json') $datasetReceipts

    # 平台侧：真实 token 只注入不进证据；H2 用自有副本；Redis 无自有二进制 → 记降级
    $tokenInfo = Get-IngestTokenInfo
    $platformFailures = @()
    if (-not $SkipPlatform) {
      $seedCopy = Join-Path $runRoot 'platform-data\data\observability.mv.db'
      if (Test-Path $PLATFORM_SEED_DB) {
        Copy-Item -Path $PLATFORM_SEED_DB -Destination $seedCopy -Force
      }
      # 起服前把登记数据幂等应用到窗口自有副本；断言不过直接中止，不带病起服
      $registration = Invoke-PlatformRegistration -DbFile $seedCopy -RunDir $runRoot
      Write-JsonFile (Join-Path $runRoot 'evidence\platform\platform-registration.json') $registration
      if ($registration.verdict -ne 'PASS') {
        throw ("PLATFORM_REGISTRATION_FAILED: {0}" -f $registration.reason)
      }
      # 后端用隔离端口：collector 导出地址必须同源改写，否则数据打不到本窗后端
      $localCollectorConfig = Join-Path $runRoot 'platform-data\collector-config.yaml'
      if (Test-Path $COLLECTOR_CONFIG) {
        $cfgText = Get-Content -Path $COLLECTOR_CONFIG -Raw -Encoding utf8
        $cfgText = $cfgText -replace 'http://127\.0\.0\.1:9090', "http://127.0.0.1:$PlatformBackendPort"
        Set-Content -Path $localCollectorConfig -Value $cfgText -Encoding utf8
      }
      $platformSpecs = @($Specs | Where-Object { $_.stack -eq 'platform' })
      foreach ($ps in $platformSpecs) {
        if ($ps.name -eq 'platform-collector' -and (Test-Path $localCollectorConfig)) {
          $ps.args = @('--config', $localCollectorConfig)
        }
      }
      Write-JsonFile (Join-Path $runRoot 'evidence\platform\platform-specs.json') ([ordered]@{
          at = (Get-Date).ToUniversalTime().ToString('o')
          otlpEndpoint = $OtlpEndpoint
          localCollectorConfig = [ordered]@{ path = $localCollectorConfig; exists = (Test-Path $localCollectorConfig); rewrittenTo = "http://127.0.0.1:$PlatformBackendPort" }
          components = @($platformSpecs | ForEach-Object { [ordered]@{ name = $_.name; file = $_.file; artifact = $_.artifact; ports = $_.ports; args = $_.args } })
          token = [ordered]@{
            source = $tokenInfo.source; ok = [bool]$tokenInfo.ok; reason = $tokenInfo.reason
            sha256Prefix = $(if ($tokenInfo.sha256) { $tokenInfo.sha256.Substring(0, 12) } else { $null }); length = $tokenInfo.length
          }
          redis = [ordered]@{ host = '127.0.0.1'; port = $PLATFORM_REDIS_PORT; database = 6; started = $false; reason = 'NOT_STARTED: NO_OWNED_REDIS_BINARY + SHARED_6379_FORBIDDEN' }
          h2Seed = [ordered]@{ source = $PLATFORM_SEED_DB; exists = (Test-Path $PLATFORM_SEED_DB); copy = $seedCopy; copyExists = (Test-Path $seedCopy) }
        })
    }

    $meta = [ordered]@{ runId = $RunId; runRoot = $runRoot; startedAt = (Get-Date).ToUniversalTime().ToString('o'); components = @(); mavenRepo = $MavenRepo; privateM2 = $false; fixtureDataset = $FixtureDataset; datasets = $datasets; otlpEndpoint = $OtlpEndpoint }
    # 8 个 agent 属于辅助观测面：单个起不来时不拆整窗，逐个记账后继续，便于拿到逐项原因
    $agentFailures = @()
    $sharedRagToken = if ($SharedProductRag) {
      [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    }

    foreach ($s in ($Specs | Sort-Object order)) {
      Write-Step ("启动 {0}（端口 {1}）" -f $s.name, ($s.ports -join ','))
      $failedAt = $s.name
      $env = @{}
      if ($s.stack -in @('legacy', 'jiuwen')) {
        $env = (Get-SeamEnv $(if ($datasets.ContainsKey($s.stack)) { $datasets[$s.stack] } else { $null })).Clone()
      }
      if ($s.name -eq 'legacy-backend') {
        # 账户真源：与命令行参数同值的环境变量注入；两条都成立时回执必须是 source=CONFIGURED
        $env['WORKFLOW_BANK_ACCOUNT_DB'] = $ACCOUNT_DB_PATH
        if ($SharedProductRag) {
          $s.args = @($s.args) + @('--rag.enabled=true', '--bank.shared-rag.enabled=true')
          $env['BANK_SHARED_RAG_TOKEN'] = $sharedRagToken
        }
      }
      if ($s.name -eq 'jiuwen-workflow') {
        # agent 模式要求模型三元组非空；指向回环确定性模型（mode A，不声明真实模型质量）
        $env['MODEL_API_BASE'] = "http://127.0.0.1:$FixtureModelPort/v1"
        $env['MODEL_API_KEY'] = 'dummy'
        $env['MODEL_NAME'] = 'bank-fixture-a'
        if ($SharedProductRag) {
          $env['WORKFLOW_BANK_SHARED_RAG_URL'] = 'http://127.0.0.1:8080/internal/bank/product-knowledge'
          $env['WORKFLOW_BANK_SHARED_RAG_TOKEN'] = $sharedRagToken
        }
        # 真实 ingest token 走环境变量（Spring 宽松绑定 workflow.bank.ingest-token），不进命令行
        if ($tokenInfo.ok) { $env['WORKFLOW_BANK_INGEST_TOKEN'] = [string]$tokenInfo.token }
        $s.args = @($s.args) + @(
          "--workflow.bank.otlp.endpoint=$OtlpEndpoint",
          "--workflow.bank.data-dir=$(Join-Path $runRoot 'runtime-data')",
          '--workflow.bank.trace.sample-rate=1.0'
        )
      }
      if ($s.name -like 'jiuwen-agent-*') {
        # agent 侧 OTLP 注入；采样与导出协议显式声明，避免「进程起来但没上报」
        $env['OTEL_EXPORTER_OTLP_ENDPOINT'] = $OtlpEndpoint
        $env['OTEL_EXPORTER_OTLP_PROTOCOL'] = 'grpc'
        $env['OTEL_SERVICE_NAME'] = $s.name
      }
      if ($s.stack -eq 'platform') {
        if ($tokenInfo.ok) { $env['OBS_INGEST_TOKEN'] = [string]$tokenInfo.token }
        $env['OBS_REDIS_HOST'] = '127.0.0.1'
        $env['OBS_REDIS_PORT'] = "$PLATFORM_REDIS_PORT"
        $env['OBS_REDIS_DATABASE'] = '6'
      }
      if ($s.name -eq 'jiuwen-ui') {
        # 同一份原 UI 源码，代理目标改成 jiuwen workflow-bank；vite loadEnv 会读进程环境里的 VITE_*
        $env = @{
          VITE_BACKEND_HOST = '127.0.0.1'
          VITE_BACKEND_PORT = '18411'
          VITE_API_PATH = '/api/jiuwen/workflow-bank/chat'
        }
      }
      $effectiveWorkdir = $s.workdir
      if ($s.PSObject.Properties['needsPlatformCwd'] -and $s.needsPlatformCwd) {
        # H2 是相对 cwd 的 ./data/observability：平台后端只在自有目录下工作，不写仓库 data/
        $effectiveWorkdir = Join-Path $runRoot 'platform-data'
      }
      if ($s.PSObject.Properties['needsBankConfig'] -and $s.needsBankConfig) {
        # 每个 agent 独立工作目录 + carrier 级 application-intent_local.yml
        $agentWork = Join-Path $runRoot ("work\" + $s.name)
        New-Item -ItemType Directory -Path $agentWork -Force | Out-Null
        $bankYml = @"
bank:
  demo:
    llm:
      provider: OpenAI
      api-key: 'dummy-fixture'
      api-base: 'http://127.0.0.1:$FixtureModelPort/v1'
      model-name: 'bank-fixture-a'
      ssl-verify: true
      temperature: 0.0
      top-p: 0.8
      timeout: 120s
      completion-timeout: 300s
      max-iterations: 12
    reranker:
      api-key: 'dummy-reranker'
      api-base: 'http://127.0.0.1:18199'
      model-name: 'mock-reranker'
      timeout-seconds: 30
      max-retries: 1
      extra-body: {}
"@
        Set-Content -LiteralPath (Join-Path $agentWork 'application-intent_local.yml') -Value $bankYml -Encoding utf8
        $effectiveWorkdir = $agentWork
      }
      $proc = Start-OwnedProcess -Name $s.name -FilePath $s.file -ArgumentList $s.args -WorkingDirectory $effectiveWorkdir `
        -EnvVars $env -LogDir (Join-Path $runRoot 'evidence\logs') -Stack $s.stack -Ports $s.ports
      $script:Started += $proc
      # owner 记录逐进程追加落盘
      $ownerFile = Join-Path $runRoot 'evidence\owners.json'
      $owners = @(if (Test-Path $ownerFile) { (Read-JsonFile $ownerFile) } else { @() })
      $owners += [ordered]@{
        name = $proc.name; stack = $proc.stack; pid = $proc.pid; createdAt = $proc.createdAt
        # 同一时刻的本地表达：外部脚本读 owners.json 时不必再猜时区（createdAt 仍是 UTC 原值）。
        createdAtLocal = $(if ($proc.createdAt) { (ConvertTo-UtcInstant $proc.createdAt).ToLocalTime().ToString('o') } else { $null })
        startedAt = $proc.startedAt; commandLine = $proc.commandLine; ports = $proc.ports
        stdout = $proc.stdout; stderr = $proc.stderr
        # 环境见证：只记启动器显式注入的键（不含任何密钥值以外的环境），标注来源为启动器注入，
        # 子进程是否真正生效仍以 PL-4 接口值/日志为独立佐证。
        envWitness = [ordered]@{
          source = 'injected-by-launcher-at-spawn'
          keys = @($env.Keys | Sort-Object | ForEach-Object { [ordered]@{ key = $_; value = (Get-MaskedEnvValue $_ ([string]$env[$_])) } })
        }
      }
      Write-JsonFile $ownerFile $owners

      if ($s.readyKind -eq 'http') {
        $predicate = if ($s.name -eq 'platform-backend') {
          # 平台健康接口以 code=0 为准（body.status 字段在 ApiResponse 里位于 data 段）
          { param($body, $response) [int]$response.StatusCode -eq 200 -and $body.code -eq 0 }
        } else {
          { param($body, $response) $response.StatusCode -ge 200 -and $response.StatusCode -lt 300 -and (($null -eq $body) -or ($body.status -ne 'DOWN')) }
        }
        $ready = Wait-HttpPredicate -Url $s.readyUrl -Predicate $predicate -TimeoutSec $ReadyTimeoutSec -Name $s.name -ProcessId $proc.pid
      } else {
        $ready = Wait-TcpPort ($s.ports[0]) $(if ($s.name -like 'jiuwen-agent-*') { $AgentReadyTimeoutSec } else { $ReadyTimeoutSec }) $s.name
      }
      $own = if ($ready.ok) { Test-ListenerOwned $s.ports[0] $proc.pid (Get-Listeners $s.ports) } else { @{ ok = $false; reason = 'not_ready' } }
      $ok = $ready.ok -and $own.ok
      $meta.components += [ordered]@{ name = $s.name; stack = $s.stack; pid = $proc.pid; ports = $s.ports; ready = $ok; probe = @{ ready = $ready; listener = $own } }
      if (-not $ok) {
        if ($s.stack -eq 'platform') {
          # 观测面起不来按真实原因逐项记录，不拆业务窗，也不冒充 READY
          $platformFailures += [ordered]@{
            name = $s.name; pid = $proc.pid; ports = $s.ports; ready = $ready; listener = $own
            stderrLog = $proc.stderr; stdoutLog = $proc.stdout; aliveAfter = [bool](Get-ProcessInfo $proc.pid)
          }
          $failedAt = $null
          continue
        }
        if ($s.name -like 'jiuwen-agent-*') {
          $agentFailures += [ordered]@{ name = $s.name; pid = $proc.pid; ready = $ready; listener = $own
            stderrLog = $proc.stderr; stdoutLog = $proc.stdout
            aliveAfter = [bool](Get-ProcessInfo $proc.pid) }
          $failedAt = $null
          continue
        }
        throw ("READY_FAIL: {0}：{1} / {2}" -f $s.name, $ready.error, $own.reason)
      }
      $failedAt = $null
    }

    $meta.finishedAt = (Get-Date).ToUniversalTime().ToString('o')
    $meta.agentFailures = $agentFailures
    $meta.platformFailures = $platformFailures
    $meta.fixtureEnabled = (-not $SwitchOff)

    # 平台查询证据：进程存活不算证据，逐条记录实际返回
    $platformProbe = $null
    if (-not $SkipPlatform) {
      $platformProbe = Invoke-PlatformProbes -RunDir $runRoot -BackendUrl "http://127.0.0.1:$PlatformBackendPort"
      $meta.platform = [ordered]@{
        started = @($meta.components | Where-Object { $_.stack -eq 'platform' -and $_.ready } | ForEach-Object { $_.name })
        failures = $platformFailures
        probe = $platformProbe
        token = [ordered]@{ sha256Prefix = $(if ($tokenInfo.sha256) { $tokenInfo.sha256.Substring(0, 12) } else { $null }); length = $tokenInfo.length; ok = [bool]$tokenInfo.ok }
        otlpEndpoint = $OtlpEndpoint
        redis = [ordered]@{ started = $false; reason = 'NOT_STARTED: NO_OWNED_REDIS_BINARY + SHARED_6379_FORBIDDEN' }
      }
    } else {
      $meta.platform = [ordered]@{ skipped = $true; reason = 'SkipPlatform' }
    }

    # 账户真源回执：启动器双注入（命令行参数 + 环境变量）；正式窗必须 source=CONFIGURED
    $accountDbSha = $(if (Test-Path $ACCOUNT_DB_PATH) { (Get-FileHash -Path $ACCOUNT_DB_PATH -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null })
    $accountTruth = Get-AccountTruthReceipt -LogPath (Join-Path $runRoot 'evidence\logs\legacy-backend.out.log') -ExpectedPath $ACCOUNT_DB_PATH -ExpectedSha256 $accountDbSha
    $accountTruth.injected = [ordered]@{
      commandLineArg = "--workflow.bank.account.db=$ACCOUNT_DB_PATH"
      environmentVariable = [ordered]@{ name = 'WORKFLOW_BANK_ACCOUNT_DB'; value = $ACCOUNT_DB_PATH }
    }
    Write-JsonFile (Join-Path $runRoot 'evidence\account-truth.json') $accountTruth
    $meta.accountTruth = $accountTruth

    if ($CaptureDom) {
      # 两栈原 UI 的真实渲染结果：只在 READY 后执行；抓取失败不拆窗（进程仍可供接口/DB 探针使用），
      # 但会落 FAIL 收据，避免把「没抓到」记成「渲染正常」。
      $nodeExe = (Get-Command node -ErrorAction SilentlyContinue)?.Source
      $domScript = Join-Path $PSScriptRoot 'p10-capture-dom.mjs'
      $domDir = Join-Path $runRoot 'evidence\dom'
      $domReceipts = @()
      if (-not $nodeExe) {
        $domReceipts += [ordered]@{ tag = '*'; verdict = 'FAIL'; error = 'node 不在 PATH' }
      } else {
        foreach ($t in @(
            @{ tag = 'legacy'; url = 'http://127.0.0.1:18180/' },
            @{ tag = 'jiuwen'; url = 'http://127.0.0.1:15173/' }
          )) {
          $outFile = Join-Path $domDir ("{0}-ui.json" -f $t.tag)
          $capArgs = @($domScript, '--url', $t.url, '--tag', $t.tag, '--out', $outFile,
            '--timeout-sec', "$DomTimeoutSec", '--user-data-dir', (Join-Path $runRoot "browser-profile\$($t.tag)"))
          if ($DomPlanFile) { $capArgs += @('--plan', ([IO.Path]::GetFullPath($DomPlanFile))) }
          Write-Step ("DOM 抓取 {0}（{1}）" -f $t.tag, $t.url)
          $raw = @(& $nodeExe @capArgs 2>&1)
          $code = $LASTEXITCODE
          $receipt = $null
          if (Test-Path $outFile) { $receipt = Read-JsonFile $outFile }
          $domReceipts += [ordered]@{
            tag = $t.tag; url = $t.url; exit = $code
            verdict = $(if ($receipt) { $receipt.verdict } else { 'FAIL' })
            receipt = $outFile
            error = $(if ($receipt) { $receipt.error } else { ($raw -join "`n") })
            snapshots = $(if ($receipt) { @($receipt.snapshots | ForEach-Object { $_.name }) } else { @() })
          }
        }
      }
      $meta.domCapture = [ordered]@{
        requested = $true
        executed = ($null -ne $nodeExe)
        targets = $domReceipts
        verdict = $(if (@($domReceipts | Where-Object { $_.verdict -ne 'PASS' }).Count -eq 0) { 'PASS' } else { 'FAIL' })
      }
      Write-JsonFile (Join-Path $domDir 'capture-receipt.json') $meta.domCapture
    } else {
      $meta.domCapture = [ordered]@{ requested = $false; executed = $false; targets = @(); verdict = 'NOT_RUN' }
    }

    $meta.result = $(if ($agentFailures.Count -gt 0) { 'READY_PARTIAL' } else { 'READY' })
    Write-JsonFile (Join-Path $runRoot 'run-meta.json') $meta
    Write-Step "两栈 READY：$runRoot"
    return $runRoot
  } catch {
    $err = $_.Exception.Message
    Write-Host "[window] 失败：$err"
    if ($runRoot) {
      $receipt = Invoke-P10Recycle -RunDir $runRoot -Ports $ALL_DECLARED -Started $script:Started
      Write-JsonFile (Join-Path $runRoot 'evidence\failure.json') ([ordered]@{
          failedAt = $failedAt; error = $err; at = (Get-Date).ToUniversalTime().ToString('o'); recycle = $receipt
        })
    }
    throw
  } finally {
    Exit-RunLock $lockPath
  }
}

# ---------- 离线自检 ----------

function Invoke-SelfCheck {
  param([object[]]$Specs)
  $checks = @()
  $outDir = Join-Path $repoRoot "tmp/test/p10-dual-stack-window-1108"
  New-Item -ItemType Directory -Path $outDir -Force | Out-Null

  # 1 语法解析（AST 级，不执行）
  foreach ($f in @((Join-Path $PSScriptRoot 'window-ownership.ps1'), $PSCommandPath)) {
    $tokens = $null; $errors = $null
    [System.Management.Automation.Language.Parser]::ParseFile($f, [ref]$tokens, [ref]$errors) | Out-Null
    $checks += [ordered]@{ id = 'SC-1-syntax'; target = (Split-Path -Leaf $f); ok = ($errors.Count -eq 0); detail = @($errors | ForEach-Object { $_.Message }) }
  }

  # 2 端口清单与冲突
  $snapshot = @(Get-Listeners ($ALL_DECLARED + $FORBIDDEN + $OTHER_WINDOW))
  $declaredOccupied = @(Get-Occupancy $ALL_DECLARED $snapshot)
  $conflictSet = @($ALL_DECLARED | Where-Object { $FORBIDDEN -contains $_ })
  $checks += [ordered]@{
    id = 'SC-2-ports'; ok = ($declaredOccupied.Count -eq 0 -and $conflictSet.Count -eq 0)
    declared = $ALL_DECLARED; occupied = $declaredOccupied; forbidden = $FORBIDDEN
    forbiddenDeclaredOverlap = $conflictSet; note = '6379 属共享，只读观察'
  }

  # 3 所有权/回收 dry-run（用本进程做阳性样本，不启动新进程）
  $selfPid = [int]$PID
  $selfInfo = Get-ProcessInfo $selfPid
  $selfCreated = Get-CimTime $selfInfo
  $idOk = (Test-PidIdentity $selfPid $selfCreated).ok
  $idBogus = (Test-PidIdentity 999999 $selfCreated).reason
  $idMismatch = (Test-PidIdentity $selfPid '2000-01-01T00:00:00Z').reason
  $tree = @(Get-ProcessTreeIds $selfPid)
  $checks += [ordered]@{
    id = 'SC-3-ownership-dryrun'
    ok = ($idOk -and $idBogus -eq 'pid_not_found' -and $idMismatch -eq 'creation_time_mismatch' -and $tree -contains $selfPid)
    selfPid = $selfPid; identityMatch = $idOk; bogusReason = $idBogus; mismatchReason = $idMismatch; treeContainsSelf = ($tree -contains $selfPid)
  }

  # 4 锁与领取（在自检目录内往返，不碰窗口目录）
  $lockBase = Join-Path $outDir 'lock-probe'
  $lockPath = $null; $lockOk = $false; $claimOk = $false; $claimDir = $null
  try {
    $lockPath = Enter-RunLock $lockBase $scriptName
    $second = $false
    try { Enter-RunLock $lockBase $scriptName | Out-Null } catch { $second = $true }
    $lockOk = $second
    Exit-RunLock $lockPath
    $claimDir = Claim-RunRoot $lockBase $scriptName
    $claimOk = Test-Path (Join-Path $claimDir '.run-claim')
  } finally {
    if ($lockPath) { Exit-RunLock $lockPath }
  }
  $checks += [ordered]@{ id = 'SC-4-lock-claim'; ok = ($lockOk -and $claimOk); doubleLockRejected = $lockOk; claimCreated = $claimOk; claimDir = $claimDir }

  # 5 组件清单完整性（只报告解析结果；产物缺不缺属开窗前置，不在脚本自检里判红）
  $missing = @($Specs | Where-Object { -not $_.artifact } | ForEach-Object { $_.name })
  $checks += [ordered]@{ id = 'SC-5-artifacts'; ok = $true; componentCount = $Specs.Count; missing = $missing; note = '缺产物属开窗前置（BUILD_REQUIRED/ARTIFACT_MISSING），由 validate 报；不影响脚本自检结论' }

  # 6 确认闸：不带 -ConfirmRun 时 window 必须拒绝
  $gateOk = $false
  try { Invoke-Window -Specs $Specs -Validation ([ordered]@{ verdict = 'PASS'; defects = @(); memory = [ordered]@{ passed = $true; freeMB = 0; floorMB = $MemoryFloorMB } }) }
  catch { $gateOk = ($_.Exception.Message -like 'WINDOW_CONFIRM_REQUIRED*') }
  $checks += [ordered]@{ id = 'SC-6-confirm-gate'; ok = $gateOk }

  # 7 数据集构建器可用性（信息性：缺 python/脚本由 validate 报 PYTHON_MISSING/BUILDER_MISSING）
  $pyExe = Get-PythonExe
  $checks += [ordered]@{
    id = 'SC-7-dataset-builder'; ok = $true
    python = $pyExe; builder = $DATASET_BUILDER; builderExists = (Test-Path $DATASET_BUILDER)
    note = '信息性：真实开窗前由 validate 的 dataset.stacks 判红'
  }

  # 8 nested common 探针（信息性：真实判红由 validate 的 freshness/defects 承担）
  $wfSpec = $Specs | Where-Object { $_.name -eq 'jiuwen-workflow' } | Select-Object -First 1
  $nested = if ($wfSpec -and $wfSpec.artifact) { Test-NestedCommonFreshness -FatJarPath $wfSpec.artifact }
            else { [ordered]@{ verdict = 'NOT_RUN'; reason = 'workflow artifact missing'; defects = @() } }
  $checks += [ordered]@{ id = 'SC-8-nested-common'; ok = $true; freshness = $nested; note = '信息性：不在此处判红' }

  $verdict = if (@($checks | Where-Object { -not $_.ok }).Count -eq 0) { 'SELFCHECK_PASS' } else { 'SELFCHECK_FAIL' }
  $result = [ordered]@{ schema = 'p10-dual-stack-window-selfcheck-v1'; at = (Get-Date).ToUniversalTime().ToString('o'); mode = 'selfcheck'; verdict = $verdict; checks = $checks; runtime = 'NOT_RUN' }
  Write-JsonFile (Join-Path $outDir 'selfcheck.json') $result
  return $result
}

# ---------- 主流程 ----------

function Build-LegacyBackend {
  if (Resolve-FirstFile @((Join-Path $repoRoot 'demo/mobile-bank-spring-ai/target/mobile-ai-demo-0.0.1-SNAPSHOT.jar'))) { return }
  $mvn = if (Test-Path (Join-Path $repoRoot 'mvnw.cmd')) { Join-Path $repoRoot 'mvnw.cmd' } else { 'mvn' }
  Write-Step "构建原栈（复用现有 m2=$MavenRepo，不复制副本）"
  & $mvn -q -DskipTests "-Dmaven.repo.local=$MavenRepo" package
  if ($LASTEXITCODE -ne 0) { throw 'LEGACY_BUILD_FAILED: mvn package 失败，未进入启动阶段' }
}

if ($Mode -eq 'window' -and $ConfirmRun -and $BuildLegacy) { Build-LegacyBackend }

$specs = @(@(Get-ComponentSpecs) + @(Get-PlatformSpecs))
$validation = Invoke-Validate $specs

switch ($Mode) {
  'validate' {
    Write-JsonFile (Join-Path $repoRoot "tmp/test/p10-dual-stack-window-1108\validate.json") $validation
    $validation | ConvertTo-Json -Depth 10
    exit $(if ($validation.verdict -eq 'PASS') { 0 } else { 1 })
  }
  'selfcheck' {
    $sc = Invoke-SelfCheck $specs
    $sc | ConvertTo-Json -Depth 10
    exit $(if ($sc.verdict -eq 'SELFCHECK_PASS') { 0 } else { 1 })
  }
  'window' {
    $runRoot = Invoke-Window $specs $validation
    Write-Output "RUN_ROOT=$runRoot"
    exit 0
  }
}
