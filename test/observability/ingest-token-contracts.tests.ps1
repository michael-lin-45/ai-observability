# ingest token 统一 · U/S/M/D 合同测试（设计 81 §3/§4/§7；测试方案 §4~§6/§8）
#
# 设计约束（测试方案 §5）：
#   * S 组使用**原入口逐字节副本**放进唯一 fixture 仓库；只把外部 stop/start/后端/子进程换成假件。
#     不重写一份"理想入口"来测试，也不改动待验证入口的执行流程。
#   * 每个用例记录入口源码 SHA256、命令、退出码、断言结果。
#   * 令牌正文只以「长度/哈希」形式进证据；fixture 值全部是假值。
#
# 本文件只负责断言与结果落盘（results.jsonl），汇总与退出码由 run-ingest-token-contracts.ps1 决定。
param(
    [string]$CaseId = '',
    [string]$Suite = 'all',
    [Parameter(Mandatory = $true)][string]$FixtureRoot,
    [Parameter(Mandatory = $true)][string]$OutputRoot,
    [string]$RepoRoot = ''
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$OutputEncoding = [Console]::OutputEncoding

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $RepoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
}
$RepoRoot = [System.IO.Path]::GetFullPath($RepoRoot)
$FixtureRoot = [System.IO.Path]::GetFullPath($FixtureRoot)
$OutputRoot = [System.IO.Path]::GetFullPath($OutputRoot)
$fxDir = Join-Path $RepoRoot 'test\observability\fixtures\ingest-token'
$vectorsFile = Join-Path $fxDir 'value-vectors.json'
$resultFile = Join-Path $OutputRoot 'results.jsonl'
$psExe = (Get-Process -Id $PID).Path

# 用例选择：CaseId 优先；否则按 Suite 展开（与 runner 的请求集合保持一致）
$script:Allowed = @{}
if ($CaseId) {
    $script:Allowed[$CaseId] = $true
} else {
    $map = @{
        unit      = @(1..20 | ForEach-Object { 'TOK-U{0:D2}' -f $_ })
        startup   = @(1..16 | ForEach-Object { 'TOK-S{0:D2}' -f $_ })
        migration = @(1..6 | ForEach-Object { 'TOK-M{0:D2}' -f $_ })
        docs      = @(1..3 | ForEach-Object { 'TOK-D{0:D2}' -f $_ })
    }
    $ids = if ($Suite -eq 'all') { $map['unit'] + $map['startup'] + $map['migration'] + $map['docs'] } else { $map[$Suite] }
    foreach ($id in @($ids)) { $script:Allowed[$id] = $true }
}

New-Item -ItemType Directory -Force -Path $OutputRoot, $FixtureRoot | Out-Null
if (Test-Path -LiteralPath $resultFile) { Remove-Item -LiteralPath $resultFile -Force }

. (Join-Path $RepoRoot 'scripts\observability\Resolve-IngestToken.ps1')
. (Join-Path $RepoRoot 'scripts\observability\IngestLaunchPreflight.ps1')

# ─────────────────────────────── 结果与断言 ───────────────────────────────
function Add-Result {
    param(
        [string]$Id, [string]$Status, [string]$Expected = '', [string]$Actual = '',
        [string]$Blocker = '', [string[]]$Evidence = @(), [string]$Subcase = ''
    )
    $rec = [pscustomobject]@{
        caseId   = $Id
        subcase  = $Subcase
        status   = $Status
        expected = $Expected
        actual   = $Actual
        blocker  = $Blocker
        evidence = @($Evidence)
        at       = (Get-Date).ToUniversalTime().ToString('o')
    }
    Add-Content -LiteralPath $resultFile -Value ($rec | ConvertTo-Json -Compress -Depth 5) -Encoding utf8
    $color = switch ($Status) { 'PASS' { 'Green' } 'FAIL' { 'Red' } default { 'Yellow' } }
    Write-Host ("  [{0}] {1} {2}" -f $Status, $Id, $(if ($Actual) { $Actual } else { '' })) -ForegroundColor $color
}

function Invoke-Case {
    param([string]$Id, [string]$Expected, [scriptblock]$Body)
    if (-not $script:Allowed.ContainsKey($Id)) { return }
    try {
        $evidence = & $Body
        Add-Result -Id $Id -Status 'PASS' -Expected $Expected -Actual '符合' -Evidence @($evidence | Where-Object { $_ })
    } catch {
        $msg = $_.Exception.Message
        # 带上出错位置：只给「消息」不足以定位，尤其非断言类异常
        $where = ($_.ScriptStackTrace -split "`n" | Select-Object -First 2) -join ' | '
        Add-Result -Id $Id -Status 'FAIL' -Expected $Expected -Actual ("$msg << $where") -Evidence @()
    }
}

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) { throw "断言失败：$Message" }
}
function Assert-Equal {
    param($Expected, $Actual, [string]$Message)
    if ("$Expected" -ne "$Actual") { throw "断言失败：$Message（期望=$Expected 实际=$Actual）" }
}
function Assert-Code {
    param([string]$ExpectedCode, [scriptblock]$Body, [string]$Message)
    $thrown = $null
    try { & $Body | Out-Null } catch { $thrown = $_.Exception.Message }
    if ($null -eq $thrown) { throw "断言失败：$Message（期望抛 $ExpectedCode，实际未抛）" }
    if (-not $thrown.StartsWith($ExpectedCode)) { throw "断言失败：$Message（期望 $ExpectedCode，实际 '$thrown'）" }
    return $thrown
}

# ─────────────────────────────── 通用夹具 ───────────────────────────────
function New-CaseRoot([string]$Id) {
    $root = Join-Path $FixtureRoot $Id
    if (Test-Path -LiteralPath $root) { Remove-Item -LiteralPath $root -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $root | Out-Null
    return $root
}

function Get-Sha256([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return $null }
    return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

# fixture 仓库：只放入口副本 + 真模块副本 + 假件；路径布局与真实仓库同构
function New-FixtureRepo {
    param(
        [Parameter(Mandatory = $true)][string]$CaseRoot,
        [string]$TokenValue,
        [switch]$TokenFile,
        [switch]$WithEntries,
        [switch]$WithFakeStopStart
    )
    $root = Join-Path $CaseRoot 'repo'
    foreach ($d in @('observability/scripts', 'observability/backend/data', 'scripts/observability', 'output')) {
        New-Item -ItemType Directory -Force -Path (Join-Path $root $d) | Out-Null
    }
    foreach ($m in @('Resolve-IngestToken.ps1', 'IngestLaunchPreflight.ps1', 'IngestStopDecision.ps1', 'initialize-ingest-token.ps1')) {
        $src = Join-Path $RepoRoot ("scripts/observability/$m")
        if (Test-Path -LiteralPath $src) { Copy-Item -LiteralPath $src -Destination (Join-Path $root "scripts/observability/$m") }
    }
    foreach ($module in @('StackPorts.ps1', 'Resolve-IngestToken.ps1', 'IngestLaunchPreflight.ps1', 'IngestStopDecision.ps1')) {
        $relative = "observability/scripts/$module"
        Copy-Item -LiteralPath (Join-Path $RepoRoot $relative) -Destination (Join-Path $root $relative)
    }
    New-Item -ItemType File -Path (Join-Path $root 'observability/backend/pom.xml') | Out-Null
    if ($WithEntries) {
        foreach ($entry in @('start-observability-stack.ps1', 'restart-observability-stack.ps1', 'Resolve-ObservabilityExecutable.ps1')) {
            Copy-Item -LiteralPath (Join-Path $RepoRoot "observability/scripts/$entry") -Destination (Join-Path $root "observability/scripts/$entry")
        }
    }
    if ($WithFakeStopStart) {
        # These executables are only checked for presence. The fake start never launches them.
        $promDir = Join-Path $root 'observability/prometheus-3.14.0.windows-386'
        New-Item -ItemType Directory -Path $promDir -Force | Out-Null
        New-Item -ItemType File -Path (Join-Path $promDir 'prometheus.exe') | Out-Null
        New-Item -ItemType File -Path (Join-Path $root 'observability/otelcol-contrib.exe') | Out-Null
        Copy-Item -LiteralPath (Join-Path $fxDir 'fake-stop.ps1') -Destination (Join-Path $root 'observability/scripts/stop-observability-stack.ps1')
        Copy-Item -LiteralPath (Join-Path $fxDir 'fake-start.ps1') -Destination (Join-Path $root 'observability/scripts/start-observability-stack.ps1')
    }
    # -TokenFile 只保证目录存在；空值不落盘（零字节文件由用例自己用字节 API 造）
    if (-not [string]::IsNullOrEmpty($TokenValue)) {
        [System.IO.File]::WriteAllText((Join-Path $root 'observability/backend/data/obs-ingest-token.txt'), $TokenValue, (New-Object System.Text.UTF8Encoding($false)))
    }
    return $root
}

function Get-FreePort {
    $l = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    $l.Start(); $port = $l.LocalEndpoint.Port; $l.Stop()
    return $port
}

function Start-FakeBackend {
    param([string]$CaseRoot, [int]$Port, [string]$Mode, [string]$ExpectedToken = '')
    New-Item -ItemType Directory -Force -Path $CaseRoot | Out-Null
    $state = Join-Path $CaseRoot "backend-$Mode-$Port.state"
    $record = Join-Path $CaseRoot "backend-$Mode-$Port.record"
    $argList = @('-NoProfile', '-File', (Join-Path $fxDir 'fake-backend.ps1'), '-Port', $Port, '-Mode', $Mode, '-RecordFile', $record, '-StateFile', $state)
    if ($ExpectedToken) { $argList += @('-ExpectedToken', $ExpectedToken) }
    $p = Start-Process -FilePath $psExe -ArgumentList $argList -PassThru -WindowStyle Hidden
    $deadline = (Get-Date).AddSeconds(20)
    while (-not (Test-Path -LiteralPath $state) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 100 }
    if (-not (Test-Path -LiteralPath $state)) { throw "假后端未就绪（mode=$Mode port=$Port）" }
    return [pscustomobject]@{ Process = $p; State = $state; Record = $record; Port = $Port; Mode = $Mode }
}

function Start-FakeBackendWithToken {
    param([string]$CaseRoot, [int]$Port, [string]$Mode, [string]$ExpectedToken)
    New-Item -ItemType Directory -Force -Path $CaseRoot | Out-Null
    return Start-FakeBackend -CaseRoot $CaseRoot -Port $Port -Mode $Mode -ExpectedToken $ExpectedToken
}

function Stop-FakeBackend($fake) {
    if ($null -eq $fake) { return }
    try { New-Item -ItemType File -Force -Path "$($fake.State).stop" | Out-Null } catch { }
    try { Wait-Process -Id $fake.Process.Id -Timeout 8 -ErrorAction SilentlyContinue } catch { }
    try { if (-not $fake.Process.HasExited) { Stop-Process -Id $fake.Process.Id -Force } } catch { }
}

function New-Sentinel {
    # 自有哨兵：无业务进程，只睡；失败路径跑完后必须仍存活
    $script = Join-Path $FixtureRoot 'sentinel.py'
    if (-not (Test-Path -LiteralPath $script)) {
        [System.IO.File]::WriteAllText($script, "import time`ntime.sleep(120)`n", (New-Object System.Text.UTF8Encoding($false)))
    }
    $p = Start-Process -FilePath 'python' -ArgumentList @($script) -PassThru -WindowStyle Hidden
    $live = Get-Process -Id $p.Id -ErrorAction SilentlyContinue
    return [pscustomobject]@{ Pid = $p.Id; Path = $live.Path; StartTime = $live.StartTime }
}

function Test-SentinelAlive($sentinel) {
    $p = Get-Process -Id $sentinel.Pid -ErrorAction SilentlyContinue
    return ($null -ne $p)
}

function Stop-Sentinel($sentinel) {
    if ($null -eq $sentinel) { return }
    try { Stop-Process -Id $sentinel.Pid -Force -ErrorAction SilentlyContinue } catch { }
}

function Run-Entry {
    param(
        [Parameter(Mandatory = $true)][string]$Script,
        [string[]]$Arguments = @(),
        [hashtable]$Environment = @{},
        [int]$TimeoutSec = 180
    )
    $tag = [guid]::NewGuid().ToString('N').Substring(0, 8)
    $out = Join-Path $OutputRoot "run-$tag.out.log"
    $err = Join-Path $OutputRoot "run-$tag.err.log"
    $saved = @{}
    foreach ($k in $Environment.Keys) {
        $saved[$k] = [System.Environment]::GetEnvironmentVariable($k, 'Process')
        [System.Environment]::SetEnvironmentVariable($k, [string]$Environment[$k], 'Process')
    }
    try {
        $p = Start-Process -FilePath $psExe -ArgumentList (@('-NoProfile', '-File', $Script) + $Arguments) -PassThru -WindowStyle Hidden `
            -RedirectStandardOutput $out -RedirectStandardError $err
        $exited = $p.WaitForExit($TimeoutSec * 1000)
        if (-not $exited) { try { Stop-Process -Id $p.Id -Force } catch { } }
        return [pscustomobject]@{
            ExitCode = $(if ($exited) { $p.ExitCode } else { -1 })
            StdOut   = $(if (Test-Path $out) { Get-Content -Raw -LiteralPath $out } else { '' })
            StdErr   = $(if (Test-Path $err) { Get-Content -Raw -LiteralPath $err } else { '' })
            OutFile  = $out
            ErrFile  = $err
            TimedOut = (-not $exited)
        }
    } finally {
        # 注意：SetEnvironmentVariable($k, $null) 只会置空、不会删键（PowerShell 把 $null 绑成空串），
        # 所以原本不存在的键必须走 Remove-Item，否则「还原」会留下 len0 的残留变量。
        foreach ($k in $saved.Keys) {
            if ($null -eq $saved[$k]) { Remove-Item -LiteralPath "Env:$k" -ErrorAction SilentlyContinue }
            else { [System.Environment]::SetEnvironmentVariable($k, [string]$saved[$k], 'Process') }
        }
    }
}

function Get-Counter {
    param([string]$Dir, [string]$Name)
    $f = Join-Path $Dir $Name
    if (-not (Test-Path -LiteralPath $f)) { return 0 }
    return @(Get-Content -LiteralPath $f).Count
}

# ─────────────────────────────── U 组 ───────────────────────────────
$GOOD = 'obs_' + ('a1b2c3d4e5f6' * 4)      # 52
$GOOD64 = '0123456789abcdef' * 4            # 64
$ALT = 'obs_' + ('f6e5d4c3b2a1' * 4)

# 诊断用（不是判据）：每组开头打印四个分发变量的「存在性 + 长度」，
# 用来在用例把变量留在进程里时能一眼定位到是哪一组漏的。值本身绝不打印。
function Write-EnvProbe([string]$Label) {
    $parts = foreach ($n in @('OBS_INGEST_TOKEN', 'OBS_E2E_INGEST_TOKEN', 'BANK_OBS_INGEST_TOKEN', 'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN')) {
        "$n=" + (Get-EnvState $n)
    }
    Write-Host ("[ENVPROBE] {0} {1}" -f $Label, ($parts -join ' ')) -ForegroundColor DarkGray
}

# 环境变量的「状态指纹」：区分「不存在」与「存在但为空」——这两者用 "$null" -eq "" 比不出来，
# 而「还原成空串 vs 真删掉」正是本组要判的东西。值本身不打印，只给前 12 位 sha256。
# 注意形参不能写 [string]：PowerShell 会把 $null 绑成空串，'<absent>' 就永远判不出来。
function Get-EnvStateOf($Value) {
    if ($null -eq $Value) { return '<absent>' }
    if ([string]$Value -eq '') { return '<empty>' }
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { $bytes = $sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes([string]$Value)) }
    finally { $sha.Dispose() }
    return 'sha256:' + (([System.BitConverter]::ToString($bytes) -replace '-', '').Substring(0, 12).ToLowerInvariant())
}
function Get-EnvState([string]$Name) {
    return (Get-EnvStateOf ([System.Environment]::GetEnvironmentVariable($Name, 'Process')))
}

Write-Host '== U 组：读取、值规则、初始化 ==' -ForegroundColor Cyan
Write-EnvProbe 'before-U'

Invoke-Case -Id 'TOK-U01' -Expected 'obs_ 形态返回值精确相等、文件不变、无正文输出' -Body {
    $cr = New-CaseRoot 'TOK-U01'
    $root = New-FixtureRepo -CaseRoot $cr -TokenValue $GOOD
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    $before = @{ sha = (Get-Sha256 $file); mtime = (Get-Item $file).LastWriteTimeUtc }
    $t = Resolve-IngestToken -RepoRoot $root
    Assert-Equal $GOOD $t '返回值'
    Assert-Equal $before.sha (Get-Sha256 $file) '文件 hash 不变'
    Assert-Equal $before.mtime (Get-Item $file).LastWriteTimeUtc 'mtime 不变'
    # 正文不外泄：子进程只打印长度
    $probe = Join-Path $cr 'probe.ps1'
    [System.IO.File]::WriteAllText($probe, ". '$RepoRoot/scripts/observability/Resolve-IngestToken.ps1'`n`$t = Resolve-IngestToken -RepoRoot '$root'`nWrite-Output `"LEN=`$(`$t.Length)`"`n", (New-Object System.Text.UTF8Encoding($false)))
    $r = Run-Entry -Script $probe
    Assert-True (-not $r.StdOut.Contains($GOOD)) 'stdout 不得出现令牌正文'
    Assert-True ($r.StdOut -match 'LEN=52') "stdout 应只有长度"
    return @($file)
}

Invoke-Case -Id 'TOK-U02' -Expected '64 位十六进制可读，不要求 obs_ 前缀' -Body {
    $cr = New-CaseRoot 'TOK-U02'
    $root = New-FixtureRepo -CaseRoot $cr -TokenValue $GOOD64
    Assert-Equal $GOOD64 (Resolve-IngestToken -RepoRoot $root) '64hex 读取'
    return @()
}

Invoke-Case -Id 'TOK-U03' -Expected '四个分发变量都设错时文件仍胜出，告警不含正文' -Body {
    $cr = New-CaseRoot 'TOK-U03'
    $root = New-FixtureRepo -CaseRoot $cr -TokenValue $GOOD
    $probe = Join-Path $cr 'probe.ps1'
    $body = @"
. '$RepoRoot/scripts/observability/Resolve-IngestToken.ps1'
`$t = Resolve-IngestToken -RepoRoot '$root' 3>&1 | Out-String
`$val = Resolve-IngestToken -RepoRoot '$root'
Write-Output "VAL=`$val"
Write-Output "WARN=`$t"
"@
    [System.IO.File]::WriteAllText($probe, $body, (New-Object System.Text.UTF8Encoding($false)))
    $bad = 'DIFFERENT-' + ('z' * 40)
    $envs = @{
        OBS_INGEST_TOKEN = $bad; OBS_E2E_INGEST_TOKEN = $bad
        BANK_OBS_INGEST_TOKEN = $bad; OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN = $bad
    }
    $r = Run-Entry -Script $probe -Environment $envs
    Assert-True ($r.StdOut.Contains("VAL=$GOOD")) '文件值胜出'
    Assert-True (-not $r.StdOut.Contains($bad)) '告警不得回显环境值'
    Assert-True ($r.StdOut -match 'INGEST-TOKEN') '应出现不一致告警'
    # 大小写不同也必须识为不同
    $r2 = Run-Entry -Script $probe -Environment @{ OBS_INGEST_TOKEN = $GOOD.ToUpperInvariant() }
    Assert-True ($r2.StdOut -match 'INGEST-TOKEN') '大小写差异必须识别为不一致'
    return @($probe)
}

Invoke-Case -Id 'TOK-U04' -Expected 'canonical 缺失时 MISSING，不回退旧文件/环境' -Body {
    $cr = New-CaseRoot 'TOK-U04'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    Remove-Item -LiteralPath (Join-Path $root 'observability/backend/data/obs-ingest-token.txt') -Force -ErrorAction SilentlyContinue
    Set-Content -LiteralPath (Join-Path $root 'observability/backend/data/ingest.local.txt') -Value $ALT -Encoding ascii
    $env:OBS_INGEST_TOKEN = $ALT
    try { $msg = Assert-Code 'INGEST_TOKEN_MISSING' { Resolve-IngestToken -RepoRoot $root } '缺文件' }
    finally { Remove-Item Env:OBS_INGEST_TOKEN -ErrorAction SilentlyContinue }
    return @()
}

Invoke-Case -Id 'TOK-U05' -Expected '零字节文件 → INGEST_TOKEN_EMPTY（不是 null.Trim）' -Body {
    $cr = New-CaseRoot 'TOK-U05'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    [System.IO.File]::WriteAllBytes((Join-Path $root 'observability/backend/data/obs-ingest-token.txt'), @())
    $msg = Assert-Code 'INGEST_TOKEN_EMPTY' { Resolve-IngestToken -RepoRoot $root } '零字节'
    Assert-True (-not $msg.Contains('Trim')) '不得是 null.Trim 类异常'
    return @()
}

Invoke-Case -Id 'TOK-U06' -Expected '仅空白（空格/TAB/换行组合）均 EMPTY，且不生成新值' -Body {
    $cr = New-CaseRoot 'TOK-U06'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    foreach ($content in @('   ', "`t", "`r`n", " `r`n`t ")) {
        [System.IO.File]::WriteAllText($file, $content, (New-Object System.Text.UTF8Encoding($false)))
        $null = Assert-Code 'INGEST_TOKEN_EMPTY' { Resolve-IngestToken -RepoRoot $root } "空白内容 '$content'"
        Assert-Equal $content ([System.IO.File]::ReadAllText($file)) '文件未被改写'
    }
    return @()
}

Invoke-Case -Id 'TOK-U07' -Expected '值中插入 LF/CRLF 第二行 → INVALID（不是只取末行）' -Body {
    $cr = New-CaseRoot 'TOK-U07'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    foreach ($content in @(('e' * 40) + "`n" + ('f' * 40), ('e' * 40) + "`r`n" + ('f' * 40))) {
        [System.IO.File]::WriteAllText($file, $content, (New-Object System.Text.UTF8Encoding($false)))
        $null = Assert-Code 'INGEST_TOKEN_INVALID' { Resolve-IngestToken -RepoRoot $root } '多行值'
    }
    return @()
}

Invoke-Case -Id 'TOK-U08' -Expected '内部空格/TAB/NUL/DEL/非 ASCII → INVALID 且不回显输入' -Body {
    $cr = New-CaseRoot 'TOK-U08'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    $secret = 'S3CRETMARK' + ('q' * 30)
    $cases = @(
        ($secret + ' ' + ('b' * 10)), ($secret + "`t" + ('b' * 10)),
        ($secret + [char]0 + ('b' * 10)), ($secret + [char]127 + ('b' * 10)),
        ($secret + '中' + ('b' * 10))
    )
    foreach ($content in $cases) {
        [System.IO.File]::WriteAllText($file, $content, (New-Object System.Text.UTF8Encoding($false)))
        $msg = Assert-Code 'INGEST_TOKEN_INVALID' { Resolve-IngestToken -RepoRoot $root } '非法字符'
        Assert-True (-not $msg.Contains('S3CRETMARK')) '错误输出不得回显原输入'
    }
    return @()
}

Invoke-Case -Id 'TOK-U09' -Expected '31/513 与超 4096 字节 INVALID；32/512 可读' -Body {
    $cr = New-CaseRoot 'TOK-U09'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    foreach ($n in @(31, 513)) {
        [System.IO.File]::WriteAllText($file, ('a' * $n), (New-Object System.Text.UTF8Encoding($false)))
        $null = Assert-Code 'INGEST_TOKEN_INVALID' { Resolve-IngestToken -RepoRoot $root } "长度 $n"
    }
    foreach ($n in @(32, 512)) {
        [System.IO.File]::WriteAllText($file, ('a' * $n), (New-Object System.Text.UTF8Encoding($false)))
        Assert-Equal ('a' * $n) (Resolve-IngestToken -RepoRoot $root) "长度 $n 应可读"
    }
    [System.IO.File]::WriteAllText($file, ('a' * 4097), (New-Object System.Text.UTF8Encoding($false)))
    $null = Assert-Code 'INGEST_TOKEN_INVALID' { Resolve-IngestToken -RepoRoot $root } '超 4096 字节'
    return @()
}

Invoke-Case -Id 'TOK-U10' -Expected 'BOM/首尾空白/末尾 CRLF 归一；内部空白仍拒绝' -Body {
    $cr = New-CaseRoot 'TOK-U10'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    $bytes = [System.Collections.Generic.List[byte]]::new()
    $bytes.AddRange([byte[]](0xEF, 0xBB, 0xBF))
    $bytes.AddRange([System.Text.Encoding]::ASCII.GetBytes("  $GOOD  `r`n"))
    [System.IO.File]::WriteAllBytes($file, $bytes.ToArray())
    Assert-Equal $GOOD (Resolve-IngestToken -RepoRoot $root) 'BOM+空白归一'
    [System.IO.File]::WriteAllText($file, ('a' * 20) + ' ' + ('b' * 20), (New-Object System.Text.UTF8Encoding($false)))
    $null = Assert-Code 'INGEST_TOKEN_INVALID' { Resolve-IngestToken -RepoRoot $root } '内部空白仍需拒绝'
    return @()
}

Invoke-Case -Id 'TOK-U11' -Expected 'AllowMissing：只有缺失返回空；空/非法仍抛对应码' -Body {
    $cr = New-CaseRoot 'TOK-U11'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    Assert-True ($null -eq (Resolve-IngestToken -RepoRoot $root -AllowMissing)) '缺失应返回 $null'
    [System.IO.File]::WriteAllBytes($file, @())
    $null = Assert-Code 'INGEST_TOKEN_EMPTY' { Resolve-IngestToken -RepoRoot $root -AllowMissing } '空文件'
    [System.IO.File]::WriteAllText($file, ('a' * 20) + ' ' + ('b' * 20), (New-Object System.Text.UTF8Encoding($false)))
    $null = Assert-Code 'INGEST_TOKEN_INVALID' { Resolve-IngestToken -RepoRoot $root -AllowMissing } '非法文件'
    return @()
}

Invoke-Case -Id 'TOK-U12' -Expected '非法 UTF-8 字节 → ENCODING（不用替换字符继续）' -Body {
    $cr = New-CaseRoot 'TOK-U12'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    [System.IO.File]::WriteAllBytes($file, [byte[]](0xFF, 0xFE) + [System.Text.Encoding]::ASCII.GetBytes($GOOD))
    $null = Assert-Code 'INGEST_TOKEN_ENCODING' { Resolve-IngestToken -RepoRoot $root } '非法 UTF-8'
    return @()
}

Invoke-Case -Id 'TOK-U13' -Expected '缺失时初始化 → 64hex、文件完整、普通读取可读同值' -Body {
    $cr = New-CaseRoot 'TOK-U13'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    $t = Initialize-IngestToken -RepoRoot $root
    Assert-True ($t -match '^[0-9a-f]{64}$') '新值应是 64hex'
    $onDisk = Get-Content -Raw -LiteralPath $file
    Assert-Equal $t.Trim() $onDisk.Trim() '文件内容与返回值一致'
    Assert-Equal $t (Resolve-IngestToken -RepoRoot $root) '普通读取同值'
    # 普通读取不得调用初始化：不应留下锁/临时文件
    # 锁文件本体允许保留（存在 ≠ 被占用）；不允许留下半成品临时文件
    $leftover = @(Get-ChildItem -LiteralPath (Split-Path -Parent $file) -Filter '*.tmp' -Force)
    Assert-True ($leftover.Count -eq 0) '不应留下临时文件'
    return @($file)
}

Invoke-Case -Id 'TOK-U14' -Expected '已存在有效文件连续初始化两次：值/字节/hash/mtime 不变' -Body {
    $cr = New-CaseRoot 'TOK-U14'
    $root = New-FixtureRepo -CaseRoot $cr -TokenValue $GOOD
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    $sha0 = Get-Sha256 $file; $mt0 = (Get-Item $file).LastWriteTimeUtc
    $t1 = Initialize-IngestToken -RepoRoot $root
    $t2 = Initialize-IngestToken -RepoRoot $root
    Assert-Equal $GOOD $t1 '第一次初始化应复用'
    Assert-Equal $GOOD $t2 '第二次初始化应复用'
    Assert-Equal $sha0 (Get-Sha256 $file) 'hash 不变'
    Assert-Equal $mt0 (Get-Item $file).LastWriteTimeUtc 'mtime 不变'
    return @($file)
}

Invoke-Case -Id 'TOK-U15' -Expected '空/非法文件后初始化：EMPTY/INVALID，且不覆盖' -Body {
    $cr = New-CaseRoot 'TOK-U15'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    [System.IO.File]::WriteAllBytes($file, @())
    $null = Assert-Code 'INGEST_TOKEN_EMPTY' { Initialize-IngestToken -RepoRoot $root } '空文件初始化'
    Assert-Equal 0 ([System.IO.FileInfo]::new($file).Length) '空文件保持 0 字节（未被修复）'
    $bad = ('a' * 20) + ' ' + ('b' * 20)
    [System.IO.File]::WriteAllText($file, $bad, (New-Object System.Text.UTF8Encoding($false)))
    $null = Assert-Code 'INGEST_TOKEN_INVALID' { Initialize-IngestToken -RepoRoot $root } '非法文件初始化'
    Assert-Equal $bad ([System.IO.File]::ReadAllText($file)) '非法文件未被覆盖'
    return @()
}

Invoke-Case -Id 'TOK-U16' -Expected '两个真实子进程并发初始化：都成功且同值、无半写' -Body {
    $cr = New-CaseRoot 'TOK-U16'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    $evid = @()
    foreach ($round in @(@(0, 150), @(60, 60))) {
        Remove-Item -LiteralPath $file -Force -ErrorAction SilentlyContinue
        $barrier = Join-Path $cr "barrier-$($round[0])-$($round[1])"
        $resA = Join-Path $cr 'resA.json'; $resB = Join-Path $cr 'resB.json'
        $pa = Start-Process -FilePath $psExe -ArgumentList @('-NoProfile', '-File', (Join-Path $fxDir 'fake-child-init.ps1'), '-RepoRoot', $root, '-BarrierFile', $barrier, '-PreDelayMs', $round[0], '-ResultFile', $resA) -PassThru -WindowStyle Hidden
        $pb = Start-Process -FilePath $psExe -ArgumentList @('-NoProfile', '-File', (Join-Path $fxDir 'fake-child-init.ps1'), '-RepoRoot', $root, '-BarrierFile', $barrier, '-PreDelayMs', $round[1], '-ResultFile', $resB) -PassThru -WindowStyle Hidden
        Start-Sleep -Milliseconds 300
        New-Item -ItemType File -Force -Path $barrier | Out-Null
        $null = $pa.WaitForExit(60000); $null = $pb.WaitForExit(60000)
        $a = Get-Content -Raw -LiteralPath $resA | ConvertFrom-Json
        $b = Get-Content -Raw -LiteralPath $resB | ConvertFrom-Json
        Assert-True ($a.ok -and $b.ok) "两方都应成功（A=$($a.code) B=$($b.code)）"
        Assert-Equal $a.sha256 $b.sha256 '两方必须得到同一值'
        $onDisk = (Get-Content -Raw -LiteralPath $file).Trim()
        Assert-True ($onDisk -match '^[0-9a-f]{64}$') '目标文件必须完整（64hex）'
        $evid += @($resA, $resB)
    }
    $leftover = @(Get-ChildItem -LiteralPath (Split-Path -Parent $file) -Filter '*.tmp' -Force)
    Assert-True ($leftover.Count -eq 0) '不得留下半成品临时文件'
    return $evid
}

Invoke-Case -Id 'TOK-U17' -Expected '创建/写/重命名失败 → IO 分类，不留半成品' -Body {
    $cr = New-CaseRoot 'TOK-U17'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $dataDir = Join-Path $root 'observability/backend/data'
    # (a) 数据目录被普通文件占位 ⇒ CreateDirectory 失败
    Remove-Item -LiteralPath $dataDir -Recurse -Force
    Set-Content -LiteralPath $dataDir -Value 'not-a-dir' -Encoding ascii
    $null = Assert-Code 'INGEST_TOKEN_IO' { Initialize-IngestToken -RepoRoot $root } '目录被文件占位'
    # (b) 锁文件位置是一个目录 ⇒ 打开锁失败（非竞争）
    $cr2 = New-CaseRoot 'TOK-U17b'
    $root2 = New-FixtureRepo -CaseRoot $cr2 -TokenFile
    $dir2 = Join-Path $root2 'observability/backend/data'
    New-Item -ItemType Directory -Force -Path (Join-Path $dir2 '.ingest-token.init.lock') | Out-Null
    $null = Assert-Code 'INGEST_TOKEN_IO' { Initialize-IngestToken -RepoRoot $root2 } '锁路径被目录占位'
    $leftover = @(Get-ChildItem -LiteralPath $dir2 -Filter '*.tmp' -Force)
    Assert-True ($leftover.Count -eq 0) '失败不得留下临时文件'
    return @()
}

Invoke-Case -Id 'TOK-U18' -Expected '锁被占 7s：超时有界退出；释放后可恢复；不删他人锁' -Body {
    $cr = New-CaseRoot 'TOK-U18'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $dir = Join-Path $root 'observability/backend/data'
    $lockPath = Join-Path $dir '.ingest-token.init.lock'
    $stateFile = Join-Path $cr 'lock.state'
    $holder = Start-Process -FilePath $psExe -ArgumentList @('-NoProfile', '-File', (Join-Path $fxDir 'fake-lock-holder.ps1'), '-LockPath', $lockPath, '-StateFile', $stateFile, '-HoldMs', '7000') -PassThru -WindowStyle Hidden
    $deadline = (Get-Date).AddSeconds(15)
    while (-not (Test-Path $stateFile) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 100 }
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $null = Assert-Code 'INGEST_TOKEN_LOCK_TIMEOUT' { Initialize-IngestToken -RepoRoot $root -LockTimeoutSeconds 2 } '锁超时'
    $sw.Stop()
    Assert-True ($sw.Elapsed.TotalSeconds -lt 5) "超时必须有界（实际 $([int]$sw.Elapsed.TotalSeconds)s）"
    Assert-True (Test-Path $lockPath) '不得删除他人的锁文件'
    $null = $holder.WaitForExit(30000)
    $t = Initialize-IngestToken -RepoRoot $root -LockTimeoutSeconds 5
    Assert-True ($t -match '^[0-9a-f]{64}$') '释放后应可恢复初始化'
    return @($stateFile)
}

Invoke-Case -Id 'TOK-U19' -Expected 'CLI 只输出创建/复用与长度，argv/stdout 无令牌正文' -Body {
    $cr = New-CaseRoot 'TOK-U19'
    # CLI 副本放进 fixture（否则它按 $PSScriptRoot 推导真实仓库根，会碰真实共享目录）
    $root = New-FixtureRepo -CaseRoot $cr
    Copy-Item -LiteralPath (Join-Path $RepoRoot 'scripts/observability/initialize-ingest-token.ps1') -Destination (Join-Path $root 'scripts/observability/initialize-ingest-token.ps1')
    $runRoot = Join-Path $root 'tmp/test/u19'
    New-Item -ItemType Directory -Force -Path $runRoot | Out-Null
    $cli = Join-Path $root 'scripts/observability/initialize-ingest-token.ps1'
    $r = Run-Entry -Script $cli -Arguments @('-CredentialMode', 'Owned', '-OwnedRunRoot', $runRoot)
    Assert-Equal 0 $r.ExitCode '初始化应成功'
    $combined = $r.StdOut + $r.StdErr
    Assert-True ($combined -match 'result=created') '应报告创建'
    Assert-True ($combined -match 'len=\d+') '应打印长度'
    Assert-True (-not ($combined -match '[0-9a-f]{64}')) '不得输出 64hex 正文'
    Assert-True (-not ($combined -match 'obs_')) '不得输出 obs_ 形态正文'
    $token = Get-Content -Raw -LiteralPath (Join-Path $runRoot 'credentials/ingest-token.txt')
    Assert-True (-not $combined.Contains($token.Trim())) 'stdout/stderr 不得包含实际令牌'
    # 第二次必须报「复用」
    $r2 = Run-Entry -Script $cli -Arguments @('-CredentialMode', 'Owned', '-OwnedRunRoot', $runRoot)
    Assert-Equal 0 $r2.ExitCode '复用应成功'
    Assert-True (($r2.StdOut + $r2.StdErr) -match 'result=reused') '第二次应报告复用'
    return @($r.OutFile, $r.ErrFile)
}

Invoke-Case -Id 'TOK-U20' -Expected 'PS/Python 同一向量同结果；导入无副作用；Shared 禁换源/Owned 禁越界' -Body {
    $cr = New-CaseRoot 'TOK-U20'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    $doc = Get-Content -Raw -LiteralPath $vectorsFile | ConvertFrom-Json
    $checked = 0
    foreach ($v in $doc.vectors) {
        $path = $file
        if ($v.PSObject.Properties.Name -contains 'hex') {
            $hex = [string]$v.hex
            if ($hex.Length -eq 0) {
                [System.IO.File]::WriteAllBytes($path, [byte[]]@())
            } else {
                $bytes = New-Object byte[] ($hex.Length / 2)
                for ($i = 0; $i -lt $bytes.Length; $i++) { $bytes[$i] = [Convert]::ToByte($hex.Substring($i * 2, 2), 16) }
                [System.IO.File]::WriteAllBytes($path, $bytes)
            }
        } elseif ($v.PSObject.Properties.Name -contains 'text') {
            [System.IO.File]::WriteAllText($path, [string]$v.text, (New-Object System.Text.UTF8Encoding($false)))
        } else { continue }
        if ($v.expect -eq 'ok') {
            Assert-Equal $v.expectValue (Resolve-IngestToken -RepoRoot $root) "向量 $($v.id)"
        } else {
            $null = Assert-Code $v.expect { Resolve-IngestToken -RepoRoot $root } "向量 $($v.id)"
        }
        $checked++
    }
    Assert-True ($checked -ge 20) "至少校验 20 个向量（实际 $checked）"
    # Shared 禁任意换源
    $other = Join-Path $cr 'other.txt'
    [System.IO.File]::WriteAllText($other, $GOOD, (New-Object System.Text.UTF8Encoding($false)))
    [System.IO.File]::WriteAllText($file, $GOOD, (New-Object System.Text.UTF8Encoding($false)))
    $null = Assert-Code 'INGEST_TOKEN_INVALID' { Resolve-IngestToken -RepoRoot $root -CredentialMode Owned -OwnedRunRoot $other } 'OwnedRunRoot 越界'
    # Python 侧同向量由 test_ingest_token_support.py 的 TestSharedVectors 覆盖（runner 的 U20 子检查）
    return @($vectorsFile)
}

# ─────────────────────────────── S 组 ───────────────────────────────
Write-Host '== S 组：启动前检查与调用顺序 ==' -ForegroundColor Cyan
Write-EnvProbe 'before-S'


function New-RestartFixture {
    param([string]$CaseRoot, [string]$TokenValue, [switch]$NoToken)
    $root = New-FixtureRepo -CaseRoot $CaseRoot -WithEntries -WithFakeStopStart -TokenFile
    $rec = Join-Path $CaseRoot 'rec'
    New-Item -ItemType Directory -Force -Path $rec | Out-Null
    $entry = Join-Path $root 'observability/scripts/restart-observability-stack.ps1'
    $tokenFile = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    [System.IO.File]::WriteAllText($tokenFile, $(if ($NoToken) { '' } else { $TokenValue }), (New-Object System.Text.UTF8Encoding($false)))
    if ($NoToken) { Remove-Item -LiteralPath $tokenFile -Force }
    return [pscustomobject]@{ Root = $root; Rec = $rec; Entry = $entry; EntrySha = (Get-Sha256 $entry); TokenFile = $tokenFile }
}

Invoke-Case -Id 'TOK-S01' -Expected '标准 start 缺文件：失败且不 launch/不写状态，哨兵存活' -Body {
    $cr = New-CaseRoot 'TOK-S01'
    $root = New-FixtureRepo -CaseRoot $cr -WithEntries
    $entry = Join-Path $root 'observability/scripts/start-observability-stack.ps1'
    $sentinel = New-Sentinel
    try {
        $r = Run-Entry -Script $entry -Arguments @('-Component', 'backend', '-BackendUri', "http://127.0.0.1:$(Get-FreePort)")
        Assert-True ($r.ExitCode -ne 0) "应失败（实际退出码 $($r.ExitCode)）"
        Assert-True (-not (Test-Path (Join-Path $root 'observability/.run/stack-logs/stack-pids.json'))) '不得写 PID 状态'
        Assert-True (Test-SentinelAlive $sentinel) '哨兵必须存活'
        Assert-True ($r.StdOut -match 'INGEST_TOKEN_MISSING|启动前检查失败') '应给出安全错误'
    } finally { Stop-Sentinel $sentinel }
    return @($r.OutFile, $r.ErrFile)
}

Invoke-Case -Id 'TOK-S02' -Expected '标准外层 restart 缺文件：外层 stop 不得调用（RED 曾 stop=1）' -Body {
    $cr = New-CaseRoot 'TOK-S02'
    $f = New-RestartFixture -CaseRoot $cr -NoToken
    $sentinel = New-Sentinel
    try {
        $r = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec } -Arguments @('-BackendUri', "http://127.0.0.1:$(Get-FreePort)")
        Assert-True ($r.ExitCode -ne 0) "应失败（实际 $($r.ExitCode)）"
        Assert-Equal 0 (Get-Counter $f.Rec 'stop.count') '外层 stop 调用次数'
        Assert-Equal 0 (Get-Counter $f.Rec 'start.count') 'start 调用次数'
        Assert-True (Test-SentinelAlive $sentinel) '哨兵必须存活'
    } finally { Stop-Sentinel $sentinel }
    return @($f.Entry, $r.OutFile)
}

Invoke-Case -Id 'TOK-S03' -Expected '手工 restart 缺/空文件：失败且不覆盖 READY 指针、不生成账号' -Body {
    $cr = New-CaseRoot 'TOK-S03'
    $root = New-FixtureRepo -CaseRoot $cr -WithEntries -TokenFile
    Copy-Item -LiteralPath (Join-Path $RepoRoot 'scripts/observability/restart-jiuwen-manual-stack.ps1') -Destination (Join-Path $root 'scripts/observability/restart-jiuwen-manual-stack.ps1')
    $tok = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    [System.IO.File]::WriteAllText($tok, '', (New-Object System.Text.UTF8Encoding($false)))
    $task6 = Join-Path $root 'tmp/test/jiuwen-task6'
    New-Item -ItemType Directory -Force -Path $task6 | Out-Null
    $pointer = Join-Path $task6 'manual-current.json'
    Set-Content -LiteralPath $pointer -Value '{"phase":"READY","processes":[]}' -Encoding utf8
    $sha0 = Get-Sha256 $pointer
    $sentinel = New-Sentinel
    try {
        $entry = Join-Path $root 'scripts/observability/restart-jiuwen-manual-stack.ps1'
        $r = Run-Entry -Script $entry -Arguments @('-Action', 'restart', '-StatePath', $pointer)
        Assert-True ($r.ExitCode -ne 0) "应失败（实际 $($r.ExitCode)）"
        Assert-Equal $sha0 (Get-Sha256 $pointer) 'READY 指针不得被改写'
        Assert-True (-not (Test-Path (Join-Path $root 'tmp/test/jiuwen-manual-durable/accounts.local.txt'))) '不得生成账号'
        Assert-True (Test-SentinelAlive $sentinel) '哨兵必须存活'
    } finally { Stop-Sentinel $sentinel }
    return @($r.OutFile)
}

Invoke-Case -Id 'TOK-S04' -Expected '手工 stop/status 缺文件：不因令牌缺失拒绝用户动作' -Body {
    $cr = New-CaseRoot 'TOK-S04'
    $root = New-FixtureRepo -CaseRoot $cr -WithEntries -TokenFile
    Copy-Item -LiteralPath (Join-Path $RepoRoot 'scripts/observability/restart-jiuwen-manual-stack.ps1') -Destination (Join-Path $root 'scripts/observability/restart-jiuwen-manual-stack.ps1')
    $task6 = Join-Path $root 'tmp/test/jiuwen-task6'; New-Item -ItemType Directory -Force -Path $task6 | Out-Null
    $pointer = Join-Path $task6 'manual-current.json'
    Set-Content -LiteralPath $pointer -Value '{"phase":"READY","processes":[]}' -Encoding utf8
    $entry = Join-Path $root 'scripts/observability/restart-jiuwen-manual-stack.ps1'
    $rs = Run-Entry -Script $entry -Arguments @('-Action', 'status')
    $rt = Run-Entry -Script $entry -Arguments @('-Action', 'stop')
    $joined = $rs.StdOut + $rs.StdErr + $rt.StdOut + $rt.StdErr
    Assert-True (-not ($joined -match 'INGEST_TOKEN')) '不得出现令牌缺失错误'
    Assert-True ($rt.ExitCode -eq 0) "stop 应正常结束（实际 $($rt.ExitCode)）"
    return @($rs.OutFile, $rt.OutFile)
}

Invoke-Case -Id 'TOK-S05' -Expected '目标接受 A、文件为 B：REJECTED，stop/start 均 0，文件不被改写' -Body {
    $cr = New-CaseRoot 'TOK-S05'
    $port = Get-FreePort
    # 后端只接受 GOOD；文件放 ALT（B）⇒ 探活必须 401
    $fake = Start-FakeBackendWithToken -CaseRoot $cr -Port $port -Mode 'accept' -ExpectedToken $GOOD
    try {
        $f = New-RestartFixture -CaseRoot $cr -TokenValue $ALT
        $idFile = Join-Path $f.Root 'observability/.run/stack-logs/stack-identities.json'
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $idFile) | Out-Null
        $live = Get-Process -Id $fake.Process.Id
        (@{ processes = @(@{ role = 'backend'; pid = $live.Id; path = $live.Path; startUtc = $live.StartTime.ToUniversalTime().ToString('o') }) } | ConvertTo-Json -Depth 5) | Set-Content -LiteralPath $idFile -Encoding utf8
        $sha0 = Get-Sha256 $f.TokenFile
        $r = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec } -Arguments @('-BackendUri', "http://127.0.0.1:$port")
        Assert-True ($r.ExitCode -ne 0) "应失败（实际 $($r.ExitCode)）"
        Assert-Equal 0 (Get-Counter $f.Rec 'stop.count') 'stop 调用次数'
        Assert-Equal 0 (Get-Counter $f.Rec 'start.count') 'start 调用次数'
        Assert-Equal $sha0 (Get-Sha256 $f.TokenFile) '文件 B 不得被改成 A'
        Assert-True (($r.StdOut + $r.StdErr) -match 'CREDENTIAL_REJECTED') '应归为凭据拒绝'
    } finally { Stop-FakeBackend $fake }
    return @($r.OutFile)
}

Invoke-Case -Id 'TOK-S06' -Expected '目标接受 A、文件 A、旧环境 B：探活通过后才 stop/start，子进程获 A' -Body {
    $cr = New-CaseRoot 'TOK-S06'
    $port = Get-FreePort
    $fake = Start-FakeBackendWithToken -CaseRoot $cr -Port $port -Mode 'accept' -ExpectedToken $GOOD
    try {
        $f = New-RestartFixture -CaseRoot $cr -TokenValue $GOOD
        $idFile = Join-Path $f.Root 'observability/.run/stack-logs/stack-identities.json'
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $idFile) | Out-Null
        $live = Get-Process -Id $fake.Process.Id
        (@{ processes = @(@{ role = 'backend'; pid = $live.Id; path = $live.Path; startUtc = $live.StartTime.ToUniversalTime().ToString('o') }) } | ConvertTo-Json -Depth 5) | Set-Content -LiteralPath $idFile -Encoding utf8
        $envOld = 'obs_' + ('deadbeef' * 7)
        $missingExe = Join-Path $f.Root 'missing-prometheus.exe'
        $missing = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec; OBS_PROMETHEUS_EXE = $missingExe } -Arguments @('-BackendUri', "http://127.0.0.1:$port")
        Assert-Equal 2 $missing.ExitCode 'Prometheus 缺失应在重启前拒绝'
        Assert-True ($missing.StdOut -match 'OBS_PROMETHEUS_EXE') '应指出缺失的可执行文件配置'
        Assert-Equal 0 (Get-Counter $f.Rec 'stop.count') 'Prometheus 缺失时不得 stop'
        Assert-Equal 0 (Get-Counter $f.Rec 'start.count') 'Prometheus 缺失时不得 start'
        $r = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec; OBS_INGEST_TOKEN = $envOld } -Arguments @('-BackendUri', "http://127.0.0.1:$port")
        Assert-Equal 0 $r.ExitCode '应成功'
        Assert-Equal 1 (Get-Counter $f.Rec 'stop.count') 'stop 应调用一次'
        Assert-Equal 1 (Get-Counter $f.Rec 'start.count') 'start 应调用一次'
        $calls = Get-Content -LiteralPath (Join-Path $f.Rec 'calls.jsonl') | ForEach-Object { $_ | ConvertFrom-Json }
        $startCall = $calls | Where-Object { $_.call -eq 'start' } | Select-Object -First 1
        $expectSha = (& { $sha = [System.Security.Cryptography.SHA256]::Create(); try { ([System.BitConverter]::ToString($sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($GOOD))) -replace '-', '').ToLowerInvariant() } finally { $sha.Dispose() } })
        foreach ($name in @('OBS_INGEST_TOKEN', 'OBS_E2E_INGEST_TOKEN', 'BANK_OBS_INGEST_TOKEN', 'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN')) {
            Assert-Equal $expectSha $startCall.env.$name.sha256 "子进程 $name 应为文件值"
        }
    } finally { Stop-FakeBackend $fake }
    return @($f.Entry, $r.OutFile)
}

Invoke-Case -Id 'TOK-S07' -Expected '未知监听：身份核验先拒绝，不发带 token 请求，不 stop' -Body {
    $cr = New-CaseRoot 'TOK-S07'
    $port = Get-FreePort
    $fake = Start-FakeBackend -CaseRoot $cr -Port $port -Mode 'accept'
    try {
        $f = New-RestartFixture -CaseRoot $cr -TokenValue $GOOD
        $r = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec } -Arguments @('-BackendUri', "http://127.0.0.1:$port")
        Assert-True ($r.ExitCode -ne 0) '应拒绝'
        Assert-Equal 0 (Get-Counter $f.Rec 'stop.count') '不得 stop'
        # 端口探活本身会建立 TCP 连接（空请求、无 Authorization）；判据是「没有带 token 的请求」
        if (Test-Path -LiteralPath $fake.Record) {
            $records = @(Get-Content -Raw -LiteralPath $fake.Record | ConvertFrom-Json)
            $withAuth = @($records | Where-Object { $_.hasAuth })
            Assert-True ($withAuth.Count -eq 0) '不得向未知目标发送带 token 请求'
        }
        Assert-True (($r.StdOut + $r.StdErr) -match 'TARGET_INVALID') '应归为目标无效'
    } finally { Stop-FakeBackend $fake }
    return @($r.OutFile)
}

Invoke-Case -Id 'TOK-S08' -Expected '超时/5xx → TARGET_UNVERIFIED，不轮换不自动重启' -Body {
    $cr = New-CaseRoot 'TOK-S08'
    $evid = @()
    foreach ($mode in @('slow5000', 'status500')) {
        $port = Get-FreePort
        $fake = Start-FakeBackend -CaseRoot $cr -Port $port -Mode $mode
        try {
            $f = New-RestartFixture -CaseRoot (Join-Path $cr $mode) -TokenValue $GOOD
            $idFile = Join-Path $f.Root 'observability/.run/stack-logs/stack-identities.json'
            New-Item -ItemType Directory -Force -Path (Split-Path -Parent $idFile) | Out-Null
            $live = Get-Process -Id $fake.Process.Id
            (@{ processes = @(@{ role = 'backend'; pid = $live.Id; path = $live.Path; startUtc = $live.StartTime.ToUniversalTime().ToString('o') }) } | ConvertTo-Json -Depth 5) | Set-Content -LiteralPath $idFile -Encoding utf8
            $r = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec } -Arguments @('-BackendUri', "http://127.0.0.1:$port")
            Assert-True ($r.ExitCode -ne 0) "$mode 应失败"
            Assert-Equal 0 (Get-Counter $f.Rec 'stop.count') "$mode 不得 stop"
            Assert-True (($r.StdOut + $r.StdErr) -match 'TARGET_UNVERIFIED') "$mode 应归为 UNVERIFIED"
            $evid += $r.OutFile
        } finally { Stop-FakeBackend $fake }
    }
    return $evid
}

Invoke-Case -Id 'TOK-S09' -Expected '302/HTML/code≠0/parsed≠0/缺字段/code=null → TARGET_INVALID，且不 stop' -Body {
    $cr = New-CaseRoot 'TOK-S09'
    $evid = @()
    foreach ($mode in @('redirect302', 'html200', 'code1', 'parsed1', 'missingdata', 'codenull')) {
        $port = Get-FreePort
        $fake = Start-FakeBackend -CaseRoot (Join-Path $cr $mode) -Port $port -Mode $mode
        try {
            $f = New-RestartFixture -CaseRoot (Join-Path $cr "$mode-repo") -TokenValue $GOOD
            $idFile = Join-Path $f.Root 'observability/.run/stack-logs/stack-identities.json'
            New-Item -ItemType Directory -Force -Path (Split-Path -Parent $idFile) | Out-Null
            $live = Get-Process -Id $fake.Process.Id
            (@{ processes = @(@{ role = 'backend'; pid = $live.Id; path = $live.Path; startUtc = $live.StartTime.ToUniversalTime().ToString('o') }) } | ConvertTo-Json -Depth 5) | Set-Content -LiteralPath $idFile -Encoding utf8
            $r = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec } -Arguments @('-BackendUri', "http://127.0.0.1:$port")
            Assert-True ($r.ExitCode -ne 0) "$mode 应失败"
            Assert-Equal 0 (Get-Counter $f.Rec 'stop.count') "$mode 不得 stop"
            Assert-True (($r.StdOut + $r.StdErr) -match 'TARGET_INVALID') "$mode 应为 INVALID（实际 $($r.StdOut)$($r.StdErr)）"
            $evid += $r.OutFile
        } finally { Stop-FakeBackend $fake }
    }
    return $evid
}

Invoke-Case -Id 'TOK-S10' -Expected '只拉发送器而后端未起：失败关闭，不启动 Collector' -Body {
    $cr = New-CaseRoot 'TOK-S10'
    $root = New-FixtureRepo -CaseRoot $cr -WithEntries -TokenValue $GOOD
    $entry = Join-Path $root 'observability/scripts/start-observability-stack.ps1'
    # Other demos may already own 13133. Use a free, isolated API/health pair.
    $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
    do {
        $offset = Get-Random -Minimum 22000 -Maximum 42000
        $port = 9090 + $offset
        $health = 13133 + $offset
    } while ($port -in $listeners -or $health -in $listeners)
    $r = Run-Entry -Script $entry -Environment @{OBS_STACK_PORT_OFFSET=$offset} -Arguments @('-Component', 'collector', '-BackendUri', "http://127.0.0.1:$port")
    Assert-True ($r.ExitCode -ne 0) '应失败关闭'
    Assert-True (($r.StdOut + $r.StdErr) -match 'TARGET_UNVERIFIED|启动前检查失败') '应给出无法验证目标'
    Assert-True (-not (Test-Path (Join-Path $root 'observability/.run/stack-logs/stack-pids.json'))) '不得写 PID 状态'
    $listening = Get-NetTCPConnection -State Listen -LocalPort $health -ErrorAction SilentlyContinue
    Assert-True (-not $listening) '不得启动 Collector'
    return @($r.OutFile)
}

Invoke-Case -Id 'TOK-S11' -Expected '快照持锁期间写入/替换被拒；Close 后释放' -Body {
    $cr = New-CaseRoot 'TOK-S11'
    $root = New-FixtureRepo -CaseRoot $cr -TokenValue $GOOD
    $file = Join-Path $root 'observability/backend/data/obs-ingest-token.txt'
    $snap = Open-IngestTokenSnapshot -RepoRoot $root
    try {
        $denied = $false
        try {
            $s = [System.IO.File]::Open($file, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Write, [System.IO.FileShare]::None)
            $s.Dispose()
        } catch { $denied = $true }
        Assert-True $denied '快照期间写入必须被拒'
        Assert-Equal $GOOD $snap.Value '快照值'
        Assert-True ($snap.FileSha256 -match '^[0-9a-f]{64}$') '快照应有 SHA256'
    } finally {
        Close-IngestTokenSnapshot -Snapshot $snap
    }
    $s2 = [System.IO.File]::Open($file, [System.IO.FileMode]::Open, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
    $s2.Dispose()
    return @($file)
}

Invoke-Case -Id 'TOK-S12' -Expected '四变量分发后父环境精确还原（含原本不存在的键）' -Body {
    $cr = New-CaseRoot 'TOK-S12'
    $names = @('OBS_INGEST_TOKEN', 'OBS_E2E_INGEST_TOKEN', 'BANK_OBS_INGEST_TOKEN', 'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN')
    $original = @{}
    $originalRaw = @{}
    foreach ($n in $names) { $originalRaw[$n] = [System.Environment]::GetEnvironmentVariable($n, 'Process'); $original[$n] = Get-EnvState $n }
    # 只保留一个原值，其余真正删除（不是置空）
    [System.Environment]::SetEnvironmentVariable('OBS_INGEST_TOKEN', 'old-env-value-' + ('x' * 20), 'Process')
    foreach ($n in $names[1..3]) { Remove-Item -LiteralPath "Env:$n" -ErrorAction SilentlyContinue }
    $snapshotBefore = @{}
    foreach ($n in $names) { $snapshotBefore[$n] = Get-EnvState $n }
    # 判据前提自证：3 个键必须真的是「不存在」，否则本用例又在比较两个空值
    foreach ($n in $names[1..3]) { Assert-Equal '<absent>' $snapshotBefore[$n] "前置：$n 应不存在" }
    try {
        $prev = Set-IngestTokenEnvironment -Token $GOOD
        foreach ($n in $names) { Assert-Equal (Get-EnvStateOf $GOOD) (Get-EnvState $n) "$n 应已分发" }
        Restore-IngestTokenEnvironment -Previous $prev
        foreach ($n in $names) { Assert-Equal $snapshotBefore[$n] (Get-EnvState $n) "$n 应精确还原" }
    } finally {
        # 连本用例自己造的 'old-env-value-...' 也要还原掉，否则又把测试值留在进程里
        foreach ($n in $names) {
            if ($null -eq $originalRaw[$n]) { Remove-Item -LiteralPath "Env:$n" -ErrorAction SilentlyContinue }
            else { [System.Environment]::SetEnvironmentVariable($n, [string]$originalRaw[$n], 'Process') }
        }
    }
    return @()
}

Invoke-Case -Id 'TOK-S13' -Expected 'profile/查询源/端口不因凭据整改漂移' -Body {
    $cr = New-CaseRoot 'TOK-S13'
    $port = Get-FreePort
    $fake = Start-FakeBackendWithToken -CaseRoot $cr -Port $port -Mode 'accept' -ExpectedToken $GOOD
    try {
        $f = New-RestartFixture -CaseRoot $cr -TokenValue $GOOD
        $idFile = Join-Path $f.Root 'observability/.run/stack-logs/stack-identities.json'
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $idFile) | Out-Null
        $live = Get-Process -Id $fake.Process.Id
        (@{ processes = @(@{ role = 'backend'; pid = $live.Id; path = $live.Path; startUtc = $live.StartTime.ToUniversalTime().ToString('o') }) } | ConvertTo-Json -Depth 5) | Set-Content -LiteralPath $idFile -Encoding utf8
        $r = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec } -Arguments @('-BackendUri', "http://127.0.0.1:$port", '-Profile', 'sql')
        Assert-Equal 0 $r.ExitCode '应成功'
        $calls = Get-Content -LiteralPath (Join-Path $f.Rec 'calls.jsonl') | ForEach-Object { $_ | ConvertFrom-Json }
        $startCall = $calls | Where-Object { $_.call -eq 'start' } | Select-Object -First 1
        Assert-Equal 'sql' $startCall.profile 'profile 应透传'
        Assert-Equal 'all' $startCall.component 'component 应透传 all'
    } finally { Stop-FakeBackend $fake }
    return @($f.Entry, $r.OutFile)
}

Invoke-Case -Id 'TOK-S14' -Expected '非回环/userinfo/query/fragment/context-path：网络与 stop 前拒绝' -Body {
    $cr = New-CaseRoot 'TOK-S14'
    $badUris = @(
        'http://10.1.2.3:9090',
        'http://user:pass@127.0.0.1:9090',
        'http://127.0.0.1:9090/?x=1',
        'http://127.0.0.1:9090/#frag',
        'http://127.0.0.1:9090/api'
    )
    $evid = @()
    $idx = 0
    foreach ($u in $badUris) {
        $idx++
        $f = New-RestartFixture -CaseRoot (Join-Path $cr "u$idx") -TokenValue $GOOD
        $r = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec } -Arguments @('-BackendUri', $u)
        Assert-True ($r.ExitCode -ne 0) "$u 应被拒绝"
        Assert-Equal 0 (Get-Counter $f.Rec 'stop.count') "$u 不得 stop"
        Assert-True (($r.StdOut + $r.StdErr) -match 'TARGET_INVALID') "$u 应为 TARGET_INVALID"
        $evid += $r.OutFile
    }
    return $evid
}

Invoke-Case -Id 'TOK-S15' -Expected 'Owned 越界（相邻前缀/根等值/junction/硬链接别名）全部失败关闭' -Body {
    $cr = New-CaseRoot 'TOK-S15'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    $tmpTest = Join-Path $root 'tmp/test'
    New-Item -ItemType Directory -Force -Path $tmpTest | Out-Null
    $null = Assert-Code 'INGEST_TOKEN_INVALID' { Get-IngestTokenPath -RepoRoot $root -CredentialMode Owned -OwnedRunRoot (Join-Path $root 'tmp/test-adjacent/x') } '相邻前缀'
    $null = Assert-Code 'INGEST_TOKEN_INVALID' { Get-IngestTokenPath -RepoRoot $root -CredentialMode Owned -OwnedRunRoot $tmpTest } '根等值'
    # 合法子目录通过
    $p = Get-IngestTokenPath -RepoRoot $root -CredentialMode Owned -OwnedRunRoot (Join-Path $tmpTest 'run-ok')
    Assert-True ($p.EndsWith('ingest-token.txt')) '合法子目录应通过'
    # 祖先 junction：根尚不存在但祖先是 junction
    $outside = Join-Path $root 'outside-creds'; New-Item -ItemType Directory -Force -Path $outside | Out-Null
    Set-Content -LiteralPath (Join-Path $outside 'ingest-token.txt') -Value $ALT -Encoding ascii
    $linkParent = Join-Path $tmpTest 'linkParent'
    $mk = cmd /c "mklink /J `"$linkParent`" `"$outside`"" 2>&1
    if (Test-Path -LiteralPath $linkParent) {
        $null = Assert-Code 'INGEST_TOKEN_INVALID' { Get-IngestTokenPath -RepoRoot $root -CredentialMode Owned -OwnedRunRoot (Join-Path $linkParent 'runC') } '祖先 junction'
        # credentials 目录本身是 junction
        $runA = Join-Path $tmpTest 'runA'; New-Item -ItemType Directory -Force -Path $runA | Out-Null
        $null = cmd /c "mklink /J `"$runA\credentials`" `"$outside`"" 2>&1
        $null = Assert-Code 'INGEST_TOKEN_INVALID' { Get-IngestTokenPath -RepoRoot $root -CredentialMode Owned -OwnedRunRoot $runA } 'credentials junction'
        # 最终文件是共享文件的硬链接别名
        $runB = Join-Path $tmpTest 'runB'; New-Item -ItemType Directory -Force -Path (Join-Path $runB 'credentials') | Out-Null
        $null = cmd /c "mklink /H `"$runB\credentials\ingest-token.txt`" `"$outside\ingest-token.txt`"" 2>&1
        if ((Get-Item -LiteralPath (Join-Path $runB 'credentials/ingest-token.txt') -Force).LinkType -eq 'HardLink') {
            $null = Assert-Code 'INGEST_TOKEN_INVALID' { Get-IngestTokenPath -RepoRoot $root -CredentialMode Owned -OwnedRunRoot $runB } '硬链接别名'
        }
    } else {
        throw 'BLOCKED: 本机无法创建 junction（mklink /J 失败），越界反例无法执行'
    }
    return @($root)
}

Invoke-Case -Id 'TOK-S16' -Expected '中断/子进程失败/PID 复用/正常 四分支：只回收自有身份、快照释放、环境守恒' -Body {
    $cr = New-CaseRoot 'TOK-S16'
    $evid = @()
    # (c) PID 复用：PID 相同但启动时间不同必须拒绝
    $me = Get-Process -Id $PID
    $null = Assert-Code 'INGEST_TARGET_INVALID' {
        Assert-IngestProcessIdentity -Entries @([pscustomobject]@{ Pid = $me.Id; Path = $me.Path; StartTime = $me.StartTime.AddHours(-2) }) -Purpose 'pid-reuse'
    } 'PID 复用必须拒绝'
    # (b) 子 start 失败：restart 退出 2 且快照释放
    $port = Get-FreePort
    $fake = Start-FakeBackendWithToken -CaseRoot (Join-Path $cr 'b') -Port $port -Mode 'accept' -ExpectedToken $GOOD
    try {
        $f = New-RestartFixture -CaseRoot (Join-Path $cr 'b') -TokenValue $GOOD
        $idFile = Join-Path $f.Root 'observability/.run/stack-logs/stack-identities.json'
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $idFile) | Out-Null
        $live = Get-Process -Id $fake.Process.Id
        (@{ processes = @(@{ role = 'backend'; pid = $live.Id; path = $live.Path; startUtc = $live.StartTime.ToUniversalTime().ToString('o') }) } | ConvertTo-Json -Depth 5) | Set-Content -LiteralPath $idFile -Encoding utf8
        # 假 start 改造成退出 2
        $startFake = Join-Path $f.Root 'observability/scripts/start-observability-stack.ps1'
        Set-Content -LiteralPath $startFake -Value "exit 2" -Encoding utf8
        $r = Run-Entry -Script $f.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f.Rec } -Arguments @('-BackendUri', "http://127.0.0.1:$port")
        Assert-Equal 2 $r.ExitCode '子 start 失败时 restart 应退出 2'
        $tokFile = Join-Path $f.Root 'observability/backend/data/obs-ingest-token.txt'
        $s = [System.IO.File]::Open($tokFile, [System.IO.FileMode]::Open, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
        $s.Dispose()
        $evid += $r.OutFile
    } finally { Stop-FakeBackend $fake }
    # (a) 中断：跑起来 400ms 后杀掉，句柄不得永久占用
    $f2 = New-RestartFixture -CaseRoot (Join-Path $cr 'a') -TokenValue $GOOD
    $p = Start-Process -FilePath $psExe -ArgumentList @('-NoProfile', '-File', $f2.Entry) -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $cr 'a.out') -RedirectStandardError (Join-Path $cr 'a.err')
    Start-Sleep -Milliseconds 400
    if (-not $p.HasExited) { Stop-Process -Id $p.Id -Force }
    Start-Sleep -Milliseconds 300
    $tokFile2 = Join-Path $f2.Root 'observability/backend/data/obs-ingest-token.txt'
    $s2 = [System.IO.File]::Open($tokFile2, [System.IO.FileMode]::Open, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
    $s2.Dispose()
    # (d) 正常：exit 0、stop/start 各 1
    $port2 = Get-FreePort
    $fake2 = Start-FakeBackendWithToken -CaseRoot (Join-Path $cr 'd') -Port $port2 -Mode 'accept' -ExpectedToken $GOOD
    try {
        $f3 = New-RestartFixture -CaseRoot (Join-Path $cr 'd') -TokenValue $GOOD
        $idFile3 = Join-Path $f3.Root 'observability/.run/stack-logs/stack-identities.json'
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $idFile3) | Out-Null
        $live3 = Get-Process -Id $fake2.Process.Id
        (@{ processes = @(@{ role = 'backend'; pid = $live3.Id; path = $live3.Path; startUtc = $live3.StartTime.ToUniversalTime().ToString('o') }) } | ConvertTo-Json -Depth 5) | Set-Content -LiteralPath $idFile3 -Encoding utf8
        $r3 = Run-Entry -Script $f3.Entry -Environment @{ INGEST_TEST_RECORD_DIR = $f3.Rec } -Arguments @('-BackendUri', "http://127.0.0.1:$port2")
        Assert-Equal 0 $r3.ExitCode '正常分支应退出 0'
        Assert-Equal 1 (Get-Counter $f3.Rec 'stop.count') '正常分支 stop 一次'
        Assert-Equal 1 (Get-Counter $f3.Rec 'start.count') '正常分支 start 一次'
        $evid += $r3.OutFile
    } finally { Stop-FakeBackend $fake2 }
    return $evid
}

# ─────────────────────────────── M 组 ───────────────────────────────
Write-Host '== M 组：读取点迁移合同 ==' -ForegroundColor Cyan
Write-EnvProbe 'before-M'

$baselineFiles = [ordered]@{
    'M01' = 'scripts/observability/run-jiuwen-java-carrier.ps1'
    'M02' = 'scripts/observability/run-jiuwen-java-carrier-bank.ps1'
    'M03' = 'scripts/observability/verify-jiuwen-graph-contract.ps1'
    'M04' = 'scripts/observability/verify-jiuwen-graph-privacy.ps1'
    'M05' = 'scripts/observability/verify-jiuwen-identity-native.ps1'
    'M06' = 'scripts/observability/verify-jiuwen-java-demo.ps1'
    'M07' = 'test/observability/run-jiuwen-local46-governance.ps1'
    'M08' = 'test/observability/run-jiuwen-local46-native.ps1'
    'M09' = 'test/observability/grf03_grf06_probe_fixtures.py'
    'M10' = 'test/observability/grf07_definition_hash_readback.py'
    'M11' = 'test/observability/jiuwen_java_row10_cross_system_probe.py'
    'M12' = 'test/observability/otlp_json_naming_probe.py'
    'M13' = 'test/observability/otlp_slow_body_probe.py'
    'M14' = 'test/observability/sec03_unregistered_producer_ledger.py'
    'M15' = 'test/observability/sec06_sec07_cross_system_scope.py'
}

function Get-OldFileReadHits {
    <#
    在全仓可执行脚本里找「读旧文件」的行：注释不算、文档不算。
    判据：同一行既出现 ingest.local，又出现读动作。
    #>
    param([string[]]$Roots = @('scripts', 'observability/scripts', 'test/observability', 'tools'))
    $hits = @()
    foreach ($r in $Roots) {
        $dir = Join-Path $RepoRoot $r
        if (-not (Test-Path -LiteralPath $dir)) { continue }
        foreach ($f in Get-ChildItem -LiteralPath $dir -Recurse -File -Include *.ps1, *.py | Where-Object { $_.FullName -notmatch '__pycache__' }) {
            $n = 0
            foreach ($line in Get-Content -LiteralPath $f.FullName) {
                $n++
                if ($line.Trim().StartsWith('#')) { continue }
                if ($line -notmatch 'ingest\.local') { continue }
                if ($line -match 'Get-Content|ReadAllText|ReadAllBytes|read_text|read_bytes|open\(|Import-Csv|Select-String') {
                    $hits += "$($f.FullName):$n"
                }
            }
        }
    }
    return $hits
}

Invoke-Case -Id 'TOK-M01' -Expected '15 个基线文件均有处置，且交付版本无 Shared 旧读取' -Body {
    $missing = @()
    foreach ($k in $baselineFiles.Keys) {
        if (-not (Test-Path -LiteralPath (Join-Path $RepoRoot $baselineFiles[$k]))) { $missing += "$k=$($baselineFiles[$k])" }
    }
    Assert-True ($missing.Count -eq 0) "基线文件缺失：$($missing -join ', ')"
    $hits = Get-OldFileReadHits
    Assert-True ($hits.Count -eq 0) "仍有可执行旧读取：$($hits -join ' | ')"
    return @($baselineFiles.Values)
}

Invoke-Case -Id 'TOK-M02' -Expected 'M01~M08 八个 PS：一律走公共来源、无旧文件读取、原判据保留' -Body {
    $evid = @()
    $markers = @{
        'M01' = 'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN'
        'M02' = 'NoSessionEvents'
        'M03' = 'Resolve-IngestToken'
        'M04' = 'Resolve-IngestToken'
        'M05' = 'Resolve-IngestToken'
        'M06' = 'Resolve-IngestToken'
        'M07' = 'Resolve-IngestToken'
        'M08' = 'Resolve-IngestToken'
    }
    foreach ($k in @('M01', 'M02', 'M03', 'M04', 'M05', 'M06', 'M07', 'M08')) {
        $path = Join-Path $RepoRoot $baselineFiles[$k]
        $content = Get-Content -Raw -LiteralPath $path
        Assert-True ($content.Contains('Resolve-IngestToken')) "$k 未接入公共读取"
        Assert-True ($content.Contains($markers[$k])) "$k 丢了原判据标记 $($markers[$k])"
        $bad = @()
        $n = 0
        foreach ($line in Get-Content -LiteralPath $path) {
            $n++
            if ($line.Trim().StartsWith('#')) { continue }
            if ($line -match 'ingest\.local' -and $line -match 'Get-Content|ReadAllText|ReadAllBytes') { $bad += $n }
        }
        Assert-True ($bad.Count -eq 0) "$k 仍有可执行旧读取（行 $($bad -join ',')）"
        $errs = $null; $tokens = $null
        [System.Management.Automation.Language.Parser]::ParseFile($path, [ref]$tokens, [ref]$errs) | Out-Null
        Assert-True ($errs.Count -eq 0) "$k 语法错误：$($errs[0].Message)"
        $evid += $path
    }
    return $evid
}

Invoke-Case -Id 'TOK-M03' -Expected 'M09~M15 七个 Python：都走公共函数、row10 参数受限、无旧文件末行' -Body {
    $out = Join-Path $OutputRoot 'm03-python.log'
    $p = Start-Process -FilePath 'python' -ArgumentList @('-m', 'unittest', 'test_ingest_token_support.TestProbeContracts', '-v') -WorkingDirectory (Join-Path $RepoRoot 'test/observability') -PassThru -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError "$out.err"
    $null = $p.WaitForExit(180000)
    $log = (Get-Content -Raw -LiteralPath $out) + (Get-Content -Raw -LiteralPath "$out.err")
    Assert-True ($p.ExitCode -eq 0) "Python 探针合同失败：$($log.Substring(0, [Math]::Min(400, $log.Length)))"
    $row10 = Get-Content -Raw -LiteralPath (Join-Path $RepoRoot $baselineFiles['M11'])
    Assert-True ($row10.Contains('--ingest-token-file')) 'row10 参数兼容必须保留'
    Assert-True ($row10.Contains('resolve_ingest_token')) 'row10 未走公共读取'
    return @($out)
}

Invoke-Case -Id 'TOK-M04' -Expected '只留旧文件 → 所有读取入口失败，不回退' -Body {
    $cr = New-CaseRoot 'TOK-M04'
    $root = New-FixtureRepo -CaseRoot $cr -TokenFile
    Set-Content -LiteralPath (Join-Path $root 'observability/backend/data/ingest.local.txt') -Value $ALT -Encoding ascii
    $null = Assert-Code 'INGEST_TOKEN_MISSING' { Resolve-IngestToken -RepoRoot $root } 'PS 公共读取'
    $out = Join-Path $OutputRoot 'm04-python.log'
    $p = Start-Process -FilePath 'python' -ArgumentList @('-m', 'unittest', 'test_ingest_token_support.TestNoLegacyFallback', '-v') -WorkingDirectory (Join-Path $RepoRoot 'test/observability') -PassThru -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError "$out.err"
    $null = $p.WaitForExit(180000)
    $log = (Get-Content -Raw -LiteralPath $out) + (Get-Content -Raw -LiteralPath "$out.err")
    Assert-True ($p.ExitCode -eq 0) "Python 读取入口未全部失败：$($log.Substring(0, [Math]::Min(400, $log.Length)))"
    return @($out)
}

Invoke-Case -Id 'TOK-M05' -Expected 'Owned 合同运行前后共享文件与父环境守恒；隔离 runner 未改成读共享' -Body {
    # 判据原文是「共享 hash/mtime 与**父环境不变**」——不变 = 前后恒等，不是"必须为空"。
    # 写成"必须为空"会让本用例依赖执行顺序（前面的用例只要在进程里分发过一次变量就误红），
    # 也会把真正的判据（本次合同运行有没有污染父进程）漏掉。
    $shared = Join-Path $RepoRoot 'observability/backend/data/obs-ingest-token.txt'
    $names = @('OBS_INGEST_TOKEN', 'OBS_E2E_INGEST_TOKEN', 'BANK_OBS_INGEST_TOKEN', 'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN')
    $envBefore = @{}
    foreach ($n in $names) { $envBefore[$n] = Get-EnvState $n }
    $before = @{ sha = (Get-Sha256 $shared); mtime = $(if (Test-Path $shared) { (Get-Item $shared).LastWriteTimeUtc } else { $null }) }

    foreach ($f in @('scripts/observability/run-b1-task6.ps1', 'scripts/observability/run-native-jiuwen-reconciliation.ps1')) {
        $c = Get-Content -Raw -LiteralPath (Join-Path $RepoRoot $f)
        Assert-True (-not $c.Contains('Resolve-IngestToken')) "$f 不应改用共享读取（隔离实例必须用自己的临时凭据）"
    }

    # 真跑一次「自有临时凭据分发合同」：在 fixture 仓库里以 Owned 模式初始化，
    # 凭据必须落在 fixture 自己的 tmp/test/<run> 下，不碰真实仓库的共享文件。
    $cr = New-CaseRoot 'TOK-M05'
    $root = New-FixtureRepo -CaseRoot $cr -WithEntries -TokenValue $GOOD
    $ownedRun = Join-Path $root 'tmp/test/run-m05'
    $init = Join-Path $root 'scripts/observability/initialize-ingest-token.ps1'
    Assert-True (Test-Path -LiteralPath $init) 'fixture 缺初始化入口'
    $r = Run-Entry -Script $init -Arguments @('-CredentialMode', 'Owned', '-OwnedRunRoot', $ownedRun)
    Assert-Equal 0 $r.ExitCode "Owned 初始化应成功：$($r.StdOut) $($r.StdErr)"
    Assert-True ($r.StdOut -match 'result=(created|reused)') "缺少 ASCII 结果行：$($r.StdOut)"
    $ownedFile = Join-Path $ownedRun 'credentials/ingest-token.txt'
    Assert-True (Test-Path -LiteralPath $ownedFile) 'Owned 凭据未落在自有运行根'
    $ownedSha = Get-Sha256 $ownedFile
    Assert-True ($ownedSha -and $ownedSha -ne (Get-Sha256 (Join-Path $root 'observability/backend/data/obs-ingest-token.txt'))) 'Owned 值必须独立于共享值'
    # 自有运行根之外不得出现凭据
    $stray = @(Get-ChildItem -LiteralPath (Join-Path $root 'observability/backend/data') -Filter 'ingest-token*' -ErrorAction SilentlyContinue)
    Assert-True ($stray.Count -eq 0) "Owned 模式写了共享目录：$($stray.Name -join ',')"

    $after = @{ sha = (Get-Sha256 $shared); mtime = $(if (Test-Path $shared) { (Get-Item $shared).LastWriteTimeUtc } else { $null }) }
    Assert-Equal $before.sha $after.sha '共享文件 hash 守恒'
    Assert-Equal $before.mtime $after.mtime '共享文件 mtime 守恒'
    foreach ($n in $names) {
        $now = Get-EnvState $n
        Assert-Equal $envBefore[$n] $now "父环境 $n 被改动（基线=$($envBefore[$n]) 现在=$now）"
    }
    return @($shared, $ownedFile, $r.OutFile)
}

Invoke-Case -Id 'TOK-M06' -Expected '三处 SHA256/hash 校验未被放宽，错误值仍被拒' -Body {
    $ps = Get-Content -Raw -LiteralPath (Join-Path $RepoRoot 'scripts/observability/jiuwen-bank-artifacts.ps1')
    Assert-True ($ps -match '\^\(\[A-Fa-f0-9\]\{64\}\)') 'vendor manifest 的 64 位 SHA256 校验被改动'
    $grf09 = Get-Content -Raw -LiteralPath (Join-Path $RepoRoot 'test/observability/grf09_partial_execution_probe.py')
    Assert-True ($grf09.Contains('content_hash')) 'grf09 的 content_hash 校验不见了'
    $pre = Get-Content -Raw -LiteralPath (Join-Path $RepoRoot 'test/observability/jiuwen_carrier_preflight.py')
    Assert-True ($pre.Contains('sha256')) 'carrier preflight 的 sha256 校验不见了'
    $rx = [regex]'^([A-Fa-f0-9]{64})  (.+)$'
    Assert-True (-not $rx.IsMatch(('g' * 64) + '  file.jar')) '非十六进制 64 位必须被拒'
    Assert-True (-not $rx.IsMatch(('a' * 63) + '  file.jar')) '63 位必须被拒'
    Assert-True ($rx.IsMatch(('a' * 64) + '  file.jar')) '正确的 64 位应通过'
    return @()
}

# ─────────────────────────────── D 组 ───────────────────────────────
Write-Host '== D 组：交付、文档、保密、退出码 ==' -ForegroundColor Cyan

Invoke-Case -Id 'TOK-D01' -Expected '独立临时索引生成拟交付 tree：helper/preflight/initializer/测试入口都在树内' -Body {
    $cr = New-CaseRoot 'TOK-D01'
    $idx = Join-Path $cr 'tmp.index'
    $realIndex = Join-Path $RepoRoot '.git/index'
    $realSha = if (Test-Path $realIndex) { (Get-FileHash -LiteralPath $realIndex -Algorithm SHA256).Hash } else { $null }
    $files = @(
        'scripts/observability/Resolve-IngestToken.ps1',
        'scripts/observability/IngestLaunchPreflight.ps1',
        'scripts/observability/initialize-ingest-token.ps1',
        'test/observability/ingest-token-contracts.tests.ps1',
        'test/observability/run-ingest-token-contracts.ps1',
        'test/observability/run-ingest-token-e2e.ps1',
        'test/observability/run-ingest-token-owned-jar.py',
        'test/observability/ingest-token-waivers.tsv',
        'test/observability/ingest_token_support.py',
        'test/observability/test_ingest_token_support.py',
        'test/observability/fixtures/ingest-token/value-vectors.json',
        'test/observability/fixtures/ingest-token/fake-backend.ps1',
        'test/observability/fixtures/ingest-token/fake-stop.ps1',
        'test/observability/fixtures/ingest-token/fake-start.ps1',
        'test/observability/fixtures/ingest-token/fake-child-init.ps1',
        'test/observability/fixtures/ingest-token/fake-lock-holder.ps1',
        'observability/scripts/start-observability-stack.ps1',
        'observability/scripts/restart-observability-stack.ps1',
        'scripts/observability/restart-jiuwen-manual-stack.ps1',
        'scripts/observability/run-jiuwen-java-carrier.ps1',
        'scripts/observability/run-jiuwen-java-carrier-bank.ps1',
        'test/observability/grf03_grf06_probe_fixtures.py',
        'test/observability/grf07_definition_hash_readback.py',
        'test/observability/sec03_unregistered_producer_ledger.py',
        'test/observability/sec06_sec07_cross_system_scope.py',
        '.gitignore'
    )
    $env:GIT_INDEX_FILE = $idx
    try {
        & git -C $RepoRoot read-tree HEAD 2>&1 | Out-Null
        Assert-Equal 0 $LASTEXITCODE 'read-tree 失败'
        $addOut = & git -C $RepoRoot add -- @files 2>&1
        Assert-Equal 0 $LASTEXITCODE "git add 失败：$addOut"
        $tree = (& git -C $RepoRoot write-tree).Trim()
        Assert-True ($tree -match '^[0-9a-f]{40}$') "write-tree 输出异常：$tree"
        $listed = & git -C $RepoRoot ls-tree -r --name-only $tree
        foreach ($f in $files) {
            Assert-True ($listed -contains $f) "拟交付树缺少 $f"
        }
        $leak = @(& git -C $RepoRoot ls-tree -r --name-only $tree | Where-Object { $_ -match 'obs-ingest-token\.txt|^tmp/test/' })
        Assert-True ($leak.Count -eq 0) "拟交付树混入真实凭据/tmp：$($leak -join ',')"
        ($listed -join "`n") | Set-Content -LiteralPath (Join-Path $cr 'tree.txt') -Encoding utf8
        $tree | Set-Content -LiteralPath (Join-Path $cr 'tree.sha') -Encoding ascii
    } finally {
        Remove-Item Env:GIT_INDEX_FILE -ErrorAction SilentlyContinue
    }
    $realSha2 = if (Test-Path $realIndex) { (Get-FileHash -LiteralPath $realIndex -Algorithm SHA256).Hash } else { $null }
    Assert-Equal $realSha $realSha2 '不得改动用户真实索引'
    return @((Join-Path $cr 'tree.txt'), (Join-Path $cr 'tree.sha'))
}

Invoke-Case -Id 'TOK-D02' -Expected '63 个唯一用例、分组数一致、链接有效、表格真缺陷 0' -Body {
    $plan = Join-Path $RepoRoot 'docs/tests/observability/obs-ingest-token统一-测试方案与用例-1022.md'
    $text = Get-Content -Raw -LiteralPath $plan
    $ids = [regex]::Matches($text, 'TOK-([USMEDP])(\d{2})') | ForEach-Object { $_.Value } | Sort-Object -Unique
    Assert-Equal 63 $ids.Count '用例编号总数'
    foreach ($g in @(@('U', 20), @('S', 16), @('M', 6), @('E', 14), @('D', 4), @('P', 3))) {
        $n = @($ids | Where-Object { $_ -match "^TOK-$($g[0])\d{2}$" }).Count
        Assert-Equal $g[1] $n "$($g[0]) 组编号数"
    }
    Assert-True (-not ($ids -contains 'TOK-D05')) '虚构编号 D05 不得存在'
    $docDir = Split-Path -Parent $plan
    foreach ($m in [regex]::Matches($text, '\]\((\.\./[^)]+|\.\./\.\./[^)]+)\)')) {
        $rel = $m.Groups[1].Value
        $target = [System.IO.Path]::GetFullPath((Join-Path $docDir $rel))
        Assert-True (Test-Path -LiteralPath $target) "链接失效：$rel"
    }
    $audit = & python (Join-Path $RepoRoot 'scripts/observability/table_pipe_audit.py') 2>&1
    Assert-True ($LASTEXITCODE -eq 0) "table_pipe_audit 退出码 $LASTEXITCODE：$($audit | Select-Object -First 5)"
    return @($plan)
}

Invoke-Case -Id 'TOK-D03' -Expected 'canary 不出现在任何输出/日志/argv；精确交付文件静态扫描通过' -Body {
    $cr = New-CaseRoot 'TOK-D03'
    $canary = 'obs_' + ('c0ffee' * 8)
    $root = New-FixtureRepo -CaseRoot $cr -WithEntries -WithFakeStopStart -TokenValue $canary
    $rec = Join-Path $cr 'rec'; New-Item -ItemType Directory -Force -Path $rec | Out-Null
    $entry = Join-Path $root 'observability/scripts/restart-observability-stack.ps1'
    $r = Run-Entry -Script $entry -Environment @{ INGEST_TEST_RECORD_DIR = $rec }
    foreach ($f in @($r.OutFile, $r.ErrFile, (Join-Path $rec 'calls.jsonl'))) {
        if (Test-Path -LiteralPath $f) {
            # 空文件时 Get-Content -Raw 返回 null；[string]null 仍是 null，必须先判空再调方法
            $content = Get-Content -Raw -LiteralPath $f
            if (-not [string]::IsNullOrEmpty($content)) {
                Assert-True (-not $content.Contains($canary)) "输出泄漏 canary：$f"
            }
        }
    }
    # 扫描面 = 本次「精确交付文件」清单（D03 判据原文：精确交付文件静态扫描通过）。
    # 不用 $RepoRoot 通扫：扫描器是 rglob，会走进 tmp/（本轮单测产物数十 GB）与 .git 对象，
    # 实测单例 >17 分钟且时间随产物增长 —— 那既不是本用例判据，也会把回归套件拖成不可跑。
    # 全仓卫生门另由既有闸门覆盖（snapshot-jiuwen-java-carrier.ps1 的 secret_scan 步骤），不在本用例内。
    $delivery = @(
        'scripts/observability/Resolve-IngestToken.ps1'
        'scripts/observability/IngestLaunchPreflight.ps1'
        'observability/scripts/Resolve-IngestToken.ps1'
        'observability/scripts/IngestLaunchPreflight.ps1'
        'scripts/observability/initialize-ingest-token.ps1'
        'scripts/observability/restart-jiuwen-manual-stack.ps1'
        'scripts/observability/run-jiuwen-java-carrier.ps1'
        'scripts/observability/run-jiuwen-java-carrier-bank.ps1'
        'observability/scripts/restart-observability-stack.ps1'
        'observability/scripts/start-observability-stack.ps1'
        'test/observability/ingest_token_support.py'
        'test/observability/test_ingest_token_support.py'
        'test/observability/ingest-token-contracts.tests.ps1'
        'test/observability/run-ingest-token-contracts.ps1'
        'test/observability/run-ingest-token-e2e.ps1'
        'test/observability/run-ingest-token-owned-jar.py'
        # 台账本身不入扫描面：它要在「理由」列里写样例地址，扫自己会构成自指（逐条豁免自己）。
        # 它被消费的方式是 --waive-list，下面已断言退出码与命中数。
    )
    foreach ($f in $delivery) {
        $p = Join-Path $RepoRoot $f
        Assert-True (Test-Path -LiteralPath $p) "交付文件缺失：$f"
        $c = [string](Get-Content -Raw -LiteralPath $p)
        Assert-True (-not ($c -match 'obs_[0-9a-f]{16,}')) "$f 内不得出现 obs_ 形态字面值"
    }
    # 宽正则会命中"赋值右侧是函数返回值/变量"的代码形态，逐条写清理由并用
    # **预期命中数**钉死的台账来豁免；数量不符即阻断，所以台账不会随时间变成眼罩。
    $waiver = Join-Path $RepoRoot 'test/observability/ingest-token-waivers.tsv'
    Assert-True (Test-Path -LiteralPath $waiver) '豁免台账缺失'
    $scanArgs = @('--quiet', '--waive-list', $waiver) + @($delivery | ForEach-Object { Join-Path $RepoRoot $_ }) + @((Join-Path $RepoRoot 'test/observability/fixtures/ingest-token'))
    $previousPythonEncoding = $env:PYTHONIOENCODING
    try {
        $env:PYTHONIOENCODING = 'utf-8'
        $scan = & python (Join-Path $RepoRoot 'test/observability/secret_scan.py') @scanArgs 2>&1
        $scanRc = $LASTEXITCODE
    } finally {
        $env:PYTHONIOENCODING = $previousPythonEncoding
    }
    # 扫描器必须真的能跑（有汇总行），否则"零命中"是假的
    Assert-True ($null -ne $scan -and @($scan).Count -gt 0) '秘密扫描器无输出（未真正执行）'
    $summary = (@($scan) | Where-Object { $_ -match '扫描\s*(\d+)\s*个文件' } | Select-Object -Last 1)
    # 先在本地取到捕获组：Assert-True 内部若用到 -match 会覆盖全局 $Matches
    $scannedFiles = -1
    if ($summary -and ($summary -match '扫描\s*(\d+)\s*个文件')) { $scannedFiles = [int]$Matches[1] }
    Assert-True ($scannedFiles -gt 0) "扫描器未给出汇总行：$($scan -join ' | ')"
    # 14 个交付文件 + fixtures 目录内 6 个文件 ⇒ 少于 19 说明扫描面被静默缩小
    Assert-True ($scannedFiles -ge 19) "扫描面过小（$scannedFiles 个文件），疑似未真正扫描交付集"
    Assert-True ($scanRc -eq 0) "秘密扫描退出码 $scanRc：$($scan | Select-Object -Last 3)"
    # 「命中 0 处」+「异常 0 条」两条同时成立才算过：只压命中不看异常，会让失效台账蒙混过关
    $tail = [string]($scan | Select-Object -Last 1)
    Assert-True ($tail -match '命中\s*0\s*处') "仍有未登记命中：$tail"
    Assert-True ($tail -match '异常\s*0\s*条') "豁免台账存在失效/数量不符条目：$tail"
    $newHits = @($scan | Where-Object { $_ -match 'Resolve-IngestToken|IngestLaunchPreflight|initialize-ingest-token|restart-jiuwen-manual-stack|ingest_token_support|ingest-token-contracts|fixtures.ingest-token' })
    Assert-True ($newHits.Count -eq 0) "新交付文件命中秘密扫描：$($newHits -join ' | ')"
    return @($r.OutFile, $r.ErrFile, $waiver)
}

Write-Host ''
Write-Host "结果已写入 $resultFile" -ForegroundColor DarkGray
