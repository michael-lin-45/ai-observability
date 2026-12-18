# 真实摄入 / 授权查询（E 组、P 组）的运行器入口（测试方案 §2 第 33 行）
#
# 仅对已有原生执行器的用例裁决实际结果。缺执行器或资源时记录精确阻塞：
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
    [string]$BackendJar,
    [string]$CollectorExe,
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
    @{ Id = 'TOK-E01'; Need = '标准 Collector 指标及授权查询'; Native = 'collector_standard'; Field = 'stored_fact' }
    @{ Id = 'TOK-E02'; Need = '标准 Collector Trace 及授权查询'; Native = 'collector_standard'; Field = 'trace_id' }
    @{ Id = 'TOK-E03'; Need = '标准 Collector 日志及授权查询'; Native = 'collector_standard'; Field = 'authorized_logs' }
    @{ Id = 'TOK-E04'; Need = 'native Collector 指标及授权查询'; Native = 'collector_native'; Field = 'stored_fact' }
    @{ Id = 'TOK-E05'; Need = 'native Collector Trace、配置 SHA 与 PID'; Native = 'collector_native'; Field = 'trace_id' }
    @{ Id = 'TOK-E06'; Need = 'native Collector 日志及授权查询'; Native = 'collector_native'; Field = 'authorized_logs' }
    @{ Id = 'TOK-E07'; Need = 'native 启动器 BANK 分发与可靠事件全链'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E08'; Need = 'Java fast/bank 实际双启动器和发送器'; Block = 'Owned 用例实现未编写（本轮仅离线）；fast 档兼容性另见 TOK-F10' }
    @{ Id = 'TOK-E09'; Need = 'Spring 标准启动器 OBS 分发与可靠事件全链'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-E10'; Need = '所有治理机器入口错误或无凭据负控'; Suite = 'ingest.IdentityIngestHttpAcceptanceTest'; Test = 'machineRoutesRejectMissingAndWrongCredentialBeforeAnyFactWrite' }
    @{ Id = 'TOK-E11'; Need = '真实后端单条 422、混合批 207 与持久隔离'; Suite = 'ingest.IdentityIngestHttpAcceptanceTest'; Test = 'unsupportedSchemaIsQuarantinedForSingleAndMixedBatch' }
    @{ Id = 'TOK-E12'; Need = '真实后端 202、重复 200 与单一会话事实'; Suite = 'ingest.IdentityIngestHttpAcceptanceTest'; Test = 'sys04SnakeCaseSessionProducerOwnsFactAndDuplicateRemainsIdempotent' }
    @{ Id = 'TOK-E13'; Need = '私有栈多轮重启与共享状态守恒'; Block = 'Owned 用例实现未编写（本轮仅离线）' }
    @{ Id = 'TOK-P01'; Need = '实际制品首次改密门'; Native = 'TOK-P01' }
    @{ Id = 'TOK-P02'; Need = '改密后有限授权的有数据及空窗口查询'; Native = 'TOK-P02' }
    @{ Id = 'TOK-P03'; Need = '真实授权集合及显式越权和不存在系统'; Suite = 'security.SystemScopeHttpContractTest'; Test = 'meProjectsOnlyReadableSystemsAndZeroOrExplicitUnauthorizedRequestsAre403' }
)
$sharedCase = @{ Id = 'TOK-E14'; Need = '共享窗口许可 + 窗口清单'; Block = '共享窗口未获许可，按令不执行' }

$requested = if ($CaseId) { @($CaseId) } else {
    switch ($Phase) {
        'Shared' { @('TOK-E14') }
        default { @($registry | ForEach-Object { $_.Id }) }
    }
}
if ($CaseId -and $Phase -ne 'Shared' -and $CaseId -notin $registry.Id) {
    Write-Host "[E2E] Unknown Owned/Preflight case: $CaseId" -ForegroundColor Red
    exit 2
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

# Reuse the real loopback HTTP acceptance class with its private H2 and production ingress.
$ownedReports = @{}
$ownedLog = Join-Path $OutputRoot 'owned-http-maven.log'
if ($Phase -eq 'Owned' -and -not $SimulateAllPass -and -not $SimulateFail) {
    $cases = @($registry | Where-Object { $_.Id -in $requested -and $_.Test })
    if ($cases.Count -gt 0) {
        $build = Join-Path $OutputRoot 'owned-http-target'
        if (Test-Path -LiteralPath $build) { throw "Choose an unused OutputRoot: $build" }
        $selector = (($cases | Group-Object Suite | ForEach-Object {
            ('com.observability.' + $_.Name + '#' + ($_.Group.Test -join '+'))
        }) -join ',')
        $backend = Join-Path $RepoRoot 'observability/backend'
        $evidenceRun = Split-Path -Leaf $OutputRoot
        Push-Location $backend
        try {
            & ./mvnw.cmd -o test "-Dtest=$selector" "-Dobservability.build.dir=$build" "-Dtask1.evidenceRun=$evidenceRun" *> $ownedLog
            $ownedExit = $LASTEXITCODE
        } finally { Pop-Location }
        foreach ($suite in ($cases.Suite | Select-Object -Unique)) {
            $xml = Join-Path $build "surefire-reports/TEST-com.observability.$suite.xml"
            if (Test-Path -LiteralPath $xml) {
                foreach ($test in ([xml](Get-Content -Raw -LiteralPath $xml)).testsuite.testcase) {
                    $ownedReports[$test.name] = if ($test.failure -or $test.error) { 'FAIL' }
                        elseif ($test.skipped) { 'BLOCKED' } else { 'PASS' }
                }
            }
        }
        Set-Content -LiteralPath (Join-Path $OutputRoot 'owned-http-maven.exit') -Value $ownedExit
    }
}


# The executable tests use a private working directory, generated credentials and loopback ports.
$nativeReceipt = $null
$nativeExit = $null
$nativeLog = Join-Path $OutputRoot 'owned-jar.log'
$nativeResult = Join-Path $OutputRoot 'owned-jar/result.json'
$nativeCases = @($registry | Where-Object { $_.Id -in $requested -and $_.Native })
$nativeBlocked = '缺 -BackendJar 指定已构建的候选制品'
if ($Phase -eq 'Owned' -and $nativeCases.Count -gt 0 -and -not $SimulateAllPass -and -not $SimulateFail) {
    if ($BackendJar -and -not (Test-Path -LiteralPath $BackendJar -PathType Leaf)) {
        $nativeBlocked = '指定的候选 JAR 不存在'
    } elseif ($BackendJar -and -not (Get-Command python -ErrorAction SilentlyContinue)) {
        $nativeBlocked = '缺 Python 3.11+ 执行入口'
    } elseif ($BackendJar) {
        $collectorCases = @($nativeCases | Where-Object Native -Like 'collector_*')
        if (-not $CollectorExe) { $CollectorExe = Join-Path $RepoRoot 'observability/otelcol-contrib.exe' }
        $collectorPresent = Test-Path -LiteralPath $CollectorExe -PathType Leaf
        $command = @((Join-Path $PSScriptRoot 'run-ingest-token-owned-jar.py'),
            (Resolve-Path -LiteralPath $BackendJar).Path, (Join-Path $OutputRoot 'owned-jar'))
        if ($collectorCases.Count -gt 0 -and $collectorPresent) {
            $command += @('--collector', (Resolve-Path -LiteralPath $CollectorExe).Path,
                '--standard-config', (Join-Path $RepoRoot 'observability/otel-collector/config-demo.yaml'),
                '--native-config', (Join-Path $PSScriptRoot 'fixtures/native-reconciliation-collector.yaml'))
        }
        if ($collectorPresent -or @($nativeCases | Where-Object Native -NotLike 'collector_*').Count -gt 0) {
            if (Test-Path -LiteralPath (Join-Path $OutputRoot 'owned-jar')) {
                throw 'Choose an unused OutputRoot for the executable acceptance run'
            }
            & python @command *> $nativeLog
            $nativeExit = $LASTEXITCODE
            Set-Content -LiteralPath (Join-Path $OutputRoot 'owned-jar.exit') -Value $nativeExit
            if (Test-Path -LiteralPath $nativeResult -PathType Leaf) {
                $nativeReceipt = Get-Content -Raw -LiteralPath $nativeResult | ConvertFrom-Json -AsHashtable
            }
        }
        if (-not $collectorPresent) { $nativeBlocked = '缺 Collector 可执行文件，可通过 -CollectorExe 指定' }
    }
}

# ── 逐例裁决 ──
$rows = @()
foreach ($id in $requested) {
    $entry = $registry | Where-Object { $_.Id -eq $id }
    if (-not $entry) { $entry = $sharedCase }
    $status = 'BLOCKED'
    $blocker = $entry.Block
    $actual = "未实现：需要 $($entry.Need)"
    $caseEvidence = @((Join-Path $OutputRoot 'resource-preflight.json'))
    if ($entry.Test) {
        $blocker = '需要自有 HTTP 实测'
        if ($Phase -eq 'Owned' -and (Test-Path -LiteralPath $ownedLog)) {
            $caseEvidence += $ownedLog
            if ($ownedReports.ContainsKey($entry.Test)) {
                $status = $ownedReports[$entry.Test]
                $actual = "$($entry.Test) => $status"
                $blocker = if ($status -eq 'BLOCKED') { '测试报告已跳过' } else { '' }
            } else {
                $blocker = "Maven exit=$ownedExit，缺该方法的实测 XML"
                $actual = $blocker
            }
        }
    }


    if ($entry.Native) {
        $blocker = $nativeBlocked
        $actual = $blocker
        if ($Phase -eq 'Owned' -and $null -ne $nativeExit) {
            $caseEvidence += $nativeLog
            if ($nativeReceipt) {
                $caseEvidence += $nativeResult
                $receipt = $nativeReceipt[$entry.Native]
                if ($receipt -and (-not $entry.Field -or $receipt[$entry.Field])) {
                    $status = 'PASS'
                    $actual = '私有可执行制品端到端证据已落盘'
                    $blocker = ''
                }
            }
            if ($status -ne 'PASS' -and $nativeExit -ne 0) {
                $actual = "私有可执行制品验收退出 $nativeExit，见日志"
                if ($nativeReceipt -and $nativeReceipt['failed_case'] -eq $id) {
                    $status = 'FAIL'
                    $blocker = ''
                } else {
                    $blocker = '执行器未取得该用例的独立证据'
                }
            }
        }
    }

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
        evidencePaths = $caseEvidence
        exitCode = if ($entry.Test -and $Phase -eq 'Owned') { $ownedExit } elseif ($entry.Native) { $nativeExit } else { $null }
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
