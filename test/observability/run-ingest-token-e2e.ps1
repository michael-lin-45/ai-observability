# 真实摄入 / 授权查询（E 组、P 组）的运行器入口（测试方案 §2 第 33 行）
#
# 为什么先有骨架：E01–E13 与 P01–P03 都需要「真实后端 + Collector + 发送器」，本轮（1023）
# 只做完离线修复与合同验证，这些用例的**实现**还没写。运行器先落地的价值不是"跑绿"，
# 而是把「没跑」变成**可复跑、可审计的 BLOCKED**：
#   · 逐例写状态与解除条件，缺资源按具体编号标 BLOCKED，绝不静默跳过；
#   · 退出码严格（0 全 PASS / 1 有 FAIL / 2 有 BLOCKED 或 NOT_RUN），禁止"没跑也算过"；
#   · Preflight 阶段只查依赖与占用，不默认对共享服务发请求（方案 §2 末段）；
#   · Owned 阶段前后比对共享文件 hash/mtime（只读，不读正文）。
#
# 用法：
#   pwsh -NoProfile -File test/observability/run-ingest-token-e2e.ps1 -Phase Preflight -OutputRoot tmp/test/ingest-token/r1023/e2e-preflight
#   pwsh -NoProfile -File test/observability/run-ingest-token-e2e.ps1 -Phase Owned     -OutputRoot tmp/test/ingest-token/r1023/e2e-owned
#   pwsh -NoProfile -File test/observability/run-ingest-token-e2e.ps1 -Phase Shared    -SharedWindowManifest <json> -OutputRoot tmp/test/ingest-token/r1023/e2e-shared
#
# 自检（证明汇总不会假绿/假红）：
#   … -Phase Preflight -SimulateAllPass -OutputRoot …   ⇒ exit 0
#   … -Phase Preflight -SimulateFail    -OutputRoot …   ⇒ exit 1

[CmdletBinding()]
param(
    [ValidateSet('Preflight', 'Owned', 'Shared')][string]$Phase = 'Preflight',
    [string]$CaseId,
    [Parameter(Mandatory = $true)][string]$OutputRoot,
    [string]$SharedWindowManifest,
    [string]$RepoRoot = '',
    [switch]$SimulateAllPass,
    [switch]$SimulateFail
)

$ErrorActionPreference = 'Stop'
$psExe = (Get-Process -Id $PID).Path

if (-not $RepoRoot) { $RepoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..')) }
$RepoRoot = [System.IO.Path]::GetFullPath($RepoRoot)

# OutputRoot 只允许落在 tmp/test 下：本脚本会写状态/日志，绝不允许写进源码树或共享目录
$tmpTest = [System.IO.Path]::GetFullPath((Join-Path $RepoRoot 'tmp/test'))
$OutputRoot = [System.IO.Path]::GetFullPath($OutputRoot)
if (-not $OutputRoot.StartsWith($tmpTest + [System.IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    Write-Host "[E2E] OutputRoot 必须在 $tmpTest 之下：$OutputRoot" -ForegroundColor Red
    exit 2
}
New-Item -ItemType Directory -Force -Path $OutputRoot | Out-Null

$sharedToken = Join-Path $RepoRoot 'observability/backend/data/obs-ingest-token.txt'

# ── 用例清单：把「实现状态」显式写进注册表，而不是靠"没有结果文件"来暗示 ──
# State = 'BLOCKED' 的用例必须在 blocker 里写清缺什么，否则下一轮无法判断能不能开工。
$registry = @(
    @{ Id = 'TOK-E01'; Need = '真实后端 + Collector + 指标发送器'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E02'; Need = '真实后端 + Collector + trace 发送器'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E03'; Need = '真实后端 + Collector + 日志发送器'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E04'; Need = '真实后端 + 会话事件发送器'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E05'; Need = '真实后端 + 授权查询账号'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E06'; Need = '真实后端 + 指标查询窗口'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E07'; Need = '真实后端 + 单类发送器（平台侧）'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E08'; Need = '真实后端 + fast/bank 两档载体'; Block = 'Owned 用例实现未编写（本轮仅离线）；fast 档兼容性另见 TOK-F10' }
    @{ Id = 'TOK-E09'; Need = '真实后端 + 422/ACK 反例通道'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E10'; Need = '真实后端 + 重复投递通道'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E11'; Need = '真实后端 + 隐私字段快照'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E12'; Need = '真实后端 + 跨系统隔离窗口'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E13'; Need = '真实后端 + 共享文件守恒比对'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-P01'; Need = 'P1-A 独立复验（不改授权）'; Block = 'P 组复验未编写；P1-A 账号态未闭' }
    @{ Id = 'TOK-P02'; Need = 'P1-A 独立复验（401/403 定性）'; Block = 'P 组复验未编写；P1-A 账号态未闭' }
    @{ Id = 'TOK-P03'; Need = 'P1-A 独立复验（scope 边界）'; Block = 'P 组复验未编写；P1-A 账号态未闭' }
)
$sharedCase = @{ Id = 'TOK-E14'; Need = '共享窗口许可 + 窗口清单'; Block = '共享窗口未获许可，按令不执行' }

$requested = if ($CaseId) { @($CaseId) } else {
    switch ($Phase) {
        'Shared' { @('TOK-E14') }
        default { @($registry | ForEach-Object { $_.Id }) }
    }
}
if ($Phase -eq 'Shared' -and $CaseId -and $CaseId -ne 'TOK-E14') {
    Write-Host "[E2E] Shared 阶段只服务 TOK-E14，收到 $CaseId" -ForegroundColor Red
    exit 2
}

# ── 资源与依赖预检（Preflight 只读；不向任何服务发请求） ──
function Get-ResourcePreflight {
    $os = Get-CimInstance Win32_OperatingSystem
    $ports = @(13133, 9090, 9091, 9092, 8765)
    $listeners = foreach ($p in $ports) {
        $c = Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue
        if ($c) {
            $pr = Get-Process -Id $c[0].OwningProcess -ErrorAction SilentlyContinue
            [pscustomobject]@{ port = $p; pid = $c[0].OwningProcess; name = $(if ($pr) { $pr.ProcessName } else { '?' }) }
        }
    }
    $sharedHash = $null; $sharedMtime = $null
    if (Test-Path -LiteralPath $sharedToken) {
        $sharedHash = (Get-FileHash -LiteralPath $sharedToken -Algorithm SHA256).Hash.ToLowerInvariant()
        $sharedMtime = (Get-Item -LiteralPath $sharedToken).LastWriteTimeUtc.ToString('o')
    }
    return [pscustomobject]@{
        at = (Get-Date).ToUniversalTime().ToString('o')
        phase = $Phase
        freeMemMB = [int]($os.FreePhysicalMemory / 1024)
        totalMemMB = [int]($os.TotalVisibleMemorySize / 1024)
        javaProcs = @(Get-Process java -ErrorAction SilentlyContinue).Count
        listeners = @($listeners)
        portsChecked = $ports
        sharedTokenHash = $sharedHash
        sharedTokenMtime = $sharedMtime
        sharedTokenValueRead = $false      # 只记 hash/mtime，绝不读正文
        # 路径与标准栈保持一致（observability/scripts/start-observability-stack.ps1 的 $collectorCfg / $promCfg），
        # 猜错路径会让预检永远显示"缺配置"而失去意义
        collectorExePresent = (Test-Path -LiteralPath (Join-Path $RepoRoot 'observability/otelcol-contrib.exe'))
        collectorConfigPresent = (Test-Path -LiteralPath (Join-Path $RepoRoot 'observability/otel-collector/config-demo.yaml'))
        prometheusConfigPresent = (Test-Path -LiteralPath (Join-Path $RepoRoot 'observability/prometheus/prometheus.yml'))
    }
}

$pre = Get-ResourcePreflight
($pre | ConvertTo-Json -Depth 5) | Set-Content -LiteralPath (Join-Path $OutputRoot 'resource-preflight.json') -Encoding utf8
Write-Host ("== ingest-token e2e | phase={0} | cases={1} | out={2}" -f $Phase, $requested.Count, $OutputRoot) -ForegroundColor Cyan
Write-Host ("   [RES] free={0}/{1} MB java={2} listeners={3}" -f $pre.freeMemMB, $pre.totalMemMB, $pre.javaProcs,
    $(if ($pre.listeners.Count) { ($pre.listeners | ForEach-Object { "$($_.port):$($_.pid)" }) -join ',' } else { 'none' })) -ForegroundColor DarkGray

# ── 逐例裁决 ──
$rows = @()
foreach ($id in $requested) {
    $entry = $registry | Where-Object { $_.Id -eq $id }
    if (-not $entry) { $entry = $sharedCase }
    $status = 'BLOCKED'
    $blocker = $entry.Block
    $actual = "未实现：需要 $($entry.Need)"

    if ($Phase -eq 'Shared') {
        if ([string]::IsNullOrWhiteSpace($SharedWindowManifest)) {
            $blocker = '缺 -SharedWindowManifest（Shared 阶段必填）'
        } elseif (-not (Test-Path -LiteralPath $SharedWindowManifest)) {
            $blocker = "窗口清单不存在：$SharedWindowManifest"
        } else {
            $blocker = '窗口清单已给，但 Shared 切换实现未编写；本脚本不会停任何未知进程'
        }
    }

    if ($SimulateAllPass) { $status = 'PASS'; $blocker = ''; $actual = '注入：全部 PASS（仅自检汇总与退出码）' }
    if ($SimulateFail -and $id -eq $requested[0]) { $status = 'FAIL'; $blocker = ''; $actual = '注入：一条 FAIL（仅自检）' }

    $rows += [pscustomobject]@{
        caseId  = $id
        subcase = ''
        phase   = $Phase
        status  = $status
        expected = $entry.Need
        actual  = $actual
        blocker = $blocker
        evidencePaths = @((Join-Path $OutputRoot 'resource-preflight.json'))
        at      = (Get-Date).ToUniversalTime().ToString('o')
    }
}

# ── Owned 收尾：共享文件守恒（只比对 hash/mtime） ──
if ($Phase -eq 'Owned') {
    $post = Get-ResourcePreflight
    $conserved = ($pre.sharedTokenHash -eq $post.sharedTokenHash) -and ($pre.sharedTokenMtime -eq $post.sharedTokenMtime)
    ([pscustomobject]@{ before = $pre.sharedTokenHash; after = $post.sharedTokenHash; mtimeBefore = $pre.sharedTokenMtime; mtimeAfter = $post.sharedTokenMtime; conserved = $conserved } |
        ConvertTo-Json -Depth 4) | Set-Content -LiteralPath (Join-Path $OutputRoot 'shared-file-baseline.json') -Encoding utf8
    if (-not $conserved) {
        $rows += [pscustomobject]@{
            caseId = 'SHARED-CONSERVATION'; subcase = ''; phase = $Phase; status = 'FAIL'
            expected = '共享文件 hash/mtime 前后一致'; actual = '共享文件在本次运行中被改动'
            blocker = ''; evidencePaths = @((Join-Path $OutputRoot 'shared-file-baseline.json')); at = (Get-Date).ToUniversalTime().ToString('o')
        }
    }
    Write-Host ("   [SHARED] conserved={0}" -f $conserved) -ForegroundColor DarkGray
}

($rows | ConvertTo-Json -Depth 6) | Set-Content -LiteralPath (Join-Path $OutputRoot 'case-results.json') -Encoding utf8

$fail = @($rows | Where-Object { $_.status -eq 'FAIL' })
$blocked = @($rows | Where-Object { $_.status -in @('BLOCKED', 'NOT_RUN') })
foreach ($r in $rows) {
    $color = switch ($r.status) { 'PASS' { 'Green' } 'FAIL' { 'Red' } default { 'Yellow' } }
    Write-Host ("   [{0}] {1} {2}" -f $r.status, $r.caseId, $r.actual) -ForegroundColor $color
}
Write-Host ''
Write-Host ("== 汇总 | PASS={0} FAIL={1} BLOCKED={2}" -f @($rows | Where-Object { $_.status -eq 'PASS' }).Count, $fail.Count, $blocked.Count)
if ($fail.Count) { Write-Host '   退出码 = 1（有 FAIL）'; exit 1 }
if ($blocked.Count) { Write-Host '   退出码 = 2（有 BLOCKED/NOT_RUN；不计 PASS）'; exit 2 }
Write-Host '   退出码 = 0（全部 PASS）'
exit 0
