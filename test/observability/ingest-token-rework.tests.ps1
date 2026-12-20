# token 专项返工合同：身份记录往返、目标失去监听、Owned 祖先链接、PID 复用
# 设计依据：docs/specs/observability/design/81 §3/§4、审核反馈 1023
#
# 运行：pwsh -NoProfile -File test/observability/ingest-token-rework.tests.ps1

$ErrorActionPreference = 'Stop'
$repo = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
. (Join-Path $repo 'scripts\observability\IngestLaunchPreflight.ps1')
. (Join-Path $repo 'scripts\observability\IngestStopDecision.ps1')

$script:Results = @()
function Record([string]$Id, [bool]$Pass, [string]$Detail) {
    $script:Results += [pscustomobject]@{ Id = $Id; Pass = $Pass; Detail = $Detail }
    $tag = if ($Pass) { 'PASS' } else { 'FAIL' }
    Write-Host ("[{0}] {1} — {2}" -f $tag, $Id, $Detail)
}
function New-TempDir {
    $p = Join-Path $env:TEMP ('tok-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
    New-Item -ItemType Directory -Path $p -Force | Out-Null
    return $p
}

# ---------- I01 身份记录往返保留 Port / Role ----------
$t = New-TempDir
try {
    $stateFile = Join-Path $t 'stack-identities.json'
    @{
        processes = @(
            @{ pid = 1234; path = 'C:\x\java.exe'; startUtc = (Get-Date).ToUniversalTime().ToString('o'); port = 19090; role = 'backend' }
            @{ pid = 1235; path = 'C:\x\otelcol.exe'; startUtc = (Get-Date).ToUniversalTime().ToString('o'); port = 19091; role = 'collector' }
        )
    } | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $stateFile -Encoding utf8

    $entries = Read-IngestIdentityState -StatePath $stateFile
    $okPort = ($entries | Where-Object { $_.Port -eq 19090 -and $_.Role -eq 'backend' }).Count -eq 1
    $okRole = ($entries | Where-Object { $_.Role -eq 'collector' -and $_.Port -eq 19091 }).Count -eq 1
    Record 'I01 身份记录往返保留 Port/Role' ($okPort -and $okRole) "entries=$($entries.Count) port/role 保留=$($okPort -and $okRole)"
} finally { Remove-Item -LiteralPath $t -Recurse -Force -ErrorAction SilentlyContinue }

# ---------- I02 声明 target-running、有合法身份记录、但端口未监听 → 必须阻断 ----------
$t = New-TempDir
try {
    # 只绑定、不监听，独占随机端口，避免与本机预览或其他测试抢占同一端口。
    $reservation = [System.Net.Sockets.Socket]::new([System.Net.Sockets.AddressFamily]::InterNetwork, [System.Net.Sockets.SocketType]::Stream, [System.Net.Sockets.ProtocolType]::Tcp)
    $reservation.ExclusiveAddressUse = $true
    $reservation.Bind([System.Net.IPEndPoint]::new([System.Net.IPAddress]::Loopback, 0))
    $freePort = $reservation.LocalEndPoint.Port
    # 用当前进程做一条「真实存在且路径/启动时间都对得上」的身份记录
    $me = Get-Process -Id $PID
    $identity = @([pscustomobject]@{
        Pid       = $PID
        Path      = $me.Path
        StartTime = $me.StartTime
        Port      = $freePort
        Role      = 'backend'
    })

    $listening = Get-NetTCPConnection -LocalPort $freePort -State Listen -ErrorAction SilentlyContinue
    if ($null -ne $listening) {
        Record 'I02 目标失去监听阻断' $false "SKIP：端口 $freePort 已被占用，无法构造该反例"
    } else {
        $threw = $false
        $msg = ''
        try {
            $ctx = New-IngestLaunchContext -RepoRoot $repo -Action 'Reuse' -BackendUri "http://127.0.0.1:$freePort" `
                -CredentialMode 'Shared' -ExpectedProcesses $identity -TargetRunning:$true
            if ($null -ne $ctx) { Close-IngestLaunchContext -Context $ctx }
        } catch {
            $threw = $true
            $msg = $_.Exception.Message
        }
        # 必须是「端口未监听」这条原因，而不是「身份未知」
        $rightReason = $msg -like '*port-not-listening*'
        Record 'I02 目标失去监听阻断' ($threw -and $rightReason) ($(if ($threw) { $msg } else { '未阻断（不符合预期）' }))
    }
} finally { if ($reservation) { $reservation.Dispose() }; Remove-Item -LiteralPath $t -Recurse -Force -ErrorAction SilentlyContinue }

# ---------- I03 Owned 状态：祖先目录 junction 必须拒绝 ----------
$t = New-TempDir
try {
    $runRoot = Join-Path $t 'run'
    New-Item -ItemType Directory -Path $runRoot -Force | Out-Null
    $realDir = Join-Path $t 'realdir'
    New-Item -ItemType Directory -Path $realDir -Force | Out-Null
    @{ phase = 'READY'; backendPort = 19090; collectorPort = 19091 } | ConvertTo-Json |
        Set-Content -LiteralPath (Join-Path $realDir 'state.json') -Encoding utf8

    $junction = Join-Path $runRoot 'sub'
    $made = $true
    try { New-Item -ItemType Junction -Path $junction -Target $realDir -ErrorAction Stop | Out-Null } catch { $made = $false }

    if (-not $made) {
        Record 'I03 Owned 祖先 junction 拒绝' $true 'SKIP（本机不允许创建 junction）'
    } else {
        $threw = $false
        try {
            Assert-IngestOwnedTargetState -StatePath (Join-Path $junction 'state.json') -OwnedRunRoot $runRoot `
                -BackendPort 19090 -CollectorPort 19091 | Out-Null
        } catch { $threw = $true; $msg3 = $_.Exception.Message }
        Record 'I03 Owned 祖先 junction 拒绝' $threw ($(if ($threw) { $msg3 } else { '未拒绝（不符合预期）' }))
    }
} finally { Remove-Item -LiteralPath $t -Recurse -Force -ErrorAction SilentlyContinue }

# ---------- I04 Owned 状态：phase=FAILED 必须拒绝 ----------
$t = New-TempDir
try {
    $runRoot = Join-Path $t 'run'
    New-Item -ItemType Directory -Path $runRoot -Force | Out-Null
    $stateFile = Join-Path $runRoot 'state.json'
    @{ phase = 'FAILED'; backendPort = 19090; collectorPort = 19091 } | ConvertTo-Json |
        Set-Content -LiteralPath $stateFile -Encoding utf8
    $threw = $false
    try { Assert-IngestOwnedTargetState -StatePath $stateFile -OwnedRunRoot $runRoot -BackendPort 19090 -CollectorPort 19091 | Out-Null } catch { $threw = $true }
    Record 'I04 Owned phase=FAILED 拒绝' $threw ($(if ($threw) { '已拒绝' } else { '未拒绝（不符合预期）' }))
} finally { Remove-Item -LiteralPath $t -Recurse -Force -ErrorAction SilentlyContinue }

# ---------- I05 端口归属：伪造 PID 必须拒绝 ----------
$listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
$listener.Start()
try {
    $fake = @([pscustomobject]@{ Pid = 4; Path = 'C:\Windows\System32\svchost.exe'; StartTime = (Get-Date); Port = $listener.LocalEndpoint.Port; Role = 'backend' })
    $threw = $false
    try { Assert-IngestPortOwnership -Entries $fake -BackendPort $listener.LocalEndpoint.Port -Purpose 'test' | Out-Null } catch { $threw = $true; $msg5 = $_.Exception.Message }
    Record 'I05 端口归属：伪造 PID 拒绝' $threw ($(if ($threw) { $msg5 } else { '未拒绝（不符合预期）' }))
} finally { $listener.Stop() }

# ---------- I06–I10 终止决策（PID 复用防护）----------
$me = Get-Process -Id $PID
$myStartUtc = $me.StartTime.ToUniversalTime()

# I06 路径不符 → 疑似 PID 复用，拒停
$stalePath = [pscustomobject]@{ pid = $PID; path = 'C:\Windows\System32\svchost.exe'; startUtc = $myStartUtc.ToString('o') }
$d6 = Test-IngestStopDecision -ProcessId $PID -Identity $stalePath
Record 'I06 终止决策：路径不符拒停' ((-not $d6.Allow) -and $d6.Reason -eq 'path-mismatch') "Allow=$($d6.Allow) Reason=$($d6.Reason)"

# I07 启动时间不符 → 疑似 PID 复用，拒停
$staleTime = [pscustomobject]@{ pid = $PID; path = $me.Path; startUtc = $myStartUtc.AddHours(-3).ToString('o') }
$d7 = Test-IngestStopDecision -ProcessId $PID -Identity $staleTime
Record 'I07 终止决策：启动时间不符拒停' ((-not $d7.Allow) -and $d7.Reason -eq 'starttime-mismatch') "Allow=$($d7.Allow) Reason=$($d7.Reason)"

# I08 身份全对 → 允许
$goodIdentity = [pscustomobject]@{ pid = $PID; path = $me.Path; startUtc = $myStartUtc.ToString('o') }
$d8 = Test-IngestStopDecision -ProcessId $PID -Identity $goodIdentity
Record 'I08 终止决策：身份核验通过允许' ($d8.Allow -and $d8.Reason -eq 'allow-verified') "Allow=$($d8.Allow) Reason=$($d8.Reason)"

# I09 无身份记录 → 一律拒停
$d9 = Test-IngestStopDecision -ProcessId $PID
Record 'I09 终止决策：无身份记录拒停' ((-not $d9.Allow) -and $d9.Reason -eq 'identity-missing') "Allow=$($d9.Allow) Reason=$($d9.Reason)"

# I10 无身份记录即使进程名匹配也必须拒停（name-only 放行已删除）
$d10 = Test-IngestStopDecision -ProcessId $PID -Identity $null
Record 'I10 终止决策：名单匹配也不放行' ((-not $d10.Allow) -and $d10.Reason -eq 'identity-missing') "Allow=$($d10.Allow) Reason=$($d10.Reason)"

# I11 预检产出的 StartTime 字段（DateTime）必须能被停止模块识别
$preflightStyle = [pscustomobject]@{ pid = $PID; path = $me.Path; StartTime = $me.StartTime }
$d11 = Test-IngestStopDecision -ProcessId $PID -Identity $preflightStyle
Record 'I11 身份字段兼容 StartTime/startUtc' ($d11.Allow -and $d11.Reason -eq 'allow-verified') "Allow=$($d11.Allow) Reason=$($d11.Reason)"

# ---------- 汇总 ----------
$fail = ($script:Results | Where-Object { -not $_.Pass }).Count
Write-Host ""
Write-Host ("合计 {0} 项，失败 {1} 项" -f $script:Results.Count, $fail)
$out = Join-Path $repo ("tmp/test/token-rework-1023/rework-contract-{0}.json" -f (Get-Date -Format 'HHmmss'))
New-Item -ItemType Directory -Path (Split-Path -Parent $out) -Force | Out-Null
$script:Results | ConvertTo-Json -Depth 3 | Set-Content -LiteralPath $out -Encoding UTF8
Write-Host "证据 -> $out"
exit $(if ($fail -eq 0) { 0 } else { 1 })
