# 启动前预检：目标识别 + 后端凭据探活（设计 81 §4）
# 目的：在任何停服务/启动副作用之前，证明「目标身份正确」且「后端真的接受这个令牌」。
#
# 错误码：
#   INGEST_CREDENTIAL_REJECTED   后端明确拒绝（401）
#   INGEST_TARGET_INVALID        目标/响应不符（非本产品、跳转、userinfo/query、code≠0 等）
#   INGEST_TARGET_UNVERIFIED     网络超时、5xx、连接失败、无法判断

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'Resolve-IngestToken.ps1')

$script:PreflightTimeoutSeconds = 3

function New-PreflightError {
    param([string]$Code, [string]$Detail)
    $msg = if ($Detail) { "$Code ($Detail)" } else { $Code }
    return [System.InvalidOperationException]::new($msg)
}

function Assert-IngestBackendUri {
    param([Parameter(Mandatory = $true)][string]$BackendUri)
    try { $uri = [System.Uri]::new($BackendUri) } catch { throw (New-PreflightError 'INGEST_TARGET_INVALID' 'uri-parse') }
    if ($uri.Scheme -notin @('http', 'https')) { throw (New-PreflightError 'INGEST_TARGET_INVALID' 'scheme') }
    if (-not $uri.IsLoopback) { throw (New-PreflightError 'INGEST_TARGET_INVALID' 'non-loopback') }
    if ($uri.UserInfo) { throw (New-PreflightError 'INGEST_TARGET_INVALID' 'userinfo') }
    if ($uri.Query -or $uri.Fragment) { throw (New-PreflightError 'INGEST_TARGET_INVALID' 'query-or-fragment') }
    if ($uri.AbsolutePath -ne '/' -and $uri.AbsolutePath -ne '') { throw (New-PreflightError 'INGEST_TARGET_INVALID' 'context-path') }
    return $uri
}

function Invoke-IngestAuthProbe {
    <#
    发送空 metrics 探针：POST <uri>/v1/metrics  {"resourceMetrics":[]}
    通过条件：HTTP 200 且 ApiResponse.code==0 且 data.parsed==0 且 data.quarantined==0。
    禁系统代理、禁自动跳转。
    #>
    param(
        [Parameter(Mandatory = $true)][System.Uri]$BackendUri,
        [Parameter(Mandatory = $true)][string]$Token,
        [int]$TimeoutSeconds = 3
    )

    $base = $BackendUri.GetLeftPart([System.UriPartial]::Authority)
    $url = "$base/v1/metrics"

    $handler = [System.Net.Http.HttpClientHandler]::new()
    $handler.UseProxy = $false
    $handler.AllowAutoRedirect = $false
    $handler.CheckCertificateRevocationList = $false

    $client = [System.Net.Http.HttpClient]::new($handler)
    $client.Timeout = [TimeSpan]::FromSeconds($TimeoutSeconds)

    try {
        $req = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Post, $url)
        $req.Headers.Authorization = [System.Net.Http.Headers.AuthenticationHeaderValue]::new('Bearer', $Token)
        $req.Content = [System.Net.Http.StringContent]::new('{"resourceMetrics":[]}', [System.Text.Encoding]::UTF8, 'application/json')

        $resp = $client.SendAsync($req).GetAwaiter().GetResult()
        $status = [int]$resp.StatusCode
        $bodyText = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()

        if ($status -eq 401) {
            # 401 才归「凭据被拒」
            throw (New-PreflightError 'INGEST_CREDENTIAL_REJECTED' "status=$status")
        }
        if ($status -eq 403) {
            # 403 是目标/授权失败，不能据此推断令牌不匹配
            throw (New-PreflightError 'INGEST_TARGET_INVALID' 'forbidden-403')
        }
        if ($status -ge 500) {
            throw (New-PreflightError 'INGEST_TARGET_UNVERIFIED' "status=$status")
        }
        if ($status -ne 200) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "status=$status")
        }

        # 必须同时满足：code==0、data 存在、parsed==0、quarantined==0。
        # 不做 int 强转放行：缺字段、null、布尔、字符串、非零小数一律判目标无效。
        try { $doc = $bodyText | ConvertFrom-Json } catch { throw (New-PreflightError 'INGEST_TARGET_INVALID' 'non-json-body') }
        if ($null -eq $doc) { throw (New-PreflightError 'INGEST_TARGET_INVALID' 'empty-doc') }
        if (-not ($doc.PSObject.Properties.Name -contains 'code')) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' 'no-code-field')
        }
        # 显式判 null：$null.GetType() 会抛异常，落进通用 catch 后被误分类成 UNVERIFIED
        if ($null -eq $doc.code) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' 'null-code')
        }
        if (-not ($doc.code -is [int]) -and -not ($doc.code -is [long])) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "code-type=$($doc.code.GetType().Name)")
        }
        if ($doc.code -ne 0) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "code=$($doc.code)")
        }
        if ($null -eq $doc.data) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' 'no-data-field')
        }
        foreach ($field in @('parsed', 'quarantined')) {
            if (-not ($doc.data.PSObject.Properties.Name -contains $field)) {
                throw (New-PreflightError 'INGEST_TARGET_INVALID' "missing-$field")
            }
            $val = $doc.data.$field
            if ($null -eq $val) {
                throw (New-PreflightError 'INGEST_TARGET_INVALID' "null-$field")
            }
            if (($val -is [bool]) -or ($val -is [string])) {
                throw (New-PreflightError 'INGEST_TARGET_INVALID' "$field-type=$($val.GetType().Name)")
            }
            if (-not (($val -is [int]) -or ($val -is [long]) -or ($val -is [double]) -or ($val -is [decimal]))) {
                throw (New-PreflightError 'INGEST_TARGET_INVALID' "$field-type=$($val.GetType().Name)")
            }
            if ([double]$val -ne 0.0) {
                throw (New-PreflightError 'INGEST_TARGET_INVALID' "$field=$val")
            }
        }

        return [pscustomobject]@{ Ok = $true; Status = $status; Code = [int]$doc.code; Parsed = $doc.data.parsed; Quarantined = $doc.data.quarantined }
    } catch [System.InvalidOperationException] {
        throw
    } catch {
        # 保留可诊断的类型名，不输出可能含 header 的内层消息全文
        $inner = $_.Exception
        while ($null -ne $inner.InnerException) { $inner = $inner.InnerException }
        throw (New-PreflightError 'INGEST_TARGET_UNVERIFIED' ("{0}/{1}" -f $_.Exception.GetType().Name, $inner.GetType().Name))
    } finally {
        $client.Dispose()
        $handler.Dispose()
    }
}

function Assert-IngestOwnedTargetState {
    <#
    Owned 目标一致性（设计 81 §5）：状态文件必须在本轮 OwnedRunRoot 内，
    且其声明的 backendPort / collectorPort 与本次实际端口一致。
    只改 BackendPort 却仍用共享状态或共享凭据，是最容易发生的静默漂移。
    #>
    param(
        [Parameter(Mandatory = $true)][string]$StatePath,
        [Parameter(Mandatory = $true)][string]$OwnedRunRoot,
        [int]$BackendPort = 0,
        [int]$CollectorPort = 0
    )
    $runRoot = [System.IO.Path]::GetFullPath($OwnedRunRoot).TrimEnd('\', '/')
    $stateFull = [System.IO.Path]::GetFullPath($StatePath)
    $sep = [System.IO.Path]::DirectorySeparatorChar
    if (-not $stateFull.StartsWith($runRoot + $sep, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw (New-PreflightError 'INGEST_TARGET_INVALID' 'owned state must stay inside OwnedRunRoot')
    }

    # 边界与链接检查必须先于任何文件读取：
    # 从运行根到最终文件的整条路径，任一级是 reparse point 都拒绝（祖先 junction 可把整棵子树搬到别处）
    $reparseCheck = @($runRoot)
    $probePath = $stateFull
    while ($true) {
        $parent = Split-Path -Parent $probePath
        if ([string]::IsNullOrWhiteSpace($parent) -or $parent -eq $probePath) { break }
        $reparseCheck += $parent
        if ([string]::Equals($parent.TrimEnd('\', '/'), $runRoot, [System.StringComparison]::OrdinalIgnoreCase)) { break }
        $probePath = $parent
    }
    foreach ($seg in ($reparseCheck | Select-Object -Unique)) {
        if (-not [System.IO.Directory]::Exists($seg)) { continue }
        $di = [System.IO.DirectoryInfo]::new($seg)
        if (($di.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -ne 0) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "owned state path traverses reparse point: $([System.IO.Path]::GetFileName($seg))")
        }
    }

    if (-not (Test-Path -LiteralPath $stateFull)) {
        throw (New-PreflightError 'INGEST_TARGET_INVALID' 'owned state missing')
    }

    # 最终文件本身也不得是链接
    $info = [System.IO.FileInfo]::new($stateFull)
    if (($info.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -ne 0) {
        throw (New-PreflightError 'INGEST_TARGET_INVALID' 'owned state must not be a reparse point')
    }
    try {
        $resolved = $info.ResolveLinkTarget($true)
        if ($null -ne $resolved) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' 'owned state must not be a symlink')
        }
    } catch [System.IO.IOException] { }

    # 边界全部通过后才允许读取内容
    $state = $null
    try { $state = Get-Content -Raw -LiteralPath $stateFull | ConvertFrom-Json -ErrorAction Stop } catch {
        throw (New-PreflightError 'INGEST_TARGET_INVALID' 'owned state unreadable')
    }
    if ($null -eq $state) { throw (New-PreflightError 'INGEST_TARGET_INVALID' 'owned state empty') }

    # 状态必须是本轮 READY；FAILED / 其他中间态一律不接受
    $phaseProp = $state.PSObject.Properties['phase']
    if ($null -eq $phaseProp) {
        throw (New-PreflightError 'INGEST_TARGET_INVALID' 'owned state missing-phase')
    }
    if (-not [string]::Equals([string]$phaseProp.Value, 'READY', [System.StringComparison]::Ordinal)) {
        throw (New-PreflightError 'INGEST_TARGET_INVALID' "owned state phase-not-ready=$($phaseProp.Value)")
    }

    foreach ($pair in @(@('backendPort', $BackendPort), @('collectorPort', $CollectorPort))) {
        $field = $pair[0]
        $expected = [int]$pair[1]
        if ($expected -le 0) { continue }
        $declared = $state.PSObject.Properties[$field]
        if ($null -eq $declared -or $null -eq $declared.Value) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "owned state missing-$field")
        }
        if ([int]$declared.Value -ne $expected) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "owned state $field-mismatch declared=$($declared.Value) actual=$expected")
        }
    }
    return $state
}

function Assert-IngestProcessIdentity {
    <#
    核对 ExpectedProcesses：每条必须是「PID + 可执行路径 + 启动时间」三元组，且与现场一致。
    不接受只给 PID、只给进程名、或三元组任一项不符的条目——这正是 TOK-F02「身份不明不能 stop/kill」的落点。
    #>
    param(
        [AllowEmptyCollection()][object[]]$Entries = @(),
        [string]$Purpose = 'target'
    )
    $verified = @()
    foreach ($e in @($Entries)) {
        if ($null -eq $e) { throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose has-null-entry") }
        $pidValue = 0
        try { $pidValue = [int]$e.Pid } catch { throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose invalid-pid") }
        if ($pidValue -le 0) { throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose invalid-pid") }
        if ([string]::IsNullOrWhiteSpace([string]$e.Path)) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose missing-path pid=$pidValue")
        }
        if ($null -eq $e.StartTime) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose missing-starttime pid=$pidValue")
        }

        $proc = Get-Process -Id $pidValue -ErrorAction SilentlyContinue
        if ($null -eq $proc) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose process-not-found pid=$pidValue")
        }
        $livePath = $null
        try { $livePath = $proc.Path } catch { $livePath = $null }
        if ([string]::IsNullOrWhiteSpace($livePath)) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose path-unreadable pid=$pidValue")
        }
        if (-not [string]::Equals($livePath, [string]$e.Path, [System.StringComparison]::OrdinalIgnoreCase)) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose path-mismatch pid=$pidValue")
        }
        $expectedStart = $null
        try { $expectedStart = [datetime]$e.StartTime } catch { throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose invalid-starttime pid=$pidValue") }
        $liveStart = $null
        try { $liveStart = $proc.StartTime } catch { $liveStart = $null }
        if ($null -eq $liveStart) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose starttime-unreadable pid=$pidValue")
        }
        $drift = [math]::Abs(($liveStart.ToUniversalTime() - $expectedStart.ToUniversalTime()).TotalSeconds)
        if ($drift -gt 2) {
            # PID 复用：同一个 PID 号但启动时间不一致，必须当成不同进程
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose starttime-mismatch pid=$pidValue drift=$([int]$drift)s")
        }
        $verified += [pscustomobject]@{ Pid = $pidValue; Path = $livePath; StartTime = $liveStart.ToUniversalTime() }
    }
    return $verified
}

function Assert-IngestPortOwnership {
    <#
    端口归属核验（TOK-F02 的落点）：光有「进程还活着」不等于「它就是目标后端」。
    要求每个声明了 Port 的条目，其 Pid 必须正是该端口的监听者；
    并要求 BackendPort 被 ExpectedProcesses 中某个条目实际持有。
    #>
    param(
        [AllowEmptyCollection()][object[]]$Entries = @(),
        [int]$BackendPort = 0,
        [string]$Purpose = 'target'
    )

    $checked = @()
    $owners = @{}

    foreach ($e in @($Entries)) {
        if ($null -eq $e) { continue }
        $portValue = 0
        if ($null -ne $e.Port) {
            try { $portValue = [int]$e.Port } catch { $portValue = 0 }
        }
        if ($portValue -le 0) { continue }

        $pidValue = [int]$e.Pid
        $conn = Get-NetTCPConnection -LocalPort $portValue -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($null -eq $conn) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose port-not-listening port=$portValue pid=$pidValue")
        }
        if ([int]$conn.OwningProcess -ne $pidValue) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose port-owned-by-other port=$portValue expected=$pidValue actual=$($conn.OwningProcess)")
        }
        $owners[$portValue] = $pidValue
        $checked += [pscustomobject]@{ Pid = $pidValue; Port = $portValue; Role = [string]$e.Role }
    }

    # 后端端口若正在监听，必须能对上某个已核准条目；否则就是「身份不明」
    if ($BackendPort -gt 0) {
        $backendConn = Get-NetTCPConnection -LocalPort $BackendPort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($null -ne $backendConn) {
            $ownerPid = [int]$backendConn.OwningProcess
            $approvedPids = @($Entries | Where-Object { $null -ne $_ } | ForEach-Object { [int]$_.Pid })
            if ($approvedPids -notcontains $ownerPid) {
                throw (New-PreflightError 'INGEST_TARGET_INVALID' "$Purpose backend-port-not-in-approved-list port=$BackendPort owner=$ownerPid")
            }
            $owners[$BackendPort] = $ownerPid
        }
    }

    return [pscustomobject]@{ Owners = $owners; Checked = $checked }
}

function Get-IngestProcessIdentityRecord {
    <#
    把本轮实际启动的进程写成可复核的身份记录（pid/路径/启动时间/角色）。
    只写非秘密字段；不写环境、不写命令行。
    #>
    param([Parameter(Mandatory = $true)][int]$ProcessId, [string]$Role = 'unknown', [int]$Port = 0)
    $proc = Get-Process -Id $ProcessId -ErrorAction SilentlyContinue
    if ($null -eq $proc) { return $null }
    $path = $null
    try { $path = $proc.Path } catch { $path = $null }
    $startUtc = $null
    try { $startUtc = $proc.StartTime.ToUniversalTime().ToString('o') } catch { $startUtc = $null }
    $record = [ordered]@{
        role       = $Role
        pid        = $ProcessId
        path       = $path
        startUtc   = $startUtc
        recordedAt = (Get-Date).ToUniversalTime().ToString('o')
    }
    # port 必须保留：后端端口归属校验（Assert-IngestTargetOwnership）靠它把「监听者」对上「核准条目」
    if ($Port -gt 0) { $record['port'] = $Port }
    return [pscustomobject]$record
}

function Read-IngestIdentityState {
    <#
    读取启动器自己写的身份记录文件（stack-identities.json / manual 指针）。
    返回 { pid, path, startUtc } 数组；文件缺失或结构不符时返回 $null（由调用方判为「身份不明」）。
    #>
    param([Parameter(Mandatory = $true)][string]$StatePath)
    if (-not (Test-Path -LiteralPath $StatePath)) { return $null }
    try {
        $doc = Get-Content -Raw -LiteralPath $StatePath | ConvertFrom-Json -ErrorAction Stop
    } catch {
        throw (New-PreflightError 'INGEST_TARGET_INVALID' "state-unreadable $([System.IO.Path]::GetFileName($StatePath))")
    }
    if ($null -eq $doc) { return $null }
    $raw = if ($doc.processes) { @($doc.processes) } elseif ($doc.identities) { @($doc.identities) } else { @() }
    $entries = @()
    foreach ($r in $raw) {
        if ($null -eq $r) { continue }
        # Port 与 Role 必须一起保留：丢掉它们，端口归属校验就无从谈起
        $portValue = $null
        if ($null -ne $r.port) { try { $portValue = [int]$r.port } catch { $portValue = $null } }
        $roleValue = $null
        if ($null -ne $r.role) { $roleValue = [string]$r.role }
        $entries += [pscustomobject]@{
            Pid       = [int]$r.pid
            Path      = [string]$r.path
            StartTime = $r.startUtc
            Port      = $portValue
            Role      = $roleValue
        }
    }
    return , $entries
}

function Set-IngestTokenEnvironment {
    <#
    按用途把同一凭据分发给四个变量（§2）。返回「原环境快照」用于精确还原。
    值只进环境，不进命令行/日志；返回对象只含变量名与是否存在，不含值。
    #>
    param([Parameter(Mandatory = $true)][string]$Token)
    $names = @(
        'OBS_INGEST_TOKEN',
        'OBS_E2E_INGEST_TOKEN',
        'BANK_OBS_INGEST_TOKEN',
        'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN'
    )
    $previous = @{}
    foreach ($n in $names) {
        $existing = [System.Environment]::GetEnvironmentVariable($n, 'Process')
        $previous[$n] = [pscustomobject]@{ Existed = ($null -ne $existing); Value = $existing }
        [System.Environment]::SetEnvironmentVariable($n, $Token, 'Process')
    }
    return $previous
}

function Restore-IngestTokenEnvironment {
    # 还原到分发前状态：原来不存在的键要真正删掉，不能留一个空值。
    #
    # 坑：PowerShell 把 `$null` 传给 .NET 方法的 `[string]` 形参时**传的是空串**，
    # 所以 `SetEnvironmentVariable($n, $null, 'Process')` 只会把变量置成空值（GetEnvironmentVariable
    # 返回 ''，`$null -eq $v` 为假），并没有删除。删键必须走 Env: provider。
    # 这个差别不是洁癖：留一个空的 OBS_INGEST_TOKEN 会让下游把「变量存在但为空」当成
    # 「分发过的痕迹」，也是 S12「精确还原（含原本不存在的键）」的实际反例。
    param([Parameter(Mandatory = $true)][hashtable]$Previous)
    foreach ($n in $Previous.Keys) {
        $entry = $Previous[$n]
        if ($entry.Existed) {
            [System.Environment]::SetEnvironmentVariable($n, [string]$entry.Value, 'Process')
        } else {
            Remove-Item -LiteralPath "Env:$n" -ErrorAction SilentlyContinue
        }
    }
}

function New-IngestLaunchContext {
    <#
    构造启动上下文：持有令牌只读快照 + 已校验目标 + 已核对进程身份。
    由调用方在启动交接完成后 Close-IngestLaunchContext。
    ExpectedProcesses 必须来自现场核对，不按进程名推断归属。
    #>
    param(
        [Parameter(Mandatory = $true)][string]$RepoRoot,
        [Parameter(Mandatory = $true)][ValidateSet('Start', 'Restart', 'Reuse')][string]$Action,
        [Parameter(Mandatory = $true)][string]$BackendUri,
        [ValidateSet('Shared', 'Owned')][string]$CredentialMode = 'Shared',
        [string]$OwnedRunRoot,
        [AllowEmptyCollection()][object[]]$ExpectedProcesses = @(),
        [switch]$TargetRunning
    )

    $uri = Assert-IngestBackendUri -BackendUri $BackendUri

    if ($TargetRunning -and @($ExpectedProcesses).Count -eq 0) {
        throw (New-PreflightError 'INGEST_TARGET_INVALID' 'target-running-but-identity-unknown')
    }
    if ($Action -eq 'Restart' -and $TargetRunning -and @($ExpectedProcesses).Count -eq 0) {
        throw (New-PreflightError 'INGEST_TARGET_INVALID' 'restart-requires-expected-processes')
    }

    # 声明「目标在跑」就必须真的在监听：进程活着但端口已丢，属身份/状态不一致
    if ($TargetRunning) {
        $listenConn = Get-NetTCPConnection -LocalPort $uri.Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($null -eq $listenConn) {
            throw (New-PreflightError 'INGEST_TARGET_INVALID' "target-running-but-port-not-listening port=$($uri.Port)")
        }
    }
    $verified = Assert-IngestProcessIdentity -Entries $ExpectedProcesses -Purpose "action=$Action"

    # 端口归属必须与进程身份一起核验：只证明进程活着，不足以证明它就是目标后端
    $portCheck = Assert-IngestPortOwnership -Entries $ExpectedProcesses -BackendPort $uri.Port -Purpose "action=$Action"

    $snapshot = Open-IngestTokenSnapshot -RepoRoot $RepoRoot -CredentialMode $CredentialMode -OwnedRunRoot $OwnedRunRoot

    return [pscustomobject]@{
        RepoRoot          = $RepoRoot
        Action            = $Action
        BackendUri        = $uri
        CredentialMode    = $CredentialMode
        TokenSnapshot     = $snapshot
        ExpectedProcesses = @($ExpectedProcesses)
        VerifiedProcesses = @($verified)
        PortOwners        = $portCheck.Owners
        PortChecked       = @($portCheck.Checked)
        TargetRunning     = [bool]$TargetRunning
        CreatedAt         = (Get-Date)
    }
}

function Assert-IngestBackendCredential {
    param(
        [Parameter(Mandatory = $true)][string]$BackendUri,
        [Parameter(Mandatory = $true)][string]$Token,
        [int]$TimeoutSeconds = 3
    )
    $uri = Assert-IngestBackendUri -BackendUri $BackendUri
    return Invoke-IngestAuthProbe -BackendUri $uri -Token $Token -TimeoutSeconds $TimeoutSeconds
}

function Close-IngestLaunchContext {
    param([Parameter(Mandatory = $true)]$Context)
    if ($null -ne $Context -and $null -ne $Context.TokenSnapshot) {
        Close-IngestTokenSnapshot -Snapshot $Context.TokenSnapshot
        $Context.TokenSnapshot = $null
    }
}

function Get-IngestProcessLineage {
    <#
    取进程的父链快照（自身 → 祖先）。只读 CIM，不终止任何进程。
    返回 [{pid,parent,name,path,created}]；取不到时返回空数组（调用方按"未知"处理）。
    #>
    param(
        [Parameter(Mandatory = $true)][int]$ProcessId,
        [int]$MaxDepth = 10,
        [scriptblock]$Resolver = $null
    )
    $chain = @()
    $current = $ProcessId
    for ($i = 0; $i -lt $MaxDepth -and $current -gt 0; $i++) {
        $rec = $null
        if ($null -ne $Resolver) {
            $rec = & $Resolver $current
        } else {
            $p = Get-CimInstance Win32_Process -Filter "ProcessId=$current" -ErrorAction SilentlyContinue
            if ($null -ne $p) {
                $rec = [pscustomobject]@{
                    pid     = [int]$p.ProcessId
                    parent  = [int]$p.ParentProcessId
                    name    = [string]$p.Name
                    path    = [string]$p.ExecutablePath
                    created = $p.CreationDate
                }
            }
        }
        if ($null -eq $rec) { break }
        $chain += $rec
        if ([int]$rec.parent -eq $current) { break }
        $current = [int]$rec.parent
    }
    return $chain
}

function Test-IngestListenerOwnership {
    <#
    1030 五轮复核 §5.2：**当前监听者 ≠ 本轮创建者**。

    旧实现按端口反查后直接把监听者贴成本组件 role，等于把外来进程认作自有。
    本函数用父链核验：只有「监听者就是本轮 root」或「父链里含本轮 root」才算自有；
    父链断裂（wrapper 已退出、被 reparent）时按 unverified 处理，默认**不认领**，
    由调用方显式决定是否放宽——放宽只影响"是否写身份"，不影响"能不能停"
    （stop 侧仍按身份表核销，没身份就不杀）。
    #>
    param(
        [Parameter(Mandatory = $true)][int]$ListenerPid,
        [Parameter(Mandatory = $true)][int]$RootPid,
        [string[]]$ExpectedNames = @(),
        [scriptblock]$Resolver = $null
    )
    if ($ListenerPid -eq $RootPid) {
        return [pscustomobject]@{ owned = $true; mode = 'self-is-root'; reason = 'listener-eq-root'; ancestry = @() }
    }
    $chain = @(Get-IngestProcessLineage -ProcessId $ListenerPid -Resolver $Resolver)
    if ($chain.Count -eq 0) {
        return [pscustomobject]@{ owned = $false; mode = 'unknown'; reason = 'lineage-unavailable'; ancestry = @() }
    }
    $ids = @($chain | ForEach-Object { [int]$_.pid })
    if ($ids -contains $RootPid) {
        $ancestry = @($chain | Where-Object { [int]$_.pid -ne $ListenerPid } | ForEach-Object {
                [ordered]@{ pid = [int]$_.pid; name = $_.name } })
        return [pscustomobject]@{ owned = $true; mode = 'descendant-of-root'; reason = 'root-in-ancestry'; ancestry = $ancestry }
    }
    $direct = @($chain | Where-Object { [int]$_.parent -eq $RootPid -and [int]$_.pid -ne $ListenerPid })
    if ($direct.Count -gt 0) {
        return [pscustomobject]@{ owned = $true; mode = 'child-of-root-child'; reason = 'root-parents-ancestor'; ancestry = @($direct | ForEach-Object { [ordered]@{ pid = [int]$_.pid; name = $_.name } }) }
    }
    # 父链断裂：只知道它"不是本轮 root 的后代"，不能认领
    return [pscustomobject]@{ owned = $false; mode = 'unverified-foreign'; reason = 'root-not-in-ancestry'; ancestry = @($chain | ForEach-Object { [ordered]@{ pid = [int]$_.pid; name = $_.name } }) }
}
