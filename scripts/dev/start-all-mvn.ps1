#Requires -Version 7.0
<#
.SYNOPSIS
    强制编译后启动本机全栈（配合 scripts/dev/start-all.ps1 与 stop-all.ps1）。

.DESCRIPTION
    为什么需要它：
      - jiuwen：start-all.ps1 直接 `java -jar` 跑预编译 jar，源码改了不会自动重打包；
      - obs-backend / spring-ai / shared-rag：start-all.ps1 走 `mvn spring-boot:run`，
        启动时确实会增量编译（test-compile），但 start-all 对「端口已被占用」的单元直接跳过，
        不先停旧进程，重启也不会用上新编译的 class。
    本脚本按目标单元：先停旧进程（可跳过）→ 强制编译 → 交给 start-all.ps1 启动并等待就绪。
    不参与编译的单元：otelcol / prometheus（二进制）；obs-ui / ui-spring / ui-jiuwen
    （vite 直接跑源码，改前端文件热更新即可，无需编译）。

.PARAMETER Only
    只处理指定单元，逗号分隔，与 start-all.ps1 同义；缺省=全栈。

.PARAMETER Clean
    清理 Maven 运行单元的固定编译目录（tmp/dev-run/build/<unit>），对 Jiuwen 执行 reactor clean。
    注意：需要目标服务已停止，否则 Windows 上可能因文件占用删不掉。

.PARAMETER BuildOnly
    只编译，不停止也不启动任何进程。

.PARAMETER JiuwenMavenRepo
    WP-7 源码构建缓存，含 wp7-sdk.json。也可用 JIUWEN_MAVEN_REPO 指定。

.PARAMETER NoStop
    启动前不调用 stop-all.ps1（端口占用仍会被 start-all.ps1 跳过，旧进程继续生效）。

.PARAMETER AiInsights
    透传 start-all.ps1。

.EXAMPLE
    pwsh -File scripts/dev/start-all-mvn.ps1
    pwsh -File scripts/dev/start-all-mvn.ps1 -Only jiuwen -JiuwenMavenRepo D:\build\m2
    pwsh -File scripts/dev/start-all-mvn.ps1 -Only spring-ai,shared-rag -Clean
    pwsh -File scripts/dev/start-all-mvn.ps1 -BuildOnly
#>
param(
    [string]$Only = '',
    [string]$JiuwenMavenRepo = $env:JIUWEN_MAVEN_REPO,
    [switch]$Clean,
    [switch]$BuildOnly,
    [switch]$NoStop,
    [switch]$AiInsights
)

$ErrorActionPreference = 'Stop'

$Root     = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$RunDir   = Join-Path $Root 'tmp\dev-run'
$BuildDir = Join-Path $RunDir 'build'
$BuildObs = if ($env:OBS_BUILD_DIR)           { $env:OBS_BUILD_DIR }           else { Join-Path $BuildDir 'obs-backend' }
$BuildAi  = if ($env:SPRING_AI_BUILD_DIR)     { $env:SPRING_AI_BUILD_DIR }     else { Join-Path $BuildDir 'spring-ai' }
$BuildRag = if ($env:SPRING_AI_RAG_BUILD_DIR) { $env:SPRING_AI_RAG_BUILD_DIR } else { Join-Path $BuildDir 'spring-ai-rag' }

$AdapterDir = Join-Path $Root 'demo\mobile-bank-jiuwen-java\adapter'
$SpringRoot = Join-Path $Root 'demo/mobile-bank-spring-ai'
. (Join-Path $PSScriptRoot 'workflow-bank.ps1')

$AllUnits = @('obs-backend','otelcol','prometheus','spring-ai','shared-rag','jiuwen','obs-ui','ui-spring','ui-jiuwen')
$Known    = @('obs-backend','spring-ai','shared-rag','jiuwen')   # 需要编译的单元

$targets = if ($Only) {
    $Only.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_ }
} else { $AllUnits | Where-Object { $_ -ne 'shared-rag' -or $env:JIUWEN_RAG_MODE -eq 'shared' } }
$unknown = @($targets | Where-Object { $AllUnits -notcontains $_ })
if ($unknown.Count -gt 0) { throw "未知单元：$($unknown -join ', ')" }

$mvn = (Get-Command mvn.cmd -ErrorAction SilentlyContinue).Source
if (-not $mvn) { throw 'mvn.cmd 不在 PATH，无法编译' }

function Test-Wanted([string]$Unit) { return ($targets -contains $Unit) }

function Invoke-MvnBuild([string]$WorkDir, [string]$Label, [string[]]$CliArgs) {
    Write-Host ("[{0}] 编译 {1} ..." -f (Get-Date -Format 'HH:mm:ss'), $Label)
    Push-Location $WorkDir
    try {
        & $mvn @CliArgs
        if ($LASTEXITCODE -ne 0) {
            throw ("编译失败（exit={0}）：{1}（工作目录 {2}）" -f $LASTEXITCODE, $Label, $WorkDir)
        }
    } finally {
        Pop-Location
    }
}

function Remove-BuildCache([string]$Path) {
    if (Test-Path -LiteralPath $Path) {
        Write-Host ("[{0}] 清理编译缓存：{1}" -f (Get-Date -Format 'HH:mm:ss'), $Path)
        Remove-Item -LiteralPath $Path -Recurse -Force
    }
}

$compileTargets = @($targets | Where-Object { $Known -contains $_ })
$skipped = @($targets | Where-Object { $Known -notcontains $_ })
Write-Host ("[{0}] 强制编译目标：{1}" -f (Get-Date -Format 'HH:mm:ss'), $(if ($compileTargets.Count -gt 0) { $compileTargets -join ', ' } else { '（无，均无需编译）' }))
if ($skipped.Count -gt 0) {
    Write-Host ("          无需编译（二进制/前端源码直跑）：{0}" -f ($skipped -join ', '))
}

if (Test-Wanted 'jiuwen') {
    $JiuwenJar = Get-WorkflowBankJar $AdapterDir
    if (!$JiuwenMavenRepo) { $JiuwenMavenRepo = Join-Path $HOME '.m2/repository' }
    if (!(Test-Path -LiteralPath (Join-Path $JiuwenMavenRepo 'wp7-sdk.json') -PathType Leaf)) {
        throw '请先按 adapter/owned-sdk/wp7/README.md 构建 SDK 和银行，再用 -JiuwenMavenRepo 指定缓存。'
    }
    $JiuwenMavenRepo = (Resolve-Path -LiteralPath $JiuwenMavenRepo).Path
    $null = Get-Command python -ErrorAction Stop
}

# 先停旧进程：jiuwen 的 jar 在运行中可能被文件锁占用，停掉后再打包更稳。
if (-not $BuildOnly -and -not $NoStop) {
    & pwsh -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'stop-all.ps1') -Only ($targets -join ',')
    if ($LASTEXITCODE -ne 0) { throw "停止旧进程失败（exit=$LASTEXITCODE）" }
}

# 与 start-all.ps1 相同的离线/代理口径
foreach ($n in @('HTTP_PROXY','HTTPS_PROXY','ALL_PROXY','http_proxy','https_proxy','all_proxy')) {
    if (Test-Path "Env:$n") { Remove-Item "Env:$n" -Force -ErrorAction SilentlyContinue }
}
$env:NO_PROXY   = '127.0.0.1,localhost,::1,.xf-yun.com,.sensenova.cn'
$env:MAVEN_OPTS = "$env:MAVEN_OPTS -Dfile.encoding=UTF-8".Trim()

# ★ -Daether... 必须作为「数组里的独立字符串」传入，不能写成裸 token：
#   PowerShell 会把点号当参数名分隔符，拆成 -Daether 与 .enhancedLocalRepository... 两段。
$aetherOpt = '-Daether.enhancedLocalRepository.trackingFilename=none'

if (Test-Wanted 'jiuwen') {
    $bankArgs = @('-o', $aetherOpt, "-Dmaven.repo.local=$JiuwenMavenRepo", '-DskipTests', '-pl', 'workflow-bank', '-am')
    if ($Clean) { $bankArgs += 'clean' }
    Invoke-MvnBuild $AdapterDir 'jiuwen（workflow-bank jar）' ($bankArgs + 'package')
    if (-not (Test-Path -LiteralPath $JiuwenJar)) {
        throw "打包后仍缺少 jiuwen jar：$JiuwenJar"
    }
    Assert-WorkflowBankJar $AdapterDir $JiuwenJar $JiuwenMavenRepo -FromBuild
    Write-Host ("          产出：{0}（{1}）" -f $JiuwenJar, (Get-Item -LiteralPath $JiuwenJar).LastWriteTime.ToString('MM-dd HH:mm:ss'))
}

if (Test-Wanted 'obs-backend') {
    $obsDir = Join-Path $Root 'observability\backend'
    if ($Clean) { Remove-BuildCache $BuildObs }
    Invoke-MvnBuild $obsDir 'obs-backend' @(
        '-o', $aetherOpt, '-DskipTests', "-Dobservability.build.dir=$BuildObs", 'test-compile'
    )
}

foreach ($pair in @(
    @{ Unit = 'spring-ai'; Dir = $BuildAi },
    @{ Unit = 'shared-rag'; Dir = $BuildRag }
)) {
    if (-not (Test-Wanted $pair.Unit)) { continue }
    if ($Clean) { Remove-BuildCache $pair.Dir }
    Invoke-MvnBuild $SpringRoot $pair.Unit @(
        '-o', $aetherOpt, '-DskipTests', "-Dobservability.build.dir=$($pair.Dir)", 'test-compile'
    )
}

if ($BuildOnly) {
    Write-Host ("[{0}] 编译完成（-BuildOnly，未停止/未启动任何进程）。" -f (Get-Date -Format 'HH:mm:ss'))
    exit 0
}

$startArgs = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $PSScriptRoot 'start-all.ps1'))
if ($Only) { $startArgs += @('-Only', $Only) }
if ($AiInsights) { $startArgs += '-AiInsights' }
if (Test-Wanted 'jiuwen') { $env:JIUWEN_MAVEN_REPO = $JiuwenMavenRepo }
& pwsh @startArgs
exit $LASTEXITCODE
