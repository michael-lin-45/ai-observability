#Requires -Version 7.0
<#
.SYNOPSIS
  启动 bank-intent-acceptance-demo 的多进程形态，跑阶段① 场景并把原始响应落盘。
.DESCRIPTION
  为什么另起一个脚本而不是复用 fast-intent 那个：fast-intent 把三个 L2 runtime 塞进
  **同一个 JVM 的多个 Spring 上下文**，于是"Otel 开关走环境变量"会被 L2 继承并撞上
  ext 的必需参数缺陷（详设 79 §13-P-22 的 D1/D2，测试方案 §8-BL-7）。
  bank demo 是**每个服务一个进程、一个上下文**，各服务 `openjiuwen.service.handler: agentcore`
  （逐条抄自上游 application.yml，实测；只有入口 intent-agent-runtime 是 `agentcore-ext`），
  所以 ext 走的是**装饰**路径而不是抢 handler。

  **为什么必须"炸开 fat jar + 显式 -cp"启动（2026-10-14 实测，详设 §13-P-25）**：
  bank demo 的**五个叶子服务**（balance / transfer / wealth-advisor / wealth-purchase /
  general-assistant）的 fat jar 里**没有我方 ext**（`BOOT-INF/lib` 无
  `agent-service-adapters-agentcore-ext`，pom 也未声明），OTel 中间件的自动配置连候选都进不去 ——
  活体堆直方图里 `io.opentelemetry` 命中 0 行、运行时 handler 仍是裸
  `JiuwenCoreAgentHandler`、本地 OTLP 探针 0 命中。入口 `intent-agent-runtime` 的 pom
  **本来就声明了该 ext**（实测其 fat jar 里已有），fast-intent 也有。
  所以本脚本按服务**只补齐缺失的那几件**：某服务 jar 内已有的不再追加 —— 同一份类在 `-cp` 上出现两份
  属未验证组合，不去碰。
  `-Dloader.path` 这条捷径也实测走不通：Spring Boot 4.0.7 下系统属性确实设上了，
  但 `--debug` 的条件评估报告里没有任何 Otel* 候选、堆里 0 个 ext 类 ⇒ 未被采纳。
  于是启动方式：炸开 fat jar，`-cp` = `BOOT-INF/classes` + `BOOT-INF/lib/*` + 缺失的 ext 件
  （agentcore-ext / spec-ext / tool-guardrail，取自本地 m2），主类取 manifest 的 `Start-Class`。
  `upstream/` 一个字节不改，行为差异全在启动方式上 —— 与 AGENTS.md §2.1 的 adapter 分工一致。
  实测该方式下 balance-agent 单进程：`SdkTracerProvider`/`BatchSpanProcessor`/
  `OtlpHttpSpanExporter` 各 1 个实例、handler 变 `OtelJiuwenCoreAgentHandler`、
  探针收到 `POST /v1/traces`（application/x-protobuf），平台侧可归属对账 4/4 PASS。

  **旧闭包历史（现由 79 P-157 补正）**：`HttpRequestSpanFilter` 的 servlet 注册原只映射
  `/a2a`、`/a2a/*`、`/v1/*`（`OtelAutoConfiguration:188`）；类内另有第二张表 `HOSTED_PATHS`
  （:48-51）里确实含 `QUERY_LEGACY` 即 `/query`，但那是"请求已进过滤器之后判 deferred"用的
  ⇒ **`POST /query` 根本不经过该过滤器**，堆里有 1 个 filter 实例只说明 bean 创建了。
  本轮可归属的业务 span（`chain.*` / `llm.*` / `tool.*`）全部来自**装饰后的 handler**，
  当时与过滤器无关。1018完整OTel WIP已改为依赖可信请求observationContext，源已将观察与身份
  两个filter都注册到 `/query`，原生正负整链通过；当前必须保留该兼容映射，不能照搬旧结论。

  凭据与端点注入：`bank.demo.llm.*` 由本脚本按 gitignore 的 tmp/ 工作目录生成
  `application-intent_local.yml`（上游按 `optional:file:./application-intent_local.yml`
  从**工作目录**读取），真值不落仓库、不进命令行、不进日志。手机银行默认运行本提交锁定的 adapter 测试重排器。
  显式快照报告继续验证并使用对应的上游原始脚本。
  会话事件那条腿的 ingest token 自 10-22 起统一从权威文件
  `observability/backend/data/obs-ingest-token.txt` 读取、只经环境变量注入；
  **token 缺失时本脚本直接退出而不是静默关掉会话事件**
  （实测 `session-events.enabled=true` 而无 token 会让启动直接失败：
  `JavaSessionEventProperties.validate:47` 抛 "SessionEvent ingest token is required when enabled"）。

  就绪判据沿用 CAR-14：日志出现该服务的 `Started ...` + 端口在听，缺一即失败退出；
  只测端口会造假 READY。结束只停本脚本启动的进程，不动共用观测栈。
.PARAMETER Scenario
  balance（余额链路，矩阵第 3 行）、transfer（确认中断，第 5/6 行）、both。默认 balance。
.PARAMETER BalanceOnly
  只起 balance-agent 一个进程，并直接向它自己的 `/query` 打一轮（不经入口路由）。
  这是 BL-7 解除判据要求的最小闭环：先证明单服务遥测能到平台，再谈多服务与矩阵签收。
.PARAMETER NoSessionEvents
  只跑 trace 腿。此时 SCT/EVT 组**不得**据本轮签收（摘要里记 sessionEvents=false）。
.PARAMETER FlushWaitSec
  应答之后再等多少秒才收尾，给应用侧 BatchSpanProcessor 留出导出窗口。默认 45；传 0 表示不等（只用于排障，不得作为签收证据）。
.PARAMETER Keep
  跑完不停服务，便于手工在平台上继续点。
.EXAMPLE
  pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 -BalanceOnly
.EXAMPLE
  pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 -Scenario balance
#>
param(
  [ValidateSet('balance', 'transfer', 'both')][string]$Scenario = 'balance',
  [string]$Carrier = 'mobile-bank-jiuwen-java',
  [int]$CollectorPort = 19318,
  [int]$BackendPort = 9090,
  [int]$RerankerPort = 18099,
  # 上游快照那份 mock 只接 `POST /rerank`（实测 `POST /v1/rerank` = 404），而客户端是
  # "api-base 再拼 /rerank"，所以默认**不带** `/v1`。BL-9 的第一条判据就在这条路径上。
  [string]$RerankerBaseSuffix = '',
  [switch]$UseDiskRerankerScript,
  # Q12: explicit successful snapshot report + its full source SHA manifest.
  # Never silently source an upgraded run's mock from the older main-repository HEAD.
  [string]$RerankerSnapshotReport = '',
  # Optional pristine git archive, still checked against every original vendor SHA.
  [string]$RerankerCarrierDirectory = '',
  # Optional attested owned build; leaves upstream read-only and rejects drifted jars/extension closure.
  [string]$BankBuildProof = '',
  # P161: new Runtime must already be embedded and attested; never mix old fat jars with new classes.
  [switch]$InputTurns,
  [string]$SessionEventTokenFile = '',
  [string]$ModelEnvironmentFile = '',
  [string]$OwnedPlatformRunRoot = '',
  [int]$StartupBudgetSec = 200,
  [int]$TurnBudgetSec = 180,
  [string]$ExtVersion = '0.1.2',
  # Q10：ext 制品的来源。默认空 = 用 `~/.m2/repository`（本机日常那套）；
  # 传目录时用独立仓库，让载体跑**指定闭包**打出来的 jar，而不碰默认 m2、也不热换正在跑的进程。
  # 例：`-M2Repo D:\GitHub\jiuwen-m2-closure\<sha>\repository`（配合 `mvn -o install -Dmaven.repo.local=…`）。
  [string]$M2Repo = '',
  # SCT-11 / EVT-14 要"采样置 0 跑 3 轮"：Trace 侧为空而会话事实仍在。默认 1，既有轮次形状不变。
  [ValidateRange(0, 1)][double]$SampleRate = 1,
  # SCT-12 要"崩溃后用同一份 outbox 库重启续投"：默认每次运行新建，传了才复用。
  [string]$OutboxDir = '',
  [int]$FlushWaitSec = 45,
  [ValidateSet('', 'intent-bank-router', 'balance-agent', 'transfer-agent', 'wealth-advisor-agent', 'wealth-purchase-agent', 'general-assistant-agent', 'debit-agent', 'credit-agent')][string]$Only = '',
  [string]$UserText = '查我的余额',
  # 换模型名做候选验证时用（默认空 = 用 gitignore 的 env 文件里那行 OJ_MODEL_NAME）。
  # 为什么要能覆盖又要记进摘要：模型名是 §9 那组前置（tool-call、流式、TTFT 量级）的一部分，
  # 一轮真机数据是哪个模型产出来的必须写在运行摘要里，否则不同模型的证据会混着签。
  [string]$ModelName = '',
  # CAR-13: A is explicitly injected, no real model credentials are read; B stays default.
  [ValidateSet('A','B')][string]$ModelMode = 'B',
  [ValidateRange(1,65535)][int]$FixtureModelPort = 19299,
  # 入口意图目录异步替换的闸门（秒）。0 = 沿用旧行为；复跑第 2/3 行必须给（详设 §13-P-64/P-85）。
  [ValidateRange(0, 180)][int]$WaitCatalogSec = 0,
  # 与 -WaitCatalogSec 一起用：入口意图目录至少要长到几条可匹配意图才打轮次
  # （3 = 只有本地三条，4 = a2a 委托那条也进来了；矩阵第 3 行必须有 a2a 那条）
  [ValidateRange(1, 12)][int]$ExpectMatchable = 4,
  [switch]$BalanceOnly,
  [switch]$AllAgents,
  [switch]$NoSessionEvents,
  # Q11（会话所有者单点记账）用：**按 agentId 分配会话事件**，逗号分隔。
  # 语义是"谁是这条会话的所有者谁才写 `session_fact`"：入口在前 → `-SessionEventAgents intent-bank-router`，
  # 叶子自己就是所有者（`-Only <叶子>`、前面没入口）→ 把那只叶子写进来。
  # 不传 = 保持原行为（`$NoSessionEvents` 未给时全部开），所以日常轮次不受影响。
  # 为什么不走代码：叶子侧关事件是**启动参数**就能做到的，改装饰器/rail 会分出第三套 ext 制品（79 §13-P-93 边界）。
  [string]$SessionEventAgents = '',
  # 服务端口整体偏移（默认 0 = 18200/18201/18202 原样）。用来在同机并跑第二轮而不重启已在听的那批载体：
  # 例如 `-PortOffset 300` ⇒ 18500/18501/18502。网关与判据脚本都要跟着指这些端口。
  [int]$PortOffset = 0,
  # 凭据来源与目标状态（设计 81 §5）：Shared 默认；Owned 必须显式给本轮目录与 READY 状态
  [ValidateSet('Shared', 'Owned')][string]$CredentialMode = 'Shared',
  [string]$OwnedRunRoot = '',
  [string]$ObservabilityStatePath = '',
  [switch]$Keep
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'jiuwen-bank-artifacts.ps1')
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$carrierDir = Join-Path $repoRoot "demo/$Carrier"
$demoDir    = Join-Path $carrierDir 'upstream/bank-intent-acceptance-demo'
$producer   = "$Carrier-e2e"

# Merge guard: obsolete per-file credentials must not silently select Shared.
if ($SessionEventTokenFile) {
  throw 'INGEST_LEGACY_TOKEN_PARAMETER: use CredentialMode Owned, OwnedRunRoot and ObservabilityStatePath'
}
if ($OwnedPlatformRunRoot) {
  if ($CredentialMode -ne 'Owned') { throw 'INGEST_OWNED_MODE_REQUIRED' }
  if (!$OwnedRunRoot -or ![string]::Equals([IO.Path]::GetFullPath($OwnedRunRoot).TrimEnd('\','/'), [IO.Path]::GetFullPath($OwnedPlatformRunRoot).TrimEnd('\','/'), [StringComparison]::OrdinalIgnoreCase)) {
    throw 'INGEST_OWNED_ROOT_MISMATCH'
  }
}

. (Join-Path $repoRoot 'scripts\observability\IngestLaunchPreflight.ps1')
function Assert-BankOwnedTarget {
  if ([string]::IsNullOrWhiteSpace($OwnedRunRoot)) { Write-Host 'ERR: Owned 模式必须提供 -OwnedRunRoot'; exit 2 }
  if ([string]::IsNullOrWhiteSpace($ObservabilityStatePath)) { Write-Host 'ERR: Owned 模式必须提供 -ObservabilityStatePath（本轮 READY 状态）'; exit 2 }
  try {
    $null = Assert-IngestOwnedTargetState -StatePath $ObservabilityStatePath -OwnedRunRoot $OwnedRunRoot -BackendPort $BackendPort -CollectorPort $CollectorPort
  } catch {
    Write-Host "ERR: Owned 目标状态与本轮端口不一致：$($_.Exception.Message)"
    exit 2
  }
}

if ($CredentialMode -eq 'Owned') { Assert-BankOwnedTarget }
if($OwnedPlatformRunRoot) {
  $ownedLaunch=Assert-JiuwenOwnedPlatformLaunch $repoRoot $OwnedPlatformRunRoot $BackendPort $env:SPRING_DATASOURCE_URL $env:OBS_TASK6_FRESH_DATABASE
  $parents=@{}
  foreach($process in (Get-CimInstance Win32_Process)){$parents[[int]$process.ProcessId]=[int]$process.ParentProcessId}
  foreach($binding in @(@{port=$BackendPort;pid=$ownedLaunch.backendPid},@{port=([uri]$ownedLaunch.uiUrl).Port;pid=$ownedLaunch.uiPid})) {
    $listeners=@(Get-NetTCPConnection -LocalPort $binding.port -State Listen -ErrorAction SilentlyContinue)
    if(!(Get-Process -Id $binding.pid -ErrorAction SilentlyContinue) -or !$listeners.Count){throw 'Owned platform process/port is not alive'}
    foreach($listener in $listeners){if(!(Test-JiuwenOwnedProcessLineage $listener.OwningProcess $binding.pid $parents)){throw 'Listener is not an attested process or its child'}}
  }
} elseif ($CredentialMode -eq 'Shared') {
  $statePath = Join-Path $repoRoot 'tmp/test/jiuwen-task6/manual-current.json'
  if (-not (Test-Path -LiteralPath $statePath)) { Write-Host 'ERR: 共用观测栈状态文件不存在，先按手册把栈起 READY'; exit 2 }
  $state = Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json
  if ($state.phase -ne 'READY') { Write-Host 'ERR: 共用栈不是 READY。不清库、不重启共享栈。'; exit 2 }
}

# 服务清单：agent-id 与端口逐条抄自上游 application.yml（实测，不猜）
$allServices = @(
  @{ name = 'intent-agent-runtime';          agentId = 'intent-bank-router';        port = 18200; jar = 'bank-intent-agent-runtime' },
  @{ name = 'balance-agent-runtime';          agentId = 'balance-agent';             port = 18201; jar = 'bank-balance-agent-runtime' },
  @{ name = 'transfer-agent-runtime';        agentId = 'transfer-agent';            port = 18202; jar = 'bank-transfer-agent-runtime' },
  @{ name = 'wealth-advisor-agent-runtime';  agentId = 'wealth-advisor-agent';      port = 18203; jar = 'bank-wealth-advisor-agent-runtime' },
  @{ name = 'wealth-purchase-agent-runtime'; agentId = 'wealth-purchase-agent';     port = 18204; jar = 'bank-wealth-purchase-agent-runtime' },
  @{ name = 'general-assistant-agent-runtime'; agentId = 'general-assistant-agent'; port = 18205; jar = 'bank-general-assistant-agent-runtime' },
  @{ name = 'debit-agent-runtime';           agentId = 'debit-agent';              port = 18206; jar = 'bank-debit-agent-runtime' },
  @{ name = 'credit-agent-runtime';          agentId = 'credit-agent';             port = 18207; jar = 'bank-credit-agent-runtime' }
)
# 端口整体偏移（Q11 对照轮要并跑第二轮，而已在听的载体不重启）。0 = 原样 18200/18201/18202。
if ($PortOffset) {
  foreach ($s in $allServices) { $s.port = [int]$s.port + $PortOffset }
  Write-Host ("   端口偏移 +{0} ⇒ {1}" -f $PortOffset,
    (($allServices | ForEach-Object { "$($_.agentId)=$($_.port)" }) -join ', '))
}

$wanted = if ($Only) { @(($allServices | Where-Object { $_.agentId -eq $Only }).name) }
          elseif ($AllAgents) { @($allServices.name) }
          elseif ($BalanceOnly) { @('balance-agent-runtime') }
          elseif ($Scenario -eq 'transfer' -or $Scenario -eq 'both') { @('intent-agent-runtime', 'balance-agent-runtime', 'transfer-agent-runtime') }
          else { @('intent-agent-runtime', 'balance-agent-runtime') }
$services = @($allServices | Where-Object { $_.name -in $wanted })
$buildProof = $null
if($InputTurns -and ($NoSessionEvents -or !$SessionEventAgents -or !$BankBuildProof)) {
  throw 'Input-turn mode requires reliable events, explicit owner agents and a fresh attested bank build'
}
if ($BankBuildProof) {
  if (-not $RerankerSnapshotReport) { throw 'Owned bank build requires an explicit matching snapshot report' }
  $buildProof = Get-Content -LiteralPath $BankBuildProof -Raw | ConvertFrom-Json
  $snapshotProof = Get-Content -LiteralPath $RerankerSnapshotReport -Raw | ConvertFrom-Json
  $extensionProof = Get-Content -LiteralPath (Join-Path (Split-Path $BankBuildProof) 'expected-ext-manifest.json') -Raw | ConvertFrom-Json
  if ($buildProof.upstreamCommit -ne $snapshotProof.commit -or $extensionProof.upstreamCommit -ne $snapshotProof.commit) {
    throw 'Bank jar, extension fingerprint and vendor report revisions differ'
  }
}
if ($BalanceOnly) { Write-Host '-BalanceOnly：只起 balance-agent 一个进程（BL-7 最小闭环），入口路由不参与本轮' }

foreach ($s in $services) {
  if (Get-NetTCPConnection -LocalPort $s.port -State Listen -ErrorAction SilentlyContinue) {
    Write-Host "ERR: 端口 $($s.port) 已被占用（$($s.name)），不结束未知进程"; exit 2
  }
  $jarPath = Join-Path $demoDir "$($s.name)/target/$($s.jar)-0.1.2.jar"
  if ($buildProof) { $jarPath = Get-JiuwenBankBuiltJar $repoRoot $buildProof $s.name ($s.jar + '-0.1.2.jar') }
  if (-not (Test-Path -LiteralPath $jarPath)) {
    Write-Host "ERR: 缺 jar $jarPath`n     先跑：cd $demoDir; mvn -o -B -DskipTests package"; exit 2
  }
  if($InputTurns){Assert-JiuwenInputTurnBankJar $jarPath $buildProof}
  $s.jar = $jarPath
}

# 我方 ext 的 4 件**候选** jar（版本与 fast-intent fat jar 内实测的那组一致），从本地 m2 取；
# 启动时按服务比对 BOOT-INF/lib，**只补缺失的那些**（入口 jar 已含 agentcore-ext，不追加第二份）。
# 为什么候选是这 4 件：agentcore-ext 是 OTel 中间件本体；spec-ext 与 tool-guardrail 是它的
# 编译期依赖，缺任一个就会在自动配置阶段炸 ClassNotFound；intent-suite 是委托 rails 的所在
# （详设 §13-P-53：下游宕机要在 span 上可见，改在 IntentRoutingRail），它同样是 fat jar 内嵌副本
# —— 不顶掉就永远跑上游打包时那份，新代码进不了正在跑的进程。构建方式见 adapter/README.md。
$m2Root = if ($M2Repo) { $M2Repo } else { Join-Path $env:USERPROFILE '.m2/repository' }
if (-not (Test-Path -LiteralPath $m2Root)) {
  Write-Host "ERR: -M2Repo 指过去的仓库不存在：$m2Root（先在那里 mvn -o install 一次）"
  exit 2
}
$m2Root = Resolve-JiuwenMavenRepository $m2Root
$m2Oj = Join-Path $m2Root 'com/openjiuwen'
$extJarNames = @('agent-service-adapters-agentcore-ext', 'agent-service-spec-ext', 'agent-core-ext-tool-guardrail',
  'agent-core-ext-intent-suite')
$extJars = @()
foreach ($a in $extJarNames) {
  $p = Join-Path $m2Oj "$a/$ExtVersion/$a-$ExtVersion.jar"
  if (-not (Test-Path -LiteralPath $p)) {
    Write-Host "ERR: 缺我方 ext jar：$p"
    Write-Host "     先在 agent-solution（分支 dev-jiuwen）装一次：cd common/agent-runtime-ext-java; mvn -o -B -DskipTests install"
    exit 2
  }
  $extJars += $p
  if ($buildProof) {
    $fingerprint = $extensionProof.artifacts.$a
    if (-not $fingerprint -or (Get-Item -LiteralPath $p).Length -ne $fingerprint.bytes -or (Get-FileHash -LiteralPath $p).Hash -ne $fingerprint.sha256) {
      throw 'Extension artifact differs from explicit compatible closure fingerprint'
    }
  }
}
$extCp = ($extJars -join ';')   # 仅作参考打印；真正拼进 -cp 的是"该服务 jar 内缺失的那些"（见下方循环）
$extStamp = ($extJars | ForEach-Object {
  $i = Get-Item -LiteralPath $_
  "{0}={1}B@{2:yyyy-MM-dd HH:mm:ss}" -f $i.BaseName, $i.Length, $i.LastWriteTime
}) -join ', '
Write-Host "   ext 制品来源 $m2Root"
Write-Host "   ext 字节清单 $extStamp"
Write-Host "   ext 类路径追加 $($extJars.Count) 个 jar（$ExtVersion）"

. (Join-Path $PSScriptRoot 'jiuwen-openai-base.ps1')
$stamp  = Get-Date -Format 'yyyyMMdd-HHmmss'
$outDir = Join-Path $repoRoot "tmp/test/jiuwen-bank-run/$stamp"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

# 模型三元组只从 gitignore 的 tmp/ 读，写进同样 gitignore 的工作目录
$envFile = if($ModelEnvironmentFile){[IO.Path]::GetFullPath($ModelEnvironmentFile)}else{Join-Path $repoRoot 'tmp/test/jiuwen-model/env.sh'}
$modelSettings = Get-JiuwenBankModelSettings $ModelMode $envFile $ModelName $FixtureModelPort
$base=$modelSettings.base; $model=$modelSettings.model; $key=$modelSettings.key
# openjiuwen 客户端只拼 "/chat/completions" 不补 /v1（见 jiuwen-openai-base.ps1 开头说明）
$base = Add-JiuwenV1Segment $base
$fixtureSource = Join-Path $carrierDir 'adapter/testing/deterministic_model.py'
if($ModelMode -eq 'A' -and ($AllAgents -or $Scenario -ne 'balance' -or ($Only -and $Only -ne 'balance-agent'))) {
  throw 'Mode A currently supports only the read-only balance entry/leaf scenario'
}
# 10-22 token 收口：统一从权威来源读取，缺失即失败（不再读旧文件/回退环境）
. (Join-Path $repoRoot 'scripts\observability\Resolve-IngestToken.ps1')
if ($CredentialMode -eq 'Owned') { Assert-BankOwnedTarget }
$ingCred = Resolve-IngestToken -RepoRoot $repoRoot -CredentialMode $CredentialMode -OwnedRunRoot $OwnedRunRoot

# 上游按 optional:file:./application-intent_local.yml 从工作目录读 ⇒ 每个服务一个 work 目录
foreach ($s in $services) {
  $work = Join-Path $outDir "work/$($s.name)"
  New-Item -ItemType Directory -Force -Path $work | Out-Null}
# __K__/__B__/__M__ 是占位符：扫描器按"密钥类关键字 + 冒号 + 8 字以上值"判形态，
# 故占位串刻意取短，且说明只写在这里（行内注释会被渲染进生成的 YAML）。
$cfgTemplate = @"
bank:
  demo:
    llm:
      provider: OpenAI
      api-key: '__K__'
      api-base: '__B__'
      model-name: '__M__'
      ssl-verify: true
      temperature: 0.0
      top-p: 0.8
      timeout: 120s
      completion-timeout: 300s
      max-iterations: 12
    reranker:
      api-key: 'dummy-reranker'   # 上游 mock 打分服务不校验口令，用 dummy 前缀
      api-base: 'http://127.0.0.1:$RerankerPort$RerankerBaseSuffix'
      model-name: 'mock-reranker'
      timeout-seconds: 30
      max-retries: 1
      extra-body: {}
"@
# 入库的脚本本体只带占位符；真值只在运行时替换进 gitignore 的 work 目录。
# 这样"凭据形态的赋值"不会出现在任何被跟踪文件里（扫描器按形态判，不按语义通融）。
foreach ($s in $services) {
  $cfgPath = Join-Path $outDir ("work/" + $s.name + "/application-intent_local.yml")
  $rendered = $cfgTemplate.Replace('__K__', $key).Replace('__B__', $base).Replace('__M__', $model)
  Set-Content -LiteralPath $cfgPath -Value $rendered -Encoding utf8
}
Write-Host "   配置已生成于 $outDir/work（含真凭据，随 tmp/ 一起 gitignore，不入库）"

# 会话事件腿：token 只经环境变量注入，绝不进命令行/日志/入库文件。
# 实测（2026-10-14）：enabled=true 而无 token ⇒ 启动直接失败，
# JavaSessionEventProperties.validate:47 抛 "SessionEvent ingest token is required when enabled"。
# 所以缺 token 时**退出**而不是偷偷关掉这条腿：偷偷关会让 SCT 组拿到假绿。
$useSessionEvents = -not $NoSessionEvents
# 参数核对行：`-SessionEventAgents` 拼错/没传上时，现象是"以为叶子已经关了，其实还在写"，
# 所以这里把两个布尔与名单原样打出来（不含任何凭据），下一轮日志里就能直接看见。
Write-Host "   参数核对 NoSessionEvents=$NoSessionEvents useSessionEvents=$useSessionEvents SessionEventAgents=[$SessionEventAgents]"
# Q11：谁是这条会话的所有者，谁才写 session_fact。-SessionEventAgents 给了就按名单分配，
# 不给就是原行为（$NoSessionEvents 未开关时全部写）。名单里的 agentId 必须真实存在，否则视为拼错直接退出——
# 静默忽略会让人以为"叶子已经关了"，而实际上还在写。
$ownerAgents = @()
if ($useSessionEvents -and $SessionEventAgents) {
  $ownerAgents = @($SessionEventAgents.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_ })
  $known = @($allServices | ForEach-Object { $_.agentId })
  $unknown = @($ownerAgents | Where-Object { $_ -notin $known })
  if ($unknown.Count) {
    Write-Host "ERR: -SessionEventAgents 里有不认识的 agentId：$($unknown -join ', ')（可选：$($known -join ', ')）"
    exit 2
  }
  Write-Host "   会话事件只由所有者写：$($ownerAgents -join ', ')；其余服务带 session-events.enabled=false 起"
}
if ($useSessionEvents) {
  if (-not $ingCred) {
    Write-Host 'ERR: 会话事件腿需要 ingest token，但权威凭据未解析到非空值。'
    Write-Host '     补 token，或显式传 -NoSessionEvents（此时 SCT 组不得据本轮签收）。'
    exit 2
  }
  Set-Item -Path 'env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN' -Value $ingCred
} else {
  Write-Host '-NoSessionEvents：本轮只跑 trace 腿；SCT/EVT 组不得据此签收'
}

$procs = @()
function Start-Logged([string]$exe, [string[]]$argsList, [string]$wd, [string]$logBase, [hashtable]$childEnvironment = @{}) {
  $o = Join-Path $outDir "$logBase.log"; $e = Join-Path $outDir "$logBase.err"
  $previous = @{}
  try {
    foreach ($key in $childEnvironment.Keys) {
      $previous[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
      [Environment]::SetEnvironmentVariable($key, [string]$childEnvironment[$key], 'Process')
    }
    Start-Process -FilePath $exe -ArgumentList $argsList -WorkingDirectory $wd `
      -RedirectStandardOutput $o -RedirectStandardError $e -PassThru -WindowStyle Hidden
  } finally {
    foreach ($key in $previous.Keys) { [Environment]::SetEnvironmentVariable($key, $previous[$key], 'Process') }
  }
}

$runCompleted=$false
try {
if ($ModelMode -eq 'A') {
  # Never reuse an unrelated process as the injection dependency.
  $client=[Net.Sockets.TcpClient]::new()
  try {if($client.ConnectAsync('127.0.0.1',$FixtureModelPort).Wait(300) -and $client.Connected) {throw 'Fixture model port is already owned'}}
  catch [AggregateException] { } finally {$client.Dispose()}
  $fixture=Start-JiuwenIsolatedFixture (Get-Command python).Source @($fixtureSource,'--port',"$FixtureModelPort") $outDir
  $procs+=@{proc=$fixture;label='fixture-model-a'}
  $ready=$false
  for($attempt=0;$attempt -lt 40;$attempt++) {
    if($fixture.HasExited){throw 'Injected model exited before readiness'}
    try {$health=Invoke-RestMethod ('http://127.0.0.1:'+$FixtureModelPort+'/health') -TimeoutSec 1;if($health.modelMode -eq 'A'){$ready=$true;break}}catch{}
    Start-Sleep -Milliseconds 100
  }
  if(!$ready){Stop-Process -Id $fixture.Id -Force;throw 'Injected model is not ready'}
  Write-Host ('ISOLATED_MODEL_STARTED pid=' + $fixture.Id)
}

# 1) mock reranker。默认锁定 Git blob，显式的快照报告和磁盘诊断保留原来源。
$rerankerScript = Join-Path $demoDir 'mock_reranker.py'
if ($RerankerSnapshotReport) {
  if ($UseDiskRerankerScript) { throw 'Choose verified snapshot report or unverified disk mock, not both' }
  $pristineMock = Join-Path $outDir 'work/mock_reranker.snapshot.py'
  New-Item -ItemType Directory -Force -Path (Split-Path $pristineMock) | Out-Null
  $mockCarrier=$carrierDir
  if($RerankerCarrierDirectory) {
    $mockCarrier=[IO.Path]::GetFullPath($RerankerCarrierDirectory)
    $ownedPrefix=[IO.Path]::GetFullPath((Join-Path $repoRoot 'tmp/test')).TrimEnd('\')+'\'
    if(!$mockCarrier.StartsWith($ownedPrefix,[StringComparison]::OrdinalIgnoreCase)){throw 'Pristine vendor archive must be run-owned'}
  }
  $mockProof = Copy-JiuwenVendorMock $RerankerSnapshotReport $mockCarrier $pristineMock
  Write-Host ("   verified vendor mock commit={0} SHA256={1} files={2}" -f $mockProof.commit, $mockProof.sha256, $mockProof.files)
  $rerankerScript = $pristineMock
} elseif (-not $UseDiskRerankerScript) {
  $pristineMock = Join-Path $outDir 'work/mock_reranker.snapshot.py'
  New-Item -ItemType Directory -Force -Path (Split-Path $pristineMock) | Out-Null
  $sourceRef = if ($Carrier -eq 'mobile-bank-jiuwen-java') {
    'demo/mobile-bank-jiuwen-java/adapter/testing/mock_reranker.py'
  } else {
    "demo/$Carrier/upstream/bank-intent-acceptance-demo/mock_reranker.py"
  }
  $blob = "HEAD:${sourceRef}"
  # Start-Process 的标准输出重定向按进程原字节落盘。cmd 的 > 会按控制台码页重编码，
  # mock 里的中文关键词会被写坏，reranker 对余额查询全给 0.01。
  $git = (Get-Command git).Source
  $show = Start-Process -FilePath $git -ArgumentList @('-C', $repoRoot, 'cat-file', 'blob', $blob) `
    -RedirectStandardOutput $pristineMock -RedirectStandardError (Join-Path $outDir 'work/mock-blob.err') `
    -NoNewWindow -Wait -PassThru
  $blobBytes = (& git -C $repoRoot cat-file -s $blob | Out-String).Trim()
  if ($show.ExitCode -ne 0) { $blobBytes = '' }
  if ($LASTEXITCODE -eq 0 -and (Get-Item -LiteralPath $pristineMock).Length -eq [int]$blobBytes) {
    $diskSource = Join-Path $repoRoot $sourceRef
    if ((Test-Path -LiteralPath $diskSource -PathType Leaf) -and
        (Get-FileHash -LiteralPath $diskSource).Hash -ne (Get-FileHash -LiteralPath $pristineMock).Hash) {
      Write-Host '   mock reranker：工作区副本与快照 blob 不一致（并行会话改过），本轮按 blob 跑'
    }
    $rerankerScript = $pristineMock
  } elseif ($UseDiskRerankerScript) {
    Write-Host "   ERR: 取不到快照 blob，且显式要求用磁盘副本 —— 结论不得当本树证据"
  } else {
    Write-Host "ERR: 取不到 $blob（不是 git 仓库或路径变了）。要故意用磁盘副本就加 -UseDiskRerankerScript。"
    exit 2
  }
} else {
  Write-Host '   mock reranker：-UseDiskRerankerScript ⇒ 用工作区副本，其结论不属这棵树，不得据此签收'
}
if (Test-Path -LiteralPath $rerankerScript) {
  $rp = Start-Logged 'python' @($rerankerScript, "$RerankerPort") $outDir 'mock-reranker'
  if ($rp) { $procs += @{ proc = $rp; label = 'mock-reranker' } }
  Start-Sleep -Seconds 3
}

# 2) 各服务：Otel 一律程序参数（每进程一个上下文，本不需要绕，但保持与 fast 侧同一口径）
#    启动方式＝炸开 fat jar + 显式 -cp（原因见文件头 .DESCRIPTION 与详设 §13-P-25）
Add-Type -AssemblyName System.IO.Compression.FileSystem
function Get-StartClass([string]$jarPath) {
  $zip = [System.IO.Compression.ZipFile]::OpenRead($jarPath)
  try {
    $entry = $zip.GetEntry('META-INF/MANIFEST.MF')
    if (-not $entry) { throw "manifest 缺失：$jarPath" }
    $sr = New-Object System.IO.StreamReader($entry.Open())
    $raw = $sr.ReadToEnd(); $sr.Dispose()
  } finally { $zip.Dispose() }
  # MANIFEST 按 72 字节折行、续行以单个空格开头 ⇒ 先拼回去再取值，否则类名会被截断
  $flat = $raw -replace "`r`n ", '' -replace "`n ", ''
  $m = [regex]::Match($flat, '(?m)^Start-Class:[ \t]*(.+?)[ \t]*$')
  if (-not $m.Success) { throw "manifest 里没有 Start-Class：$jarPath" }
  return $m.Groups[1].Value.Trim()
}
foreach ($s in $services) {
  $work = Join-Path $outDir "work/$($s.name)"
  # 先算好 outbox 绝对路径再拼参数：`Join-Path ... -replace` 在同一表达式里会被解析成
  # Join-Path 的参数，实测报 "Cannot convert System.Object[]"
  # -OutboxDir 是给 SCT-12（崩溃重启续投）用的：续投的前提是**换进程但用同一份库**，
  # 默认每次运行新建（$outDir/outbox），传了才复用，免得把日常轮次的台账串起来。
  $outboxBase = if ($OutboxDir) { $OutboxDir } else { Join-Path $outDir 'outbox' }
  New-Item -ItemType Directory -Force -Path $outboxBase | Out-Null
  $outbox = (Join-Path $outboxBase ($s.agentId + '.db')).Replace('\', '/')
  $explode = Join-Path $outDir "exploded/$($s.name)"
  if (Test-Path -LiteralPath $explode) { Remove-Item -LiteralPath $explode -Recurse -Force }
  [System.IO.Compression.ZipFile]::ExtractToDirectory($s.jar, $explode)
  $startClass = Get-StartClass $s.jar
  # **只追加该服务 jar 里缺失的 ext 件**：入口 intent-agent-runtime 的 pom 本来就声明了
  # agent-service-adapters-agentcore-ext（实测 `BOOT-INF/lib` 里已有），若再把三份都塞进 -cp
  # 就成了类路径上两份同名类 —— 属未验证组合，不去碰。叶子服务（balance/transfer/wealth/general）
  # 的 pom 没声明，才需要补。真因表述见详设 §13-P-25："叶子服务 pom 未依赖 ext"。
  $present = @{}
  Get-ChildItem -LiteralPath (Join-Path $explode 'BOOT-INF\lib') -Filter '*.jar' | ForEach-Object {
    foreach ($a in $extJarNames) { if ($_.Name -like "$a-*") { $present[$a] = $true } }
  }
  $append = @()
  for ($i = 0; $i -lt $extJarNames.Count; $i++) {
    if (-not $present.ContainsKey($extJarNames[$i])) { $append += $extJars[$i] }
  }
  # 已内嵌的那份要用本地 m2 的**当前制品**顶掉（不是往类路径上再塞一份）：
  # BL-8 的修复落在我方 ext（会话事件桥接到 ExtHandler 路径），而入口的 fat jar 是把
  # 构建当时的 ext 字节打进去的 —— 不替换就会一直跑旧那份，症状与 BL-8 一模一样。
  # 替换只发生在 tmp/ 下炸开的副本里，upstream/ 的源与 fat jar 本体都不动。
  $swapped = @()
  foreach ($a in $extJarNames) {
    if ($present.ContainsKey($a)) {
      $inJar = Get-ChildItem -LiteralPath (Join-Path $explode 'BOOT-INF\lib') -Filter "$a-*.jar" -ErrorAction SilentlyContinue | Select-Object -First 1
      $mine = $extJars | Where-Object { $_ -like "*\$a\*\$a-*.jar" -or $_ -like "*/$a/*/$a-*.jar" } | Select-Object -First 1
      if ($inJar -and $mine) {
        $src = (Resolve-Path -LiteralPath $mine).Path
        $oldBytes = $inJar.Length
        if (Sync-JiuwenEmbeddedArtifact $src $inJar.FullName) {
          $swapped += ("{0} {1}->{2}B SHA256 verified" -f $a, $oldBytes, (Get-Item -LiteralPath $src).Length)
        }
      }
    }
  }
  $cp = "$explode\BOOT-INF\classes;$explode\BOOT-INF\lib\*"
  if ($append.Count -gt 0) { $cp = $cp + ';' + ($append -join ';') }
  Set-Content -LiteralPath (Join-Path $work 'classpath.txt') -Value $cp -Encoding utf8
  $appArgs = @(
    "--server.port=$($s.port)",
    '--openjiuwen.service.otel.enabled=true',
    "--openjiuwen.service.otel.endpoint=http://127.0.0.1:$CollectorPort",
    # 实测坑（第三次实跑才抓到）：ext 的 protocol 默认 **grpc**，而本机 Collector 只收 OTLP/HTTP，
    # 不显式传就会出现 "GrpcExporter - Failed to export spans"——服务一切正常、数据一条不出。
    # 只设 OTEL_EXPORTER_OTLP_PROTOCOL 环境变量在子上下文里未必生效，故按程序参数显式给。
    '--openjiuwen.service.otel.protocol=http',
    "--openjiuwen.service.otel.sample-rate=$SampleRate",
    '--openjiuwen.service.otel.logs.enabled=true',
    "--openjiuwen.service.otel.service-name=$($s.agentId)"
  )
  $isOwner = $useSessionEvents -and (-not $ownerAgents.Count -or $s.agentId -in $ownerAgents)
  $appArgs += @(Get-JiuwenInputTurnArguments ([bool]$InputTurns) ([bool]$isOwner) $buildProof)
  if ($isOwner) {
    $appArgs += @(
      '--openjiuwen.service.otel.session-events.enabled=true',
      "--openjiuwen.service.otel.session-events.endpoint=http://127.0.0.1:$BackendPort/api/v1/sessions/events",
      "--openjiuwen.service.otel.session-events.producer=$producer",
      "--openjiuwen.service.otel.session-events.outbox-path=$outbox"
    )
  } else {
    # 非所有者要**显式关**（传 enabled=false），不能靠"没传参数=默认关"：默认值属上游自动配置，
    # 不写就等于把判据押在别人的默认上，而且日志里看不出这只叶子到底关没关。
    $appArgs += @('--openjiuwen.service.otel.session-events.enabled=false')
  }
  $p = Start-Logged 'java' (@('-cp', $cp, $startClass) + $appArgs) $work "java-$($s.agentId)" (Get-JiuwenBankRemoteEnvironment $PortOffset)
  $procs += @{ proc = $p; label = $s.agentId }
  $swapTxt = if ($swapped.Count) { "；已用 m2 当前制品顶掉内嵌旧副本 $($swapped -join ', ')" } else { '' }
  Write-Host "   启动 $($s.agentId) 端口 $($s.port) pid=$($p.Id) 主类 $startClass；补追加 ext 件 $($append.Count) 个（该服务 jar 内已有 $($extJarNames.Count - $append.Count) 个）$swapTxt"
}

# 3) 就绪：日志出现 Started + 端口在听（缺一不算起来）
function Test-Ready($s) {
  $log = Join-Path $outDir "java-$($s.agentId).log"
  $txt = if (Test-Path -LiteralPath $log) { Get-Content -LiteralPath $log -Raw -ErrorAction SilentlyContinue } else { '' }
  [pscustomobject]@{
    Started   = ($txt -match 'Started ')
    Failed    = ($txt -match 'APPLICATION FAILED TO START')
    Listening = [bool](Get-NetTCPConnection -LocalPort $s.port -State Listen -ErrorAction SilentlyContinue)
    Tail      = (($txt -split "`n" | Where-Object { $_ -match 'APPLICATION FAILED|required a bean|Error creating bean' } | Select-Object -First 2) -join ' ;; ')
  }
}
foreach ($s in $services) {
  $deadline = (Get-Date).AddSeconds($StartupBudgetSec); $ok = $false
  while ((Get-Date) -lt $deadline) {
    $st = Test-Ready $s
    if ($st.Failed) { break }
    if ($st.Started -and $st.Listening) { $ok = $true; break }
    Start-Sleep -Seconds 3
  }
  $st = Test-Ready $s
  if (-not $ok) {
    Write-Host "ERR: $($s.agentId) 未就绪（started=$($st.Started) listening=$($st.Listening) failed=$($st.Failed)）"
    if ($st.Tail) { Write-Host "   关键行：$($st.Tail.Substring(0, [Math]::Min(380, $st.Tail.Length)))" }
    foreach ($q in $procs) { if (-not $q.proc.HasExited) { Stop-Process -Id $q.proc.Id -Force } }
    exit 1
  }
  Write-Host "   $($s.agentId) 就绪（日志 Started + 端口 $($s.port)）"
}

# 3.5) 入口的意图目录是**异步替换**的（实测日志有 `Intent catalog initialized` 与
# `Intent catalog replaced version=2/3`），而上面那条"就绪"只看到 Started + 端口在听。
# 于是**每一轮的第一次请求都可能打在 catalogVersion=1 的半成品目录上**：
# 10-16 两笔同配置真跑就是活证 —— 02:03 那笔应答前 +14.2s 拿到 candidates=4，
# 05:18 那笔 +8.0s 只拿到 candidates=3、reranker 全 0.01、status=FALLBACK，正文变"未匹配到…"。
# -WaitCatalog 给"目录稳定"加一道闸：等日志出现 `Intent catalog replaced`（或超时），
# 并把这一轮实际命中的 catalogVersion 与 candidates 记进摘要，别让证据自己是哑的。
# 默认关（0 秒），保持既有各轮次的启动时序不变；要复跑第 2/3 行时必须开。
$catalogNote = ''
$matchableSeen = -1
if ($WaitCatalogSec -gt 0 -and -not $Only) {
  $entryLog = Join-Path $outDir 'java-intent-bank-router.log'
  $deadline = (Get-Date).AddSeconds($WaitCatalogSec)
  $replaced = $false
  while ((Get-Date) -lt $deadline) {
    $txt = if (Test-Path -LiteralPath $entryLog) { Get-Content -LiteralPath $entryLog -Raw -ErrorAction SilentlyContinue } else { '' }
    # 光等"有过一次替换"不够：10-16 实测 version=1 只有 3 条可匹配意图，带 a2a 委托的
    # version=2（matchableIntents=4）是 a2a 发现线程在 16 秒后才补上的。所以要等**候选数到位**。
    $mm = [regex]::Matches($txt, 'Intent catalog replaced version=\d+ matchableIntents=(\d+)')
    if ($mm.Count) {
      $last = [int]$mm[$mm.Count - 1].Groups[1].Value
      if ($last -ge $ExpectMatchable) { $replaced = $true; $matchableSeen = $last; break }
      $matchableSeen = $last
    }
    Start-Sleep -Seconds 2
  }
  $catalogNote = if ($replaced) { "目录已长到 matchableIntents=$matchableSeen（门槛 $ExpectMatchable）" } else { "超时 $WaitCatalogSec 秒只到 matchableIntents=$matchableSeen（门槛 $ExpectMatchable）⇒ 照旧打轮次，但摘要里记着" }
  Write-Host "   目录闸：$catalogNote"
}

# 4) 打一轮：/query（legacy 路径已开），体为 QueryRequest{agent_id, conversation_id, messages[]}
#    -BalanceOnly 时不经入口路由，直接打 balance-agent 自己的端口，把"单服务遥测能否到平台"
#    与"多服务 handoff 能否到平台"两个变量拆开，避免一次失败说不清是哪一层。
$catalogSeen = ''
$sid = "bank-$stamp"
if ($Only) { $entryAgent = $Only; $entryPort = ($allServices | Where-Object { $_.agentId -eq $Only }).port }
elseif ($BalanceOnly) { $entryAgent = 'balance-agent'; $entryPort = ($allServices | Where-Object { $_.agentId -eq 'balance-agent' }).port }
else { $entryAgent = 'intent-bank-router'; $entryPort = ($allServices | Where-Object { $_.agentId -eq 'intent-bank-router' }).port }
$turns = @($UserText)
# 护栏只认字面「确认」或「取消」。回「确认执行」会再要一次明确答复（79 §13-P-48）。
if ($UserText.Contains('转账')) { $turns = @($UserText, '确认') }
$body = @{ agent_id = $entryAgent; conversation_id = $sid;
           messages = @(@{ role = 'user'; content = $turns[0] }) } | ConvertTo-Json -Depth 6
$turn = $null
try {
  $resp = Invoke-WebRequest -Uri "http://127.0.0.1:$entryPort/query" -Method Post -ContentType 'application/json' `
    -Body $body -TimeoutSec $TurnBudgetSec -UseBasicParsing
  $resp.Content | Set-Content -LiteralPath (Join-Path $outDir 'turn-balance.json') -Encoding utf8
  $turn = [pscustomobject]@{ status = [int]$resp.StatusCode; bytes = $resp.Content.Length }
} catch {
  @{ error = "$_" } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $outDir 'turn-balance.json') -Encoding utf8
  $turn = [pscustomobject]@{ status = 0; bytes = 0 }
}
Write-Host "   入口应答 HTTP $($turn.status)，正文 $($turn.bytes) 字节 → $outDir/turn-balance.json"
$turnFailed = ($turn.status -ne 200) -or ($turn.bytes -lt 40)

# 应答之后必须留够**应用侧导出批窗口**再收尾：ext 用 BatchSpanProcessor，实测首轮
# POST /v1/traces 落在应答后约 5-7s（详设 §13-P-24 的判据修正）。此前脚本一拿到应答就
# Stop-Process，导出全被截掉 —— 那属于"自己把证据掐死"，不是载体没产生遥测。
if ($FlushWaitSec -gt 0) {
  Write-Host "   等待应用侧导出批窗口 $FlushWaitSec 秒（应答即停会截掉 BatchSpanProcessor 的导出）"
  Start-Sleep -Seconds $FlushWaitSec
}

# 抓"这一轮实际命中的目录版本与候选数"必须放在应答之后：轮次之前日志里还没有 Intent resolution 行
$_entryLog = Join-Path $outDir 'java-intent-bank-router.log'
if (Test-Path -LiteralPath $_entryLog) {
  $txtAll = Get-Content -LiteralPath $_entryLog -Raw -ErrorAction SilentlyContinue
  $m = [regex]::Matches($txtAll, 'Intent resolution started .*?catalogVersion=(\d+) candidates=(\d+)')
  if ($m.Count) { $catalogSeen = 'catalogVersion=' + $m[$m.Count - 1].Groups[1].Value + ' candidates=' + $m[$m.Count - 1].Groups[2].Value }
}
[ordered]@{
  stamp = $stamp; carrier = $Carrier; producer = $producer; conversationId = $sid
  launchMode = 'exploded-classpath+ext-jars'; extVersion = $ExtVersion
  balanceOnly = [bool]$BalanceOnly; sessionEvents = $useSessionEvents
  sessionEventAgents = ($ownerAgents -join ','); portOffset = $PortOffset; m2Repo = $m2Root
  flushWaitSec = $FlushWaitSec
  services = @($services | ForEach-Object { [ordered]@{
    agentId = $_.agentId; port = $_.port; jar = (Split-Path $_.jar -Leaf)
    sessionEvents = ($useSessionEvents -and (-not $ownerAgents.Count -or $_.agentId -in $ownerAgents))
  } })
  entry = "http://127.0.0.1:$entryPort/query"; entryAgent = $entryAgent
  turn = [ordered]@{ status = $turn.status; bytes = $turn.bytes }
  modelConfigured = [bool]$base; modelKeyLen = $key.Length          # 只记长度
  modelName = $model; modelNameSource = $modelSettings.modelNameSource
  modelMode = $ModelMode; modelInjected = ($ModelMode -eq 'A')
  realModelQualityEligible = ($ModelMode -eq 'B')
  injectedModelSha256 = $(if($ModelMode -eq 'A'){(Get-FileHash -LiteralPath $fixtureSource).Hash.ToLowerInvariant()}else{$null})
  catalogGate = $catalogNote; catalogSeen = $catalogSeen
} | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $outDir 'run-summary.json') -Encoding utf8
Write-Host "运行摘要：$outDir/run-summary.json"

if ($Keep) {
  Write-Host "-Keep：服务仍在跑；对账后请结束这些 pid：$(($procs | ForEach-Object { $_.proc.Id }) -join ', ')"
} else {
  foreach ($q in $procs) { if (-not $q.proc.HasExited) { Stop-Process -Id $q.proc.Id -Force } }
  Write-Host '只结束了本脚本启动的进程；共用栈不受影响。'
}
if ($turnFailed) {
  Write-Host "ERR: 入口这一轮没拿到可用应答（HTTP $($turn.status)），不谎报跑通。服务日志见 $outDir"
  foreach ($q in $procs) { if (-not $Keep -and -not $q.proc.HasExited) { Stop-Process -Id $q.proc.Id -Force } }
  exit 1
}
Write-Host 'BANK CARRIER RUN DONE（仍未签收：平台侧到达以 reconciliation 脚本为准）'
$runCompleted=$true
exit 0
} finally {
  # Includes vendor preparation, extraction/start failures, explicit exit and Keep
  # failures. Never terminate a process not created in this invocation.
  if(!$Keep -or !$runCompleted) {
    foreach($ownedProcess in $procs) {
      if(!$ownedProcess.proc.HasExited){Stop-Process -Id $ownedProcess.proc.Id -Force -ErrorAction SilentlyContinue}
    }
  }
}
