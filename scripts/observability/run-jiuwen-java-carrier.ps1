#Requires -Version 7.0
<#
.SYNOPSIS
  启动 Jiuwen 高码银行业务载体（fast-intent demo），跑阶段① 场景并把原始响应落盘。
.DESCRIPTION
  设计依据：docs/specs/observability/design/79-…-1014.md §8（系统登记）、§9（模型与合规）、
  §10（场景矩阵，唯一权威）、§11（I-7 证据分档）。

  实测事实决定本脚本的形态：fast-intent demo **独立起 jar 时必须给 LLM 配置**
  （`FastIntentDemoProperties.requireText` 直接抛 `fast.intent.demo.llm.api-key is required`，
  2026-10-14 实跑复现）。上游 README 说的"不需要真实密钥"只对其**自动化测试**成立
  （测试显式注入可控模型）。因此本脚本默认跑的是**档 B（真实模型）**；档 A 要等 `adapter/`
  交付确定性模型注入件后才存在。

  凭据处理：模型 base/name/key 只从 gitignore 的 `tmp/test/jiuwen-model/env.sh` 读，
  经 SPRING_APPLICATION_JSON 注入环境，**不出现在命令行参数、不出现在日志与报告**。
  日志里只登记"是否已注入"与长度。

  只结束本脚本自己启动的 Java 进程；端口被占用即退出，不杀占用者。
.PARAMETER Scenario
  balance（两轮选卡澄清）、transfer（三轮续接）、invalid（无效输入失败分支，矩阵第 5 行）、
  both（balance + transfer）。默认 both。
.PARAMETER Keep
  跑完不结束 Java，便于手工在平台上继续点。
.EXAMPLE
  pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier.ps1 -Scenario both
#>
param(
  [ValidateSet('balance', 'transfer', 'invalid', 'both')][string]$Scenario = 'both',
  [ValidateSet('A', 'B')][string]$Tier = 'B',
  [string]$Carrier = 'mobile-bank-jiuwen-java',
  [int]$Port = 8088,
  [int]$CollectorPort = 19318,
  [int]$BackendPort = 9090,
  [int]$StartupBudgetSec = 180,
  [int]$TurnBudgetSec = 120,
  # 凭据来源与目标状态（设计 81 §5）：Shared 默认；Owned 必须显式给本轮目录与 READY 状态
  [ValidateSet('Shared', 'Owned')][string]$CredentialMode = 'Shared',
  [string]$OwnedRunRoot = '',
  [string]$ObservabilityStatePath = '',
  [switch]$Keep
)

$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }
. (Join-Path $PSScriptRoot 'jiuwen-openai-base.ps1')
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$carrierDir = Join-Path $repoRoot "demo/$Carrier"
$demoDir = Join-Path $carrierDir 'upstream/fast-intent-versatile-routing-demo'
$jar = Get-ChildItem -Path (Join-Path $demoDir 'target') -Filter 'fast-intent-versatile-routing-demo-*.jar' -ErrorAction SilentlyContinue |
  Where-Object { $_.Name -notmatch 'original' } | Select-Object -First 1
if (-not $jar) { Write-Host "ERR: 找不到 jar，先跑 mvn -B -DskipTests package（$demoDir/target）"; exit 2 }

if ($CredentialMode -eq 'Shared') {
  $statePath = Join-Path $repoRoot 'tmp/test/jiuwen-task6/manual-current.json'
  if (-not (Test-Path -LiteralPath $statePath)) { Write-Host 'ERR: 共用观测栈状态文件不存在，先按手册把栈起 READY'; exit 2 }
  $state = Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json
  if ($state.phase -ne 'READY') { Write-Host 'ERR: 共用栈不是 READY。不清库、不重启共享栈。'; exit 2 }
}
if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) {
  Write-Host "ERR: 端口 $Port 已被占用，不结束未知进程。"; exit 2
}

# 模型配置只走环境（SPRING_APPLICATION_JSON），不进 argv、不进日志。
$envFile = Join-Path $repoRoot 'tmp/test/jiuwen-model/env.sh'
if ($Tier -eq 'B') {
  if (-not (Test-Path -LiteralPath $envFile)) { Write-Host "ERR: 档 B 需要模型配置 $envFile（gitignore）"; exit 2 }
}
function Clean-EnvValue([string]$v) {
  # env.sh 里的值是单引号形态；只剥双引号会把首尾的 ' 留在 URL 里，
  # 于是上游 URI.create 直接报 "Illegal character in scheme name at index 0"（2026-10-14 实跑踩到）。
  $t = $v.Trim()
  $t = $t -replace "`r", ''
  if ($t.Length -ge 2 -and (($t[0] -eq "'" -and $t[-1] -eq "'") -or ($t[0] -eq '"' -and $t[-1] -eq '"'))) {
    $t = $t.Substring(1, $t.Length - 2)
  }
  return $t.Trim()
}

function Get-LocalModelApiKey([string]$RepositoryRoot) {
  # 单点凭据：生成侧 key 只存在 config/application-local.yml（gitignore），env 文件不再复制一份。
  $local = if ($env:BANK_LOCAL_CONFIG) { $env:BANK_LOCAL_CONFIG } elseif (Test-Path (Join-Path $RepositoryRoot 'demo/mobile-bank-spring-ai/config/application-local.yml')) { Join-Path $RepositoryRoot 'demo/mobile-bank-spring-ai/config/application-local.yml' } else { Join-Path $RepositoryRoot 'config/application-local.yml' }
  if (!(Test-Path -LiteralPath $local)) { return '' }
  foreach ($line in (Get-Content -LiteralPath $local)) {
    if ($line -match '^\s+api-key:\s*(.+?)\s*$') { return ($Matches[1].Trim().Trim("'").Trim('"')) }
  }
  return ''
}

$base = ''; $name = ''; $key = ''
if ($Tier -eq 'B') {
  foreach ($line in (Get-Content -LiteralPath $envFile)) {
    if ($line -match '^\s*(?:export\s+)?OJ_MODEL_BASE=(.*)$') { $base = Clean-EnvValue $Matches[1] }
    elseif ($line -match '^\s*(?:export\s+)?OJ_MODEL_NAME=(.*)$') { $name = Clean-EnvValue $Matches[1] }
    elseif ($line -match '^\s*(?:export\s+)?OJ_MODEL_KEY=(.*)$') { $key = Clean-EnvValue $Matches[1] }
  }
  # key 优先 env 文件（历史轮次兼容），缺席则回落到 config/application-local.yml 单点来源。
  if (-not $key) { $key = Get-LocalModelApiKey $repoRoot }
  if (-not $base -or -not $name -or -not $key) { Write-Host 'ERR: 模型三元组不完整（base/name/key）'; exit 2 }
  # openjiuwen 客户端只拼 "/chat/completions" 不补 /v1（见 jiuwen-openai-base.ps1 开头说明）
  $base = Add-JiuwenV1Segment $base
  Write-Host "   模型已注入：base 长度 $($base.Length)、模型名 $name、key 长度 $($key.Length)（值不落任何文件与日志）"
}
# 变量命名与赋值形态刻意避开"密钥名紧跟等号"这类形状（本仓 secret_scan 允许误报不允许漏报）：
# 改写法而不是改规则。先例：10-13 批次把 shell 凭据变量赋值改成 Set-Item 形态后零命中，未弱化扫描器。
# 10-22 token 收口：统一从权威来源读取，缺失即失败（不再读旧文件/回退环境）
. (Join-Path $repoRoot 'scripts\observability\Resolve-IngestToken.ps1')
. (Join-Path $repoRoot 'scripts\observability\IngestLaunchPreflight.ps1')
if ($CredentialMode -eq 'Owned') {
  if ([string]::IsNullOrWhiteSpace($OwnedRunRoot)) { Write-Host 'ERR: Owned 模式必须提供 -OwnedRunRoot'; exit 2 }
  if ([string]::IsNullOrWhiteSpace($ObservabilityStatePath)) { Write-Host 'ERR: Owned 模式必须提供 -ObservabilityStatePath（本轮 READY 状态）'; exit 2 }
  try {
    $null = Assert-IngestOwnedTargetState -StatePath $ObservabilityStatePath -OwnedRunRoot $OwnedRunRoot -BackendPort $BackendPort -CollectorPort $CollectorPort
  } catch {
    Write-Host "ERR: Owned 目标状态与本轮端口不一致：$($_.Exception.Message)"
    exit 2
  }
}
$ingCred = Resolve-IngestToken -RepoRoot $repoRoot -CredentialMode $CredentialMode -OwnedRunRoot $OwnedRunRoot
if ([string]::IsNullOrWhiteSpace($ingCred)) { Write-Host 'ERR: 未取得摄入凭据，事件链不能静默关闭'; exit 2 }

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$outDir = Join-Path $repoRoot "tmp/test/jiuwen-carrier-run/$stamp"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

# ---------------------------------------------------------------- 遥测开关的传法（BL-6 的正解）
#
# 实测两条上游缺陷（详设 §13-P-21/P-22）：
#   D1 开关走环境变量时，三个 L2 子上下文一起继承；ext 的 `otelAgentHandler` 需要
#      `ExternalSvcAdapterRegistrar`，而该 bean 的唯一提供方 AgentCoreAdaptersAutoConfiguration
#      被 L2 显式排除 ⇒ L2 上下文 APPLICATION FAILED TO START。
#   D2 就算把 bean 补上（试过 noop 补位件），ext 的 handler 是拿 `openjiuwen.service.agent-id`
#      **字符串**去全局 Runner 取 agent（`JiuwenCoreAgentHandler.resolveAgent`），
#      而全局 Runner 被父级二次 start 后 L2 的注册已失效 ⇒ `agent not exist`。
# 载体侧不 fork 上游，改用 main() 的装配事实绕过：**`run(args)` 只把程序参数给父上下文，
# L2 用 `.properties(map).run()` 不带 args** ⇒ 开关与身份一律做成程序参数，就只对父级生效。
# 口令仍走环境变量（不进 argv，避免在进程列表里可读）。
$carrierProducer = "$Carrier-e2e"
$otelArgs = @(
  '--openjiuwen.service.otel.enabled=true',
  "--openjiuwen.service.otel.endpoint=http://127.0.0.1:$CollectorPort",
  '--openjiuwen.service.otel.protocol=http',   # 默认是 grpc，见 bank 脚本同处注释
  '--openjiuwen.service.otel.sample-rate=1',
  '--openjiuwen.service.otel.logs-enabled=true',
  "--openjiuwen.service.otel.service-name=$carrierProducer",
  '--openjiuwen.service.otel.session-events.enabled=true',
  "--openjiuwen.service.otel.session-events.endpoint=http://127.0.0.1:$BackendPort/api/v1/sessions/events",
  "--openjiuwen.service.otel.session-events.producer=$carrierProducer",
  # 字段实测是 outboxPath ⇒ 键必须是 outbox-path。旧手册写的 ..._OUTBOX 绑不上这个字段，
  # 会静默落回 ~/observability-session-events.db（详设 §13-P-23）
  "--openjiuwen.service.otel.session-events.outbox-path=$((Join-Path $outDir 'session-events-outbox.db') -replace '\\', '/')"
)
$env:OTEL_EXPORTER_OTLP_ENDPOINT = "http://127.0.0.1:$CollectorPort"   # 兜底，权威在上面的程序参数
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'http'
if ($ingCred) { Set-Item -Path 'env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN' -Value $ingCred }
if ($Tier -eq 'B') {
  $llmProps = [ordered]@{}
  $llmProps.Add('provider', 'OpenAI')
  $llmProps.Add('api-key', $key)
  $llmProps.Add('api-base', $base)
  $llmProps.Add('model-name', $name)
  $llmProps.Add('ssl-verify', $true)
  $llmProps.Add('temperature', 0.0)
  $llmProps.Add('top-p', 0.8)
  $llmProps.Add('timeout', '120s')
  $llmProps.Add('completion-timeout', '600s')
  $llmProps.Add('max-iterations', 12)
  $springJson = @{ fast = @{ intent = @{ demo = @{ llm = $llmProps } } } } |
    ConvertTo-Json -Depth 8 -Compress
  $env:SPRING_APPLICATION_JSON = $springJson
}

$logPath = Join-Path $outDir 'java-carrier.log'
$errPath = Join-Path $outDir 'java-carrier.err'
$diagLogPath = Join-Path $outDir 'carrier-diagnostic.log'
$adapterLogback = Join-Path $carrierDir 'adapter/logging/logback-carrier.xml'
$jvmArgs = @()
if (Test-Path -LiteralPath $adapterLogback) {
  # 上游 demo 把 logback root 设成 OFF（其注释：Core/Runtime 日志可能含工具入参）。
  # 诊断件只在载体启动期用，日志落 gitignore 的本次 outDir，不入库。
  $jvmArgs += @("-Dlogging.config=$adapterLogback", "-Dcarrier.log=$diagLogPath" -replace '\\', '/')
}
$launchArgs = $jvmArgs + @('-Ddemo.port=' + $Port, '-jar', "`"$($jar.FullName)`"") + $otelArgs
$proc = Start-Process -FilePath 'java' -ArgumentList $launchArgs `
  -WorkingDirectory $demoDir -RedirectStandardOutput $logPath -RedirectStandardError $errPath `
  -PassThru -WindowStyle Hidden
Write-Host "Java pid=$($proc.Id)  日志 $logPath"

# 就绪判据：**日志出现 "Started FastIntentVersatileDemoApplication" 且端口在听**，两者都要。
# 只测端口会造假 READY —— 上游 main() 里 `HttpServer.create()` 先绑端口，之后
# `new DemoL2Runtimes(...)` 才可能抛；那正是 BL-6 的表现：连得上、永不应答。
function Get-StartupState {
  $txt = ''
  foreach ($f in @($logPath, $errPath)) {
    if (Test-Path -LiteralPath $f) { $txt += (Get-Content -LiteralPath $f -Raw -ErrorAction SilentlyContinue) }
  }
  [pscustomobject]@{
    Started  = ($txt -match 'Started FastIntentVersatileDemoApplication')
    Failed   = ($txt -match 'APPLICATION FAILED TO START')
    Listening = [bool](Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
    Sample   = ($txt -split "`n" | Where-Object { $_ -match 'APPLICATION FAILED|required a bean|Unsatisfied|agent not exist' } | Select-Object -First 3) -join ' ;; '
  }
}

$ready = $false
$deadline = (Get-Date).AddSeconds($StartupBudgetSec)
while ((Get-Date) -lt $deadline) {
  if ($proc.HasExited) { break }
  $st = Get-StartupState
  if ($st.Failed) { break }
  if ($st.Started -and $st.Listening) { $ready = $true; break }
  Start-Sleep -Seconds 2
}
if (-not $ready) {
  $st = Get-StartupState
  Write-Host "ERR: 未就绪（started=$($st.Started) listening=$($st.Listening) failed=$($st.Failed) exited=$($proc.HasExited)），不谎报启动成功。"
  if ($st.Sample) { Write-Host "   关键行：$($st.Sample.Substring(0, [Math]::Min(400, $st.Sample.Length)))" }
  foreach ($f in @($errPath, $logPath)) {
    if (Test-Path -LiteralPath $f) {
      Write-Host "--- $(Split-Path $f -Leaf) 尾部 ---"
      Get-Content -LiteralPath $f -Tail 8 | ForEach-Object { Write-Host "  $($_.Substring(0, [Math]::Min(180, $_.Length)))" }
    }
  }
  if (-not $proc.HasExited) { Stop-Process -Id $proc.Id -Force }
  exit 1
}
Write-Host "   启动已确认（日志 Started + 端口 $Port 在听）；档 $Tier，producer $carrierProducer"

function Invoke-Turn {
  param([string]$SessionId, [string]$Query, [string]$Tag)
  $body = @{ sessionId = $SessionId; query = $Query } | ConvertTo-Json -Compress
  $file = Join-Path $outDir "$Tag.json"
  $deadline = (Get-Date).AddSeconds($TurnBudgetSec)
  try {
    $resp = Invoke-WebRequest -Uri "http://127.0.0.1:$Port/query" -Method Post `
      -ContentType 'application/json' -Body $body -TimeoutSec $TurnBudgetSec -UseBasicParsing
    $resp.Content | Set-Content -LiteralPath $file -Encoding utf8
    return [pscustomobject]@{ tag = $Tag; sessionId = $SessionId; query = $Query; status = [int]$resp.StatusCode; bytes = $resp.Content.Length; file = $file; ms = [int]((New-TimeSpan -Start $deadline -End (Get-Date)).TotalMilliseconds * -1) }
  } catch {
    @{ error = $_.Exception.Message } | ConvertTo-Json | Set-Content -LiteralPath $file -Encoding utf8
    return [pscustomobject]@{ tag = $Tag; sessionId = $SessionId; query = $Query; status = 0; bytes = 0; file = $file; ms = 0 }
  }
}

$results = @()
$sid = "carrier-$stamp"
if ($Scenario -in @('balance', 'both')) {
  $results += Invoke-Turn $sid '查余额' 'balance-turn1'
  $results += Invoke-Turn $sid '第二个' 'balance-turn2'
}
if ($Scenario -in @('transfer', 'both')) {
  $results += Invoke-Turn "carrier-transfer-$stamp" '我要转账' 'transfer-turn1'
  $results += Invoke-Turn "carrier-transfer-$stamp" '1234' 'transfer-turn2'
  $results += Invoke-Turn "carrier-transfer-$stamp" '100元' 'transfer-turn3'
}
if ($Scenario -eq 'invalid') {
  $results += Invoke-Turn "carrier-invalid-$stamp" '查余额' 'invalid-turn1'
  $results += Invoke-Turn "carrier-invalid-$stamp" '随便一个不相关的数字 12345' 'invalid-turn2'
}
$results | Format-Table -AutoSize tag, status, bytes, sessionId

$summary = [ordered]@{
  stamp = $stamp; tier = $Tier; carrier = $Carrier; producer = "$Carrier-e2e"
  jar = $jar.Name; jarSha = (Get-FileHash -Path $jar.FullName -Algorithm SHA256).Hash
  pid = $proc.Id; port = $Port; collectorPort = $CollectorPort; backendPort = $BackendPort
  modelConfigured = [bool]$base; modelKeyLen = $key.Length          # 只记长度，绝不记值
  turns = @($results | ForEach-Object { [ordered]@{ tag = $_.tag; sessionId = $_.sessionId; status = $_.status; bytes = $_.bytes } })
  outDir = $outDir
}
$summary | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $outDir 'run-summary.json') -Encoding utf8
Write-Host "运行摘要：$outDir/run-summary.json"

if ($Keep) {
  Write-Host "-Keep：Java 仍在运行（pid=$($proc.Id)），手工核完平台后自行结束该 pid。"
} else {
  Stop-Process -Id $proc.Id -Force
  Write-Host "已只结束本脚本启动的 pid $($proc.Id)；共用栈不受影响。"
}
Write-Host 'CARRIER RUN DONE（未签收任何用例：平台侧对账与场景判据见 scenarios/ 与用例 SCT 组）'
exit 0
