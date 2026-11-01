# ingest token 统一 · 合同测试入口（U/S/M/D）
#
# 退出码（测试方案 §1）：0=请求用例全 PASS；1=存在 FAIL；2=无 FAIL 但有 BLOCKED/NOT_RUN 或前置失败。
# 该汇总本身也要可信：至少注入一次失败和一次阻塞，验证不会假绿（TOK-D04）。
param(
    [ValidateSet('unit', 'startup', 'migration', 'docs', 'all')][string]$Suite = 'all',
    [string]$CaseId = '',
    [string]$OutputRoot = '',
    [string]$RepoRoot = '',
    # D04 用：强制让本次汇总看到一条 FAIL / 一条 BLOCKED
    [switch]$SimulateFailure,
    [switch]$SimulateBlocked,
    # 仅内部使用：打印将要执行的用例后退出，不跑测试
    [switch]$ListOnly
)

$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false) } catch { }
$OutputEncoding = [System.Text.UTF8Encoding]::new($false)

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $RepoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
}
$RepoRoot = [System.IO.Path]::GetFullPath($RepoRoot)
$tmpTest = [System.IO.Path]::GetFullPath((Join-Path $RepoRoot 'tmp\test'))
if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
    $OutputRoot = Join-Path $tmpTest ("ingest-token\contracts-" + (Get-Date -Format 'yyyyMMdd-HHmmss'))
}
$OutputRoot = [System.IO.Path]::GetFullPath($OutputRoot)
if (-not $OutputRoot.StartsWith($tmpTest, [System.StringComparison]::OrdinalIgnoreCase)) {
    Write-Host "[✗] OutputRoot 必须在 $tmpTest 下（实际 $OutputRoot）" -ForegroundColor Red
    exit 2
}
New-Item -ItemType Directory -Force -Path $OutputRoot | Out-Null

$psExe = (Get-Process -Id $PID).Path

$suiteIds = [ordered]@{
    unit      = @(1..20 | ForEach-Object { 'TOK-U{0:D2}' -f $_ })
    startup   = @(1..16 | ForEach-Object { 'TOK-S{0:D2}' -f $_ })
    migration = @(1..6 | ForEach-Object { 'TOK-M{0:D2}' -f $_ })
    docs      = @(1..4 | ForEach-Object { 'TOK-D{0:D2}' -f $_ })
}
$suiteIds['all'] = $suiteIds['unit'] + $suiteIds['startup'] + $suiteIds['migration'] + $suiteIds['docs']

$requested = if ($CaseId) { @($CaseId) } else { @($suiteIds[$Suite]) }
$requested = @($requested | Sort-Object -Unique)

if ($ListOnly) {
    $requested -join ','
    exit 0
}

$manifest = [pscustomobject]@{
    runId      = (Split-Path -Leaf $OutputRoot)
    suite      = $Suite
    caseId     = $CaseId
    repoRoot   = $RepoRoot
    outputRoot = $OutputRoot
    requested  = $requested
    startedAt  = (Get-Date).ToUniversalTime().ToString('o')
    entryHashes = [pscustomobject]@{
        tests        = (Get-FileHash -LiteralPath (Join-Path $RepoRoot 'test/observability/ingest-token-contracts.tests.ps1') -Algorithm SHA256).Hash.ToLowerInvariant()
        resolver     = (Get-FileHash -LiteralPath (Join-Path $RepoRoot 'scripts/observability/Resolve-IngestToken.ps1') -Algorithm SHA256).Hash.ToLowerInvariant()
        preflight    = (Get-FileHash -LiteralPath (Join-Path $RepoRoot 'scripts/observability/IngestLaunchPreflight.ps1') -Algorithm SHA256).Hash.ToLowerInvariant()
        restart      = (Get-FileHash -LiteralPath (Join-Path $RepoRoot 'observability/scripts/restart-observability-stack.ps1') -Algorithm SHA256).Hash.ToLowerInvariant()
        start        = (Get-FileHash -LiteralPath (Join-Path $RepoRoot 'observability/scripts/start-observability-stack.ps1') -Algorithm SHA256).Hash.ToLowerInvariant()
    }
}
($manifest | ConvertTo-Json -Depth 6) | Set-Content -LiteralPath (Join-Path $OutputRoot 'manifest.json') -Encoding utf8

Write-Host "== ingest-token contracts | suite=$Suite | cases=$($requested.Count) | out=$OutputRoot" -ForegroundColor Cyan

# 测试主体在独立子进程里跑：它自己不 exit，由这里统一裁决
$testsScript = Join-Path $RepoRoot 'test/observability/ingest-token-contracts.tests.ps1'
$stdout = Join-Path $OutputRoot 'tests.stdout.log'
$stderr = Join-Path $OutputRoot 'tests.stderr.log'
$childArgs = @('-NoProfile', '-File', $testsScript, '-FixtureRoot', (Join-Path $OutputRoot 'fixtures'), '-OutputRoot', $OutputRoot, '-RepoRoot', $RepoRoot, '-Suite', $Suite)
if ($CaseId) { $childArgs += @('-CaseId', $CaseId) }
$proc = Start-Process -FilePath $psExe -ArgumentList $childArgs -PassThru -WindowStyle Hidden -RedirectStandardOutput $stdout -RedirectStandardError $stderr
$finished = $proc.WaitForExit(1800000)
if (-not $finished) { try { Stop-Process -Id $proc.Id -Force } catch { } }
if (Test-Path -LiteralPath $stdout) { Get-Content -LiteralPath $stdout | ForEach-Object { Write-Host $_ } }
if (Test-Path -LiteralPath $stderr) {
    $errText = Get-Content -Raw -LiteralPath $stderr
    if ($errText -and $errText.Trim()) { Write-Host $errText -ForegroundColor DarkYellow }
}

# ── 汇总 ──
$rows = @()
$resultFile = Join-Path $OutputRoot 'results.jsonl'
if (Test-Path -LiteralPath $resultFile) {
    foreach ($line in Get-Content -LiteralPath $resultFile) {
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        try { $rows += ($line | ConvertFrom-Json) } catch { }
    }
}

$byId = @{}
foreach ($r in $rows) { if (-not $byId.ContainsKey($r.caseId)) { $byId[$r.caseId] = $r } }

$aggregated = @()
foreach ($id in $requested) {
    if ($id -eq 'TOK-D04') { continue }   # D04 由本脚本自检后在下面补
    if ($byId.ContainsKey($id)) {
        $aggregated += $byId[$id]
    } else {
        $aggregated += [pscustomobject]@{
            caseId = $id; subcase = ''; status = 'NOT_RUN'; expected = ''; actual = '用例未产生结果'
            blocker = ''; evidence = @(); at = (Get-Date).ToUniversalTime().ToString('o')
        }
    }
}

# ── D04：汇总可信度自检（失败=1、阻塞=2、全通过=0） ──
function Invoke-SelfProbe {
    param([string]$Tag, [string[]]$Extra)
    $probeOut = Join-Path $OutputRoot "d04-$Tag"
    $probeArgs = @('-NoProfile', '-File', $PSCommandPath, '-Suite', 'unit', '-CaseId', 'TOK-U01', '-OutputRoot', $probeOut, '-RepoRoot', $RepoRoot) + $Extra
    $p = Start-Process -FilePath $psExe -ArgumentList $probeArgs -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $OutputRoot "d04-$Tag.out") -RedirectStandardError (Join-Path $OutputRoot "d04-$Tag.err")
    $ok = $p.WaitForExit(900000)
    return [pscustomobject]@{ ExitCode = $(if ($ok) { $p.ExitCode } else { -1 }); Out = $probeOut }
}

if ($requested -contains 'TOK-D04' -and -not $CaseId) {
    $failProbe = Invoke-SelfProbe -Tag 'fail' -Extra @('-SimulateFailure')
    $blockProbe = Invoke-SelfProbe -Tag 'block' -Extra @('-SimulateBlocked')
    $d04Evidence = @()
    $d04Status = 'PASS'
    $d04Actual = "fail=$($failProbe.ExitCode) block=$($blockProbe.ExitCode)"
    if ($failProbe.ExitCode -ne 1) { $d04Status = 'FAIL'; $d04Actual += '（注入 FAIL 未得到 exit 1）' }
    if ($blockProbe.ExitCode -ne 2) { $d04Status = 'FAIL'; $d04Actual += '（注入 BLOCKED 未得到 exit 2）' }
    # 正常路径的可信性：本轮的 exit 由下面统一裁决，全 PASS 时必须 0
    foreach ($t in @('fail', 'block')) {
        foreach ($f in @("d04-$t.out", "d04-$t.err")) {
            $p = Join-Path $OutputRoot $f
            if (Test-Path -LiteralPath $p) { $d04Evidence += $p }
        }
    }
    $aggregated += [pscustomobject]@{
        caseId = 'TOK-D04'; subcase = ''; status = $d04Status; expected = 'FAIL→1 / BLOCKED→2 / 全 PASS→0'
        actual = $d04Actual; blocker = ''; evidence = $d04Evidence; at = (Get-Date).ToUniversalTime().ToString('o')
    }
}

# 注入（仅供 D04 自检）：先改结果再算退出码
if ($SimulateFailure) {
    $aggregated += [pscustomobject]@{ caseId = 'SIM-FAIL'; subcase = ''; status = 'FAIL'; expected = '注入'; actual = '注入 FAIL'; blocker = ''; evidence = @(); at = (Get-Date).ToUniversalTime().ToString('o') }
}
if ($SimulateBlocked) {
    $aggregated += [pscustomobject]@{ caseId = 'SIM-BLOCK'; subcase = ''; status = 'BLOCKED'; expected = '注入'; actual = '注入 BLOCKED'; blocker = '注入'; evidence = @(); at = (Get-Date).ToUniversalTime().ToString('o') }
}

($aggregated | ConvertTo-Json -Depth 6) | Set-Content -LiteralPath (Join-Path $OutputRoot 'case-results.json') -Encoding utf8

$fail = @($aggregated | Where-Object { $_.status -eq 'FAIL' })
$hardBlocked = @($aggregated | Where-Object { $_.status -in @('BLOCKED', 'NOT_RUN') })

Write-Host ''
Write-Host '── 汇总 ──' -ForegroundColor Cyan
foreach ($g in @('U', 'S', 'M', 'D')) {
    $grp = @($aggregated | Where-Object { $_.caseId -match "^TOK-$g\d{2}$" })
    if ($grp.Count -eq 0) { continue }
    $p = @($grp | Where-Object { $_.status -eq 'PASS' }).Count
    $f = @($grp | Where-Object { $_.status -eq 'FAIL' }).Count
    $b = @($grp | Where-Object { $_.status -eq 'BLOCKED' }).Count
    $nr = @($grp | Where-Object { $_.status -eq 'NOT_RUN' }).Count
    Write-Host ("  {0}: total={1} PASS={2} FAIL={3} BLOCKED={4} NOT_RUN={5}" -f $g, $grp.Count, $p, $f, $b, $nr)
}
if ($fail.Count -gt 0) {
    Write-Host '  失败用例：' -ForegroundColor Red
    foreach ($r in $fail) { Write-Host ("    {0} {1} -> {2}" -f $r.caseId, $r.subcase, $r.actual) -ForegroundColor Red }
}
if ($hardBlocked.Count -gt 0) {
    Write-Host '  未通过/未执行：' -ForegroundColor Yellow
    foreach ($r in $hardBlocked) { Write-Host ("    {0} {1} -> {2}" -f $r.caseId, $r.status, ($r.blocker + ' ' + $r.actual).Trim()) -ForegroundColor Yellow }
}

$exitCode = 0
if ($fail.Count -gt 0) { $exitCode = 1 }
elseif ($hardBlocked.Count -gt 0) { $exitCode = 2 }
Write-Host ("  退出码 = {0}（0=全 PASS / 1=有 FAIL / 2=有 BLOCKED 或 NOT_RUN）" -f $exitCode) -ForegroundColor Cyan
exit $exitCode
