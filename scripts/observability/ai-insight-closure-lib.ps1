<#
  ai-insight-closure-lib.ps1 — AI 洞察 50 例 runner 的共享函数库（1022 §14.1–§14.3）。

  为什么要单独成库：AR-04 的核心缺陷（NOT_RUN 被汇总成 PASS、FAIL 被后续 BLOCKED 遮盖、
  PID 账本缺字段仍进停止分支）都发生在“判定函数”里。判定函数留在 683 行的 monolithic
  脚本内就只能靠“再跑一遍整套服务”来验证，无法写出可复跑的契约测试。抽到本库后，
  `test/observability/ai-insight-closure/runner-contracts.tests.ps1` 可以 dot-source 本文件、
  mock 掉 Get-CimInstance / Stop-Process / Get-Process，逐条复现误绿与误杀反例。

  纪律（与 runner 同源）：
    * 注册表是唯一 case 口径：恰好 50 例，未知 caseId 一律判失败，不得新增 RUN-07 / DIAG-08；
    * PASS 只能由“全部必需腿 PASS”产生，探针不能把必需腿临时改成可选；
    * 严重度只升不降：FAIL 一旦记下，后续 BLOCKED / PASS 都不能覆盖；
    * 进程身份必须来自创建时的账本，缺任一字段即拒绝停止，绝不按当前值补造账本；
    * 时间比较不设容差：创建与核验用同一来源（Win32_Process.CreationDate）同一精度（毫秒）。
#>

$script:AicStatuses = @('PASS', 'FAIL', 'BLOCKED', 'NOT_RUN', 'SKIP')
# 数值越大越严重：后到的结论只有在“更严重”时才允许改变既有记录。
$script:AicStatusSeverity = @{ PASS = 0; SKIP = 1; NOT_RUN = 2; BLOCKED = 3; FAIL = 4 }
$script:AicRegistryPrefixes = [ordered]@{ RUN = 6; DIAG = 7; INIT = 9; ING = 6; AUTH = 9; UI = 5; PERF = 5; SHARED = 3 }
$script:AicIdentityFields = @('pid', 'path', 'startTimeUtc', 'parentPid', 'parentStartTimeUtc', 'runId')
$script:AicQuiet = $false

function Initialize-AicRunState {
    param(
        [Parameter(Mandatory)][string]$RunId,
        [Parameter(Mandatory)][string]$RunDir,
        [string]$Mode = 'Prepare',
        [string]$RegistryPath,
        [switch]$Quiet
    )
    $script:RunId = $RunId
    $script:RunDir = $RunDir
    $script:Mode = $Mode
    $script:AicCases = @()
    $script:AicCaseEvents = @()
    $script:AicCaseLegs = @{}
    $script:AicGates = @()
    $script:AicSuperseded = @()
    $script:AicFailures = @()
    $script:AicProcesses = @()
    $script:AicRegistryViolations = @()
    $script:AicIncomplete = $false
    $script:AicRegistryPath = $RegistryPath
    $script:AicRegistryCache = $null
    $script:AicEnvSaved = @{}
    $script:AicComplete = $false
    $script:AicQuiet = [bool]$Quiet
    if (-not (Test-Path -LiteralPath $RunDir)) { New-Item -ItemType Directory -Force -Path $RunDir | Out-Null }
}

function Write-Step([string]$Text) {
    if ($script:AicQuiet) { return }
    Write-Host "[step] $Text" -ForegroundColor Cyan
}

function Fail([string]$Text) {
    $script:AicFailures += $Text
    if (-not $script:AicQuiet) { Write-Host "[fail] $Text" -ForegroundColor Red }
}

function Add-RegistryViolation([string]$Text) {
    $script:AicRegistryViolations += $Text
    $script:AicIncomplete = $true
    Fail $Text
}

# ---------------------------------------------------------- 环境作用域 ----
# 只解决一件事：把 AIC_* 这类「只给本轮子进程看」的键按原样还回去。
# 关键差异（实测）：`$env:X = ''` 是「存在且为空」，`$env:X = $null` 才是删除；
# 因此记账必须同时记 exists 与原值，不能只记值 —— 否则「本来不存在」的键会被
# 还原成空串留在环境里，下一轮读到空串会当成「已配置但为空」。

function Save-AicEnvironment {
    param([Parameter(Mandatory)][AllowEmptyCollection()][string[]]$Name)

    if (-not $script:AicEnvSaved) { $script:AicEnvSaved = @{} }
    foreach ($item in $Name) {
        if (-not $item) { continue }
        if ($script:AicEnvSaved.ContainsKey($item)) { continue }
        $existing = Get-Item -LiteralPath "Env:$item" -ErrorAction SilentlyContinue
        $value = $null
        if ($existing) { $value = [string]$existing.Value }
        $script:AicEnvSaved[$item] = [ordered]@{
            name   = $item
            exists = [bool]$existing
            value  = $value
        }
    }
}

function Set-AicEnvironment {
    param([Parameter(Mandatory)][string]$Name, [AllowNull()][string]$Value)

    Save-AicEnvironment -Name @($Name)
    if ($null -eq $Value) {
        Remove-Item -LiteralPath "Env:$Name" -ErrorAction SilentlyContinue
    } else {
        Set-Item -LiteralPath "Env:$Name" -Value $Value
    }
}

function Restore-AicEnvironment {
    param([string[]]$Name)

    if (-not $script:AicEnvSaved) { return @() }
    $targets = @()
    if ($Name -and $Name.Count -gt 0) { $targets = @($Name) }
    else { $targets = @($script:AicEnvSaved.Keys) }

    $restored = @()
    foreach ($item in $targets) {
        if (-not $item) { continue }
        if (-not $script:AicEnvSaved.ContainsKey($item)) { continue }
        $saved = $script:AicEnvSaved[$item]
        if ($saved.exists) {
            Set-Item -LiteralPath "Env:$item" -Value $saved.value
        } else {
            Remove-Item -LiteralPath "Env:$item" -ErrorAction SilentlyContinue
        }
        $script:AicEnvSaved.Remove($item)
        $restored += [ordered]@{ name = $item; exists = $saved.exists; value = $saved.value }
    }
    return $restored
}

function Get-AicEnvironmentSnapshot {
    # 只用于测试与证据核对；凭据类键由调用方决定是否打码，不在这里偷偷写入。
    param([string[]]$Name)

    $snapshot = [ordered]@{}
    foreach ($item in $Name) {
        if (-not $item) { continue }
        $existing = Get-Item -LiteralPath "Env:$item" -ErrorAction SilentlyContinue
        $value = $null
        if ($existing) { $value = [string]$existing.Value }
        $snapshot[$item] = [ordered]@{ exists = [bool]$existing; value = $value }
    }
    return $snapshot
}

function Get-AicRegistry {
    # 版本化注册表是 case 口径的唯一真源。注册表本身不合规（数量不对、出现 RUN-07、
    # 必需腿为空、编号跳号）时直接抛错：宁可整轮不跑，也不拿错口径签 PASS。
    param([string]$Path = $script:AicRegistryPath)

    if ($script:AicRegistryCache -and $Path -eq $script:AicRegistryPath) { return $script:AicRegistryCache }
    if (-not $Path -or -not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw "case registry not found: $Path"
    }
    $raw = Get-Content -LiteralPath $Path -Raw
    try { $doc = $raw | ConvertFrom-Json } catch { throw "case registry is not valid JSON: $($_.Exception.Message)" }
    if (-not $doc.cases) { throw "case registry has no 'cases' array: $Path" }

    $problems = New-Object System.Collections.Generic.List[string]
    $map = @{}
    $order = New-Object System.Collections.Generic.List[string]
    $group = @{}
    foreach ($entry in @($doc.cases)) {
        $caseId = [string]$entry.caseId
        if (-not $caseId) { $problems.Add('case entry without caseId'); continue }
        if ($map.ContainsKey($caseId)) { $problems.Add("duplicate caseId in registry: $caseId"); continue }
        $parts = $caseId -split '-'
        if ($parts.Count -ne 3 -or $parts[0] -ne 'AIC') { $problems.Add("caseId does not match AIC-<GROUP>-<NN>: $caseId"); continue }
        $groupName = $parts[1]
        if (-not $script:AicRegistryPrefixes.Contains($groupName)) { $problems.Add("unknown case group in registry: $caseId"); continue }
        $number = 0
        if (-not [int]::TryParse($parts[2], [ref]$number)) { $problems.Add("caseId number is not numeric: $caseId"); continue }
        if ($number -lt 1 -or $number -gt $script:AicRegistryPrefixes[$groupName]) {
            $problems.Add("caseId out of the fixed range $groupName-01..$($script:AicRegistryPrefixes[$groupName]): $caseId")
            continue
        }
        if (-not $group.ContainsKey($groupName)) { $group[$groupName] = New-Object System.Collections.Generic.List[int] }
        $group[$groupName].Add($number)

        $required = @(@($entry.requiredLegs) | Where-Object { $_ } | ForEach-Object { [string]$_ })
        $optional = @(@($entry.optionalLegs) | Where-Object { $_ } | ForEach-Object { [string]$_ })
        if ($required.Count -eq 0) { $problems.Add("case has no required legs: $caseId") }
        if (($required | Sort-Object -Unique).Count -ne $required.Count) { $problems.Add("duplicate required legId in $caseId") }
        foreach ($leg in $required) {
            if ($optional -contains $leg) { $problems.Add("leg '$leg' of $caseId is both required and optional") }
        }
        if (-not $entry.producer) { $problems.Add("case has no producer: $caseId") }
        $map[$caseId] = [ordered]@{
            caseId       = $caseId
            title        = [string]$entry.title
            section      = [string]$entry.section
            producer     = [string]$entry.producer
            modes        = @(@($entry.modes) | ForEach-Object { [string]$_ })
            requiredLegs = $required
            optionalLegs = $optional
        }
        $order.Add($caseId)
    }

    foreach ($groupName in $script:AicRegistryPrefixes.Keys) {
        $expected = $script:AicRegistryPrefixes[$groupName]
        $seen = @()
        if ($group.ContainsKey($groupName)) { $seen = @($group[$groupName] | Sort-Object) }
        if ($seen.Count -ne $expected) {
            $problems.Add("$groupName must have exactly $expected cases, registry has $($seen.Count)")
        }
        for ($i = 1; $i -le $expected; $i++) {
            if ($seen -notcontains $i) { $problems.Add("missing caseId: AIC-$groupName-$(('{0:d2}' -f $i))") }
        }
    }
    $total = $order.Count
    if ($total -ne 50) { $problems.Add("registry must contain exactly 50 unique caseIds, found $total") }
    if ($problems.Count -gt 0) {
        throw ("case registry invalid:`n  - " + (($problems | Select-Object -Unique) -join "`n  - "))
    }

    $script:AicRegistryCache = [ordered]@{
        path     = (Resolve-Path -LiteralPath $Path).Path
        registryId = [string]$doc.registryId
        cases    = $map
        order    = @($order)
        total    = $total
        legacy   = @(@($doc.legacyMapping) | ForEach-Object { [string]$_.old })
    }
    $script:AicRegistryCache
}

function Get-AicRegistryCase {
    param([Parameter(Mandatory)][string]$CaseId)
    $registry = Get-AicRegistry
    if (-not $registry.cases.ContainsKey($CaseId)) { return $null }
    $registry.cases[$CaseId]
}


function To-JsonText($Value) {
    # 手写编码器：只有基元会被序列化，循环引用的 PSObject（ErrorRecord / Process / 类型对象）
    # 永远进不了序列化器。
    if ($null -eq $Value) { return 'null' }
    if ($Value -is [bool]) { if ($Value) { return 'true' } else { return 'false' } }
    if ($Value -is [int] -or $Value -is [long] -or $Value -is [double] -or $Value -is [decimal]) {
        return [string]$Value
    }
    if ($Value -is [string]) { return (ConvertTo-Json -InputObject ([string]$Value) -Compress) }
    if ($Value -is [System.Collections.IDictionary]) {
        $parts = New-Object System.Collections.Generic.List[string]
        foreach ($key in @($Value.Keys)) {
            $child = To-JsonText $Value[[string]$key]
            $parts.Add('"' + [string]$key + '":' + $child) | Out-Null
        }
        return '{' + ($parts -join ',') + '}'
    }
    if ($Value -is [System.Collections.IEnumerable]) {
        $parts = New-Object System.Collections.Generic.List[string]
        foreach ($item in @($Value)) { $parts.Add((To-JsonText $item)) | Out-Null }
        return '[' + ($parts -join ',') + ']'
    }
    return (ConvertTo-Json -InputObject ([string]$Value) -Compress)
}

function Save-Json([string]$Name, $Payload) {
    $path = Join-Path $script:RunDir $Name
    try { $json = To-JsonText $Payload }
    catch {
        $json = '{"serializationError":' + (ConvertTo-Json -InputObject ([string]$_.Exception.Message) -Compress) + '}'
        if (-not $script:AicQuiet) { Write-Host "[warn] cannot serialize $Name : $($_.Exception.Message)" -ForegroundColor Yellow }
    }
    [System.IO.File]::WriteAllText($path, $json, (New-Object System.Text.UTF8Encoding($false)))
    $path
}

function Add-Case {
    # 一个 case 一次运行只有一个终态。三条硬规则（AR-04 误绿的直接起因）：
    #   1) 未注册的 caseId 一律拒绝记录 —— 不能靠新造编号把问题挪到别的筐里；
    #   2) 只有显式 -Placeholder（且必须是 NOT_RUN）可以被真实观测替换；
    #   3) 严重度只升不降 —— FAIL 一旦记下，后来的 BLOCKED / PASS 不能把它盖掉。
    # 每次尝试都进不可变事件账本 $script:AicCaseEvents，历史不删。
    param(
        [Parameter(Mandatory)][string]$CaseId,
        [Parameter(Mandatory)][string]$Status,
        [string]$Detail = '',
        [string]$Evidence = '',
        [switch]$Placeholder
    )
    $at = (Get-Date).ToString('o')

    if ($script:AicStatuses -notcontains $Status) {
        $script:AicCaseEvents += [ordered]@{ at = $at; caseId = $CaseId; status = $Status; kind = 'rejected-unknown-status'; detail = $Detail }
        Add-RegistryViolation "unknown case status '$Status' (allowed: $($script:AicStatuses -join '/'))"
        return $false
    }
    if (-not (Get-AicRegistryCase $CaseId)) {
        $script:AicCaseEvents += [ordered]@{ at = $at; caseId = $CaseId; status = $Status; kind = 'rejected-unknown-case'; detail = $Detail }
        Add-RegistryViolation "unknown caseId '$CaseId' is not in the 50-case registry; refusing to record it"
        return $false
    }
    if ($Placeholder -and $Status -ne 'NOT_RUN') {
        $script:AicCaseEvents += [ordered]@{ at = $at; caseId = $CaseId; status = $Status; kind = 'rejected-placeholder-status'; detail = $Detail }
        Add-RegistryViolation "placeholder must be NOT_RUN, got '$Status' for $CaseId"
        return $false
    }

    $existing = @($script:AicCases | Where-Object { $_.caseId -eq $CaseId })
    if ($existing.Count -gt 0) {
        $current = $existing[0]
        if ($current.placeholder -and -not $Placeholder) {
            $script:AicSuperseded += [ordered]@{
                caseId = $current.caseId; status = $current.status; detail = $current.detail
                recordedAt = $current.recordedAt; reason = 'placeholder-replaced'
            }
            $script:AicCaseEvents += [ordered]@{ at = $at; caseId = $CaseId; status = $Status; kind = 'placeholder-replaced'; previous = $current.status; detail = $Detail }
            $script:AicCases = @($script:AicCases | Where-Object { $_.caseId -ne $CaseId })
        } elseif ($Placeholder -and $current.placeholder) {
            $script:AicCaseEvents += [ordered]@{ at = $at; caseId = $CaseId; status = $Status; kind = 'placeholder-kept'; detail = $Detail }
            return $true
        } else {
            $oldSev = $script:AicStatusSeverity[$current.status]
            $newSev = $script:AicStatusSeverity[$Status]
            if ($newSev -le $oldSev) {
                # 不允许降级覆盖：FAIL 不会被后来的 BLOCKED/PASS 洗白
                $script:AicCaseEvents += [ordered]@{ at = $at; caseId = $CaseId; status = $Status; kind = 'kept-stronger'; previous = $current.status; detail = $Detail }
                return ($newSev -eq $oldSev)
            }
            $script:AicSuperseded += [ordered]@{
                caseId = $current.caseId; status = $current.status; detail = $current.detail
                recordedAt = $current.recordedAt; reason = 'escalated'
            }
            $script:AicCaseEvents += [ordered]@{ at = $at; caseId = $CaseId; status = $Status; kind = 'escalated'; previous = $current.status; detail = $Detail }
            $script:AicCases = @($script:AicCases | Where-Object { $_.caseId -ne $CaseId })
        }
    }

    $script:AicCases += [ordered]@{
        caseId     = $CaseId
        status     = $Status
        runId      = $script:RunId
        placeholder = [bool]$Placeholder
        detail     = $Detail
        evidence   = $Evidence
        recordedAt = $at
    }
    $script:AicCaseEvents += [ordered]@{ at = $at; caseId = $CaseId; status = $Status; kind = 'recorded'; detail = $Detail }
    return $true
}

function Read-ProbeResultFile {
    # 缺文件 / 空文件 / 坏 JSON / 非对象 都是“没证据”，不是“没问题”。
    param([Parameter(Mandatory)][string]$Path)
    $result = [ordered]@{ ok = $false; payload = $null; reasons = @() }
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { $result.reasons = @('missing_file'); return $result }
    $raw = ''
    try { $raw = Get-Content -LiteralPath $Path -Raw } catch { $result.reasons = @("unreadable_file: $($_.Exception.Message)"); return $result }
    if (-not $raw -or -not $raw.Trim()) { $result.reasons = @('empty_file'); return $result }
    $payload = $null
    try { $payload = $raw | ConvertFrom-Json -ErrorAction Stop } catch { $result.reasons = @("bad_json: $($_.Exception.Message)"); return $result }
    if ($null -eq $payload -or $payload -is [string] -or $payload -is [ValueType] -or $payload -is [array]) {
        $result.reasons = @('non_object_document'); return $result
    }
    $result.payload = $payload
    $result.ok = $true
    $result
}

function Import-ProbeCases {
    # 逐腿聚合，注册表驱动。PASS 的唯一来源是“注册表要求的每条必需腿都 PASS”。
    # 以下任一条成立即不得 PASS、不得让整轮 exit 0：
    #   缺文件/空文件/坏JSON/非对象、checks 为空、未知 status、未知 caseId、
    #   缺必需腿、必需腿 SKIP、重复 legId、未声明腿、必需腿被探针改标为可选、
    #   整体 verdict=FAIL 但腿全 PASS、子进程非零但结果全 PASS。
    param(
        [Parameter(Mandatory)][string]$ResultPath,
        [Parameter(Mandatory)][string[]]$CaseIds,
        [Parameter(Mandatory)][string]$Producer,
        [int]$ChildExitCode = 0
    )
    $registry = Get-AicRegistry
    $evidence = Split-Path -Leaf $ResultPath
    $globalProblems = New-Object System.Collections.Generic.List[string]
    $declared = New-Object System.Collections.Generic.List[string]

    foreach ($cid in $CaseIds) {
        if (-not $registry.cases.ContainsKey($cid)) { $globalProblems.Add("unknown caseId '$cid' requested from producer '$Producer'"); continue }
        if ($registry.cases[$cid].producer -ne $Producer) {
            $globalProblems.Add("case $cid is produced by '$($registry.cases[$cid].producer)', not '$Producer'")
            # 仍要登记成 FAIL：签不了不等于“没这一例”，否则该 case 会静默消失。
            $declared.Add($cid)
            continue
        }
        $declared.Add($cid)
    }

    $read = Read-ProbeResultFile $ResultPath
    if (-not $read.ok) { $globalProblems.Add("probe result unusable: $($read.reasons -join ',')") }

    $legsByCase = @{}
    $caseIssue = @{}
    if ($globalProblems.Count -eq 0 -and $read.ok) {
        $payload = $read.payload
        $hasChecks = @($payload.PSObject.Properties.Name) -contains 'checks'
        $checks = @()
        if ($hasChecks) { $checks = @($payload.checks) | Where-Object { $null -ne $_ } }
        if ($checks.Count -eq 0) {
            $globalProblems.Add('probe produced zero legs: empty checks is not "no problems found"')
        } else {
            $seen = @{}
            foreach ($check in $checks) {
                $cid = [string]$check.case
                $legId = [string]$check.legId
                $legStatus = [string]$check.status
                if (-not $cid) { $globalProblems.Add('leg without a case id'); continue }
                if (-not $legsByCase.ContainsKey($cid)) { $legsByCase[$cid] = New-Object System.Collections.Generic.List[object] }
                $legsByCase[$cid].Add([ordered]@{
                    legId = $legId; status = $legStatus; required = [bool]$check.required
                    expected = [string]$check.expected; actual = [string]$check.actual; detail = [string]$check.detail
                })
                if (-not $caseIssue.ContainsKey($cid)) { $caseIssue[$cid] = New-Object System.Collections.Generic.List[string] }
                if (-not $registry.cases.ContainsKey($cid)) { $globalProblems.Add("leg '$legId' refers to unknown caseId '$cid'"); continue }
                if (-not $legId) { $caseIssue[$cid].Add('leg without legId'); continue }
                if ($script:AicStatuses -notcontains $legStatus) { $caseIssue[$cid].Add("leg $legId has unknown status '$legStatus'"); continue }
                $key = "$cid|$legId"
                if ($seen.ContainsKey($key)) { $caseIssue[$cid].Add("duplicate legId $legId") } else { $seen[$key] = $true }
                $spec = $registry.cases[$cid]
                if (($spec.requiredLegs -contains $legId) -and (@($check.PSObject.Properties.Name) -contains 'required') -and (-not $check.required)) {
                    $caseIssue[$cid].Add("probe marked registry-required leg $legId as optional")
                }
                if ($spec.requiredLegs -notcontains $legId -and $spec.optionalLegs -notcontains $legId) {
                    $caseIssue[$cid].Add("leg $legId is not declared in the registry for $cid")
                }
                if ($declared -notcontains $cid) { $globalProblems.Add("leg for case $cid which this run did not request") }
            }

            # 整体 verdict 必须与“全部腿里最严重的那个”一致：
            #   * 腿全 PASS 却写 verdict=FAIL  => 不一致（ARR-09 反例）；
            #   * 有 NOT_RUN 腿却写 verdict=PASS => 不一致（拿部分当完整）。
            $verdictProp = $payload.PSObject.Properties['verdict']
            $worstLeg = 'PASS'
            foreach ($check in $checks) {
                $legStatus = [string]$check.status
                # 可选性只认注册表：探针自己在载荷里写 required=false 不能把一条腿从 verdict 里摘掉。
                $optCase = [string]$check.case
                $optLeg = [string]$check.legId
                if ($registry.cases.ContainsKey($optCase) -and ($registry.cases[$optCase].optionalLegs -contains $optLeg)) { continue }
                if (-not $script:AicStatusSeverity.ContainsKey($legStatus)) { $worstLeg = 'FAIL'; continue }
                if ($script:AicStatusSeverity[$legStatus] -gt $script:AicStatusSeverity[$worstLeg]) { $worstLeg = $legStatus }
            }
            if (-not $verdictProp) {
                $globalProblems.Add("probe payload has no verdict field (per-leg worst is '$worstLeg')")
            } else {
                $verdict = [string]$verdictProp.Value
                if ($script:AicStatuses -notcontains $verdict) {
                    $globalProblems.Add("unknown payload verdict '$verdict'")
                } elseif ($verdict -ne $worstLeg) {
                    $globalProblems.Add("payload verdict '$verdict' disagrees with the per-leg worst '$worstLeg'")
                }
            }
            $exitProp = $payload.PSObject.Properties['exitCode']
            if ($exitProp -and ([string]$exitProp.Value) -ne '') {
                if ([int]$exitProp.Value -ne $ChildExitCode) {
                    $globalProblems.Add("payload exitCode $($exitProp.Value) disagrees with the observed child exit $ChildExitCode")
                }
            }
        }
    }

    $signed = @{}
    $passCount = 0
    foreach ($cid in $declared) {
        $spec = $registry.cases[$cid]
        $legs = @()
        if ($legsByCase.ContainsKey($cid)) { $legs = $legsByCase[$cid].ToArray() }
        $legById = @{}
        foreach ($leg in $legs) { if ($leg.legId) { $legById[$leg.legId] = $leg } }

        $worst = 'PASS'
        $reasons = New-Object System.Collections.Generic.List[string]
        foreach ($req in $spec.requiredLegs) {
            if (-not $legById.ContainsKey($req)) { $worst = 'FAIL'; $reasons.Add("missing required leg $req"); continue }
            $legStatus = $legById[$req].status
            if ($legStatus -eq 'PASS') { continue }
            if ($legStatus -eq 'SKIP') { $worst = 'FAIL'; $reasons.Add("required leg $req is SKIP"); continue }
            if (-not $script:AicStatusSeverity.ContainsKey($legStatus)) { $worst = 'FAIL'; $reasons.Add("required leg $req has unknown status"); continue }
            if ($script:AicStatusSeverity[$legStatus] -gt $script:AicStatusSeverity[$worst]) { $worst = $legStatus }
            $reasons.Add("required leg $req is $legStatus")
        }
        foreach ($leg in $legs) {
            if (-not $leg.legId) { continue }
            if ($spec.requiredLegs -contains $leg.legId) { continue }
            if ($leg.status -eq 'PASS' -or $leg.status -eq 'SKIP') { continue }
            if ($script:AicStatusSeverity.ContainsKey($leg.status) -and $script:AicStatusSeverity[$leg.status] -gt $script:AicStatusSeverity[$worst]) {
                $worst = $leg.status
            }
            $reasons.Add("optional leg $($leg.legId) is $($leg.status)")
        }
        if ($caseIssue.ContainsKey($cid) -and $caseIssue[$cid].Count -gt 0) {
            # 只有真的记下问题才升级为 FAIL；空列表（每个 case 都会预建）不能凭空把 case 判红。
            foreach ($issue in $caseIssue[$cid]) { $reasons.Add($issue) }
            if ($worst -ne 'FAIL') { $worst = 'FAIL' }
        }
        if ($globalProblems.Count -gt 0) {
            $worst = 'FAIL'
            foreach ($problem in $globalProblems) { $reasons.Add($problem) }
        }

        $script:AicCaseLegs[$cid] = $legs
        $requiredPassed = @($spec.requiredLegs | Where-Object { $legById.ContainsKey($_) -and $legById[$_].status -eq 'PASS' }).Count
        $detail = "$requiredPassed/$($spec.requiredLegs.Count) required legs PASS"
        if ($legs.Count -gt 0) { $detail += " ($($legs.Count) legs observed)" }
        if ($reasons.Count -gt 0) { $detail += '; issues: ' + (($reasons | Select-Object -Unique) -join ' | ') }

        Add-Case $cid $worst $detail $evidence | Out-Null
        $signed[$cid] = $worst
        if ($worst -eq 'PASS') { $passCount++ }
        elseif ($worst -eq 'FAIL') { Fail "probe case $cid => FAIL ($detail)" }
        # BLOCKED / NOT_RUN / SKIP 记 partial（exit 4），不冒充 failure（exit 1）：
        # 分列的目的正是让“没做”和“做错”不互相遮盖。
    }

    $allPass = ($passCount -eq $declared.Count -and $declared.Count -gt 0)
    if ($ChildExitCode -ne 0 -and $allPass) {
        $message = "probe exited $ChildExitCode but every leg reported PASS: exit code and evidence disagree"
        $globalProblems.Add($message)
        foreach ($cid in $declared) {
            Add-Case $cid 'FAIL' $message $evidence | Out-Null
            $signed[$cid] = 'FAIL'
        }
        $allPass = $false
    }
    if ($globalProblems.Count -gt 0) {
        foreach ($problem in $globalProblems) { Add-RegistryViolation $problem }
    }
    if (-not $allPass) { $script:AicIncomplete = $true }

    [ordered]@{
        ok       = [bool]($allPass -and $globalProblems.Count -eq 0)
        signed   = $signed
        problems = @($globalProblems)
        declared = @($declared)
    }
}


# --------------------------------------------------- 进程身份与递归清理 (14.3) ---

function Format-IdentityTime($Value) {
    # 统一来源、统一精度：创建与核验都走 Win32_Process.CreationDate，输出毫秒 UTC。
    # 不设 ±N 秒容差 —— 容差正是“同 exe 差 1 秒的 PID 重用”被判成本进程的缺口。
    if ($null -eq $Value -or "$Value" -eq '') { return $null }
    try { $dt = [datetime]$Value } catch { return $null }
    $dt.ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ss.fffZ')
}

function Get-IdentityMissingFields($Record) {
    $missing = New-Object System.Collections.Generic.List[string]
    if ($null -eq $Record) { $missing.Add('record'); return $missing.ToArray() }
    foreach ($field in $script:AicIdentityFields) {
        $value = $null
        if ($Record -is [System.Collections.IDictionary]) {
            if ($Record.Contains($field)) { $value = $Record[$field] }
        } else {
            $property = $Record.PSObject.Properties[$field]
            if ($property) { $value = $property.Value }
        }
        if ($null -eq $value -or "$value" -eq '') { $missing.Add($field) }
    }
    $missing.ToArray()
}

function Get-ProcessRecord {
    # 账本字段全部来自一次 CIM 读取：pid / 绝对 exe / UTC 创建时间（毫秒）/ 父身份 / runId。
    # 拿不到就如实标 identityComplete=false，绝不在清理时用当前值补造。
    param(
        [Parameter(Mandatory)][int]$ProcessId,
        [int]$Depth = 0,
        [string]$RunId = $script:RunId
    )
    $ci = Get-CimInstance -ClassName Win32_Process -Filter "ProcessId=$ProcessId" -ErrorAction SilentlyContinue
    if (-not $ci) { return $null }
    $parent = $null
    $parentPid = $null
    if ($ci.ParentProcessId) {
        $parentPid = [int]$ci.ParentProcessId
        $parent = Get-CimInstance -ClassName Win32_Process -Filter "ProcessId=$parentPid" -ErrorAction SilentlyContinue
    }
    $path = [string]$ci.ExecutablePath
    if ($path) {
        try { $path = [System.IO.Path]::GetFullPath($path) } catch { $path = '' }
    }
    $record = [ordered]@{
        pid                = [int]$ci.ProcessId
        name               = [string]$ci.Name
        path               = $path
        startTimeUtc       = (Format-IdentityTime $ci.CreationDate)
        parentPid          = $parentPid
        parentStartTimeUtc = $(if ($parent) { Format-IdentityTime $parent.CreationDate } else { $null })
        depth              = $Depth
        runId              = $RunId
        source             = 'Win32_Process.CreationDate (UTC, ms)'
        descendants        = @()
    }
    $missing = @(Get-IdentityMissingFields $record)
    $record['identityComplete'] = ($missing.Count -eq 0)
    $record['identityMissing'] = $missing
    $record
}

function Get-DescendantProcessIds {
    # 广度优先：孙进程也必须能停（AR-04）。
    param([Parameter(Mandatory)][int]$RootPid, [int]$MaxDepth = 6)
    $result = New-Object System.Collections.Generic.List[int]
    $queue = New-Object System.Collections.Queue
    $queue.Enqueue(@{ pid = $RootPid; depth = 0 })
    $seen = @{ $RootPid = $true }
    while ($queue.Count -gt 0) {
        $current = $queue.Dequeue()
        if ($current.depth -ge $MaxDepth) { continue }
        $children = @(Get-CimInstance -ClassName Win32_Process -Filter "ParentProcessId=$($current.pid)" -ErrorAction SilentlyContinue)
        foreach ($child in $children) {
            $childId = [int]$child.ProcessId
            if ($seen.ContainsKey($childId)) { continue }
            $seen[$childId] = $true
            $result.Add($childId)
            $queue.Enqueue(@{ pid = $childId; depth = $current.depth + 1 })
        }
    }
    $result.ToArray()
}

function Register-ProcessTree {
    # 在“创建时”记录整棵树的身份（编排创建或可信父生命周期观察）。清理阶段只认这份账本。
    param([Parameter(Mandatory)][int]$RootPid, [int]$MaxDepth = 6)
    $root = Get-ProcessRecord -ProcessId $RootPid -Depth 0
    if (-not $root) { return $null }
    $registered = New-Object System.Collections.Generic.List[object]
    $registered.Add($root)
    $frontier = @($root)
    for ($depth = 1; $depth -le $MaxDepth; $depth++) {
        $next = @()
        foreach ($node in $frontier) {
            $children = @(Get-CimInstance -ClassName Win32_Process -Filter "ParentProcessId=$($node.pid)" -ErrorAction SilentlyContinue)
            foreach ($child in $children) {
                $childId = [int]$child.ProcessId
                if (@($registered | Where-Object { [int]$_.pid -eq $childId }).Count -gt 0) { continue }
                $record = Get-ProcessRecord -ProcessId $childId -Depth $depth
                if (-not $record) { continue }
                $registered.Add($record)
                $next += $record
            }
        }
        if ($next.Count -eq 0) { break }
        $frontier = $next
    }
    $root['descendants'] = @($registered | Where-Object { [int]$_.pid -ne $RootPid })
    $root
}

function Test-ProcessIdentity {
    # 逐个核身份：缺字段、pid/路径/创建时间/父身份任一不符都算“这个 PID 现在不是我们创建的那个”。
    param($LedgerRecord, $CurrentRecord)
    $missing = @(Get-IdentityMissingFields $LedgerRecord)
    if ($missing.Count -gt 0) {
        return [ordered]@{ ok = $false; reason = "ledger missing required field(s): $($missing -join ',')" }
    }
    if (-not $CurrentRecord) {
        return [ordered]@{ ok = $false; reason = 'process no longer exists' }
    }
    if ([int]$LedgerRecord.pid -ne [int]$CurrentRecord.pid) {
        return [ordered]@{ ok = $false; reason = "pid mismatch ($($LedgerRecord.pid) vs $($CurrentRecord.pid))" }
    }
    $expectedPath = [string]$LedgerRecord.path
    $actualPath = [string]$CurrentRecord.path
    if (-not $actualPath) { return [ordered]@{ ok = $false; reason = 'current process has no resolvable exe path' } }
    if ($actualPath -ne $expectedPath) {
        return [ordered]@{ ok = $false; reason = "exe path differs: created '$expectedPath', now '$actualPath'" }
    }
    $expectedStart = Format-IdentityTime $LedgerRecord.startTimeUtc
    $actualStart = Format-IdentityTime $CurrentRecord.startTimeUtc
    if (-not $actualStart) { return [ordered]@{ ok = $false; reason = 'current process has no creation time' } }
    if ($expectedStart -ne $actualStart) {
        return [ordered]@{ ok = $false; reason = "creation time differs: created $expectedStart, now $actualStart (exact match required, no tolerance)" }
    }
    if ([int]$LedgerRecord.parentPid -ne [int]$CurrentRecord.parentPid) {
        return [ordered]@{ ok = $false; reason = "parent pid differs: created under $($LedgerRecord.parentPid), now $($CurrentRecord.parentPid)" }
    }
    $expectedParent = Format-IdentityTime $LedgerRecord.parentStartTimeUtc
    $actualParent = Format-IdentityTime $CurrentRecord.parentStartTimeUtc
    if (-not $actualParent) {
        # 父进程已退出：父身份此刻无法重新解析。账本仍要求记录过父身份（缺失在上一步已拒），
        # 这里退回只比 parentPid 并留痕 —— 否则“根提前退出后清理已登记后代”永远做不到。
        return [ordered]@{
            ok = $true
            reason = 'identity matches; parent already exited so only parentPid could be re-checked'
            parentVerification = 'parent-exited'
        }
    }
    if ($expectedParent -ne $actualParent) {
        return [ordered]@{ ok = $false; reason = "parent identity differs: created under $expectedParent, now $actualParent" }
    }
    [ordered]@{ ok = $true; reason = 'identity matches the creation ledger'; parentVerification = 'exact' }
}

function Stop-OwnProcessTree {
    # 只停“创建时登记过、且此刻身份完全一致”的进程；其余一律拒绝并记录，不按名字/端口批杀。
    #   * 根身份不符 => 整棵树放弃（疑似 PID 重用），一个都不停；
    #   * 已登记后代逐个重核，不符的拒绝；
    #   * 现场新出现、账本里没有的后代记为 unclaimed，不认领；
    #   * 按树深度倒序停；根提前退出也要核并停已登记后代。
    param([Parameter(Mandatory)][int]$RootPid, $LedgerRecord = $null, [int]$ExitWaitMs = 3000)
    $result = [ordered]@{
        ok               = $false
        note             = ''
        refused          = @()
        unclaimed        = @()
        stopped          = @()
        survived         = @()
        rootAlreadyExited = $false
    }
    if (-not $LedgerRecord) {
        $result.refused = @("root $RootPid has no creation ledger; refusing to stop an unowned process")
        $result.note = 'refused: no creation ledger'
        return $result
    }
    if ([int]$LedgerRecord.pid -ne $RootPid) {
        $result.refused = @("ledger pid $($LedgerRecord.pid) does not match the pid being stopped ($RootPid)")
        $result.note = 'refused: ledger/pid mismatch'
        return $result
    }
    $ledgerMissing = @(Get-IdentityMissingFields $LedgerRecord)
    if ($ledgerMissing.Count -gt 0) {
        $result.refused = @("root ledger missing required field(s): $($ledgerMissing -join ',')")
        $result.note = 'refused: incomplete creation ledger'
        return $result
    }

    $rootCurrent = Get-ProcessRecord -ProcessId $RootPid
    $rootRefused = $false
    if (-not $rootCurrent) {
        $result.rootAlreadyExited = $true
    } else {
        $verdict = Test-ProcessIdentity $LedgerRecord $rootCurrent
        if (-not $verdict.ok) {
            $result.refused = @("root $RootPid : $($verdict.reason)")
            $result.note = 'refused: root identity no longer matches the creation ledger'
            return $result
        }
    }

    $registered = @($LedgerRecord.descendants)
    $targets = New-Object System.Collections.Generic.List[object]
    foreach ($entry in $registered) {
        $current = Get-ProcessRecord -ProcessId ([int]$entry.pid)
        if (-not $current) { continue }
        $verdict = Test-ProcessIdentity $entry $current
        if (-not $verdict.ok) {
            $result.refused += "descendant $($entry.pid) : $($verdict.reason)"
            $rootRefused = $true
            continue
        }
        $targets.Add([ordered]@{ pid = [int]$entry.pid; depth = [int]$entry.depth })
    }

    if ($rootCurrent) {
        foreach ($livePid in @(Get-DescendantProcessIds -RootPid $RootPid)) {
            if (@($registered | Where-Object { [int]$_.pid -eq $livePid }).Count -eq 0) {
                $result.unclaimed += "pid $livePid appeared after registration and has no identity ledger; not claimed by the current parent link"
            }
        }
    }

    foreach ($target in ($targets | Sort-Object -Property @{ Expression = { $_.depth } } -Descending)) {
        Stop-Process -Id $target.pid -Force -ErrorAction SilentlyContinue
        $result.stopped += $target.pid
    }
    if ($rootCurrent) {
        Stop-Process -Id $RootPid -Force -ErrorAction SilentlyContinue
        $result.stopped += $RootPid
    }

    # Stop-Process 是异步的：立刻复查会把「正在退出」误判成「幸存」，让清理结论随机翻红。
    # 这里给一个有界等待（默认 3s）再判；只影响 survived/ok，不改变 stopped 的事实。
    $deadline = (Get-Date).AddMilliseconds($ExitWaitMs)
    $stillAlive = @()
    do {
        $stillAlive = @($result.stopped | Where-Object { Get-ProcessRecord -ProcessId $_ })
        if ($stillAlive.Count -eq 0) { break }
        Start-Sleep -Milliseconds 100
    } while ((Get-Date) -lt $deadline)
    $result.survived = @($stillAlive)

    $result.ok = [bool]($result.refused.Count -eq 0 -and $result.unclaimed.Count -eq 0 -and $result.survived.Count -eq 0)
    $summary = "stopped $($result.stopped.Count) pid(s)"
    if ($result.rootAlreadyExited) { $summary += '; root had already exited' }
    if ($result.refused.Count -gt 0) { $summary += "; refused $($result.refused.Count)" }
    if ($result.unclaimed.Count -gt 0) { $summary += "; unclaimed $($result.unclaimed.Count)" }
    if ($result.survived.Count -gt 0) { $summary += "; survived $($result.survived.Count)" }
    $result.note = $summary
    $result
}

# ------------------------------------------------------------- 汇总与判定 ---

function Add-GateCheck {
    # 公共检查（严格对账、证据一致性之类）不属于任何单个 case：它不能给谁加分，
    # 也不能被某个 case 的 PASS 顶掉。失败即整轮 partial + 非零，且单独留痕。
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][bool]$Ok,
        [string]$Detail = '',
        [string]$Evidence = ''
    )
    $script:AicGates += [ordered]@{
        name = $Name; ok = [bool]$Ok; detail = $Detail; evidence = $Evidence; at = (Get-Date).ToString('o')
    }
    if (-not $Ok) {
        $script:AicIncomplete = $true
        Fail "gate '$Name' failed: $Detail"
    }
    [bool]$Ok
}

function Get-CaseVerdict {
    # 整轮结论取最严重的单例结论：有 FAIL 就是 FAIL，不会被后来的 BLOCKED 冲淡。
    $statuses = @($script:AicCases | ForEach-Object { $_.status })
    if ($statuses.Count -eq 0) { return 'NOT_RUN' }
    foreach ($status in @('FAIL', 'BLOCKED', 'NOT_RUN', 'SKIP')) {
        if ($statuses -contains $status) { return $status }
    }
    'PASS'
}

function Get-AicExitCode {
    # 退出码语义（唯一的判定入口，便于离线验证）：
    #   0 = 50 例全部判完且无失败
    #   1 = 有失败（不论判没判完）
    #   4 = 部分执行（模式内未判完，或 50 例里还有没判到的）
    # 关键：single-mode 调用天生判不完其余用例，绝不能靠 exit 0 暗示「全部通过」。
    # 主信号是用例结论而不是 AicFailures 这个自由文本列表 —— 两者不同账时（Add-Case 记了
    # FAIL 但没人调 Fail）必须以 FAIL 为准，否则会把「有失败」退化成 4。
    if ((Get-CaseVerdict) -eq 'FAIL' -or @($script:AicFailures).Count -gt 0) { return 1 }
    if ($script:AicIncomplete -or -not $script:AicComplete) { return 4 }
    return 0
}

function Test-AicChildExit {
    # 子进程退出码只要求「与自报 verdict 同号」：自报 PASS 必须 0，自报非 PASS 必须非 0。
    # 不能锁死 1 —— BLOCKED 是 2、部分执行是 4，锁死 1 会把「正确的非零」判成不一致（假红）。
    param([int]$ExitCode, [string]$Verdict)

    $claimedPass = ($Verdict -eq 'PASS')
    $exitedZero = ($ExitCode -eq 0)
    $note = 'self-reported non-PASS must exit non-zero'
    if ($claimedPass) { $note = 'self-reported PASS must exit 0' }
    return [ordered]@{ ok = ($claimedPass -eq $exitedZero);
        claimedPass = $claimedPass; exitedZero = $exitedZero; note = $note }
}

function Get-ModeCoverage {
    # “这个模式该判的都判了吗”：按注册表的 modes 计算适用范围，占位不算覆盖。
    param([string]$ForMode = $script:Mode)
    $registry = Get-AicRegistry
    $applicable = @($registry.order | Where-Object { $registry.cases[$_].modes -contains $ForMode })
    $covered = @()
    foreach ($caseId in $applicable) {
        $record = @($script:AicCases | Where-Object { $_.caseId -eq $caseId })
        if ($record.Count -eq 0) { continue }
        if ($record[0].placeholder) { continue }
        $covered += $caseId
    }
    [ordered]@{
        mode          = $ForMode
        applicable    = $applicable
        applicableCount = $applicable.Count
        covered       = $covered
        missing       = @($applicable | Where-Object { $covered -notcontains $_ })
        complete      = [bool]($applicable.Count -gt 0 -and $covered.Count -eq $applicable.Count)
    }
}

function Write-CaseResults {
    $registry = $null
    $registryError = $null
    try { $registry = Get-AicRegistry } catch { $registryError = $_.Exception.Message }

    $ids = @($script:AicCases | ForEach-Object { $_.caseId })
    $missingIds = @()
    $unknownIds = @()
    if ($registry) {
        $missingIds = @($registry.order | Where-Object { $ids -notcontains $_ })
        $unknownIds = @($ids | Where-Object { $registry.order -notcontains $_ })
    }
    $coverage = $null
    if ($registry) { $coverage = Get-ModeCoverage }
    if ($coverage -and -not $coverage.complete) { $script:AicIncomplete = $true }
    # 50 例是否「判完」与模式内是否「判完」是两件事：前者决定 exit 0 能不能被读成
    # 「全部通过」。single-mode 调用天生判不完另外 46 例，必须留痕。
    $script:AicComplete = [bool]($registry -and $missingIds.Count -eq 0 -and $unknownIds.Count -eq 0)

    $summary = [ordered]@{
        runId            = $script:RunId
        mode             = $script:Mode
        generatedAt      = (Get-Date).ToString('o')
        registryId       = $(if ($registry) { $registry.registryId } else { $null })
        registryPath     = $(if ($registry) { $registry.path } else { $null })
        registryError    = $registryError
        registryTotal    = $(if ($registry) { $registry.total } else { 0 })
        caseCount        = $ids.Count
        uniqueCaseCount  = @($ids | Sort-Object -Unique).Count
        registryMissing  = $missingIds
        registryUnknown  = $unknownIds
        complete         = $script:AicComplete
        modeApplicable   = $(if ($coverage) { $coverage.applicableCount } else { 0 })
        modeCovered      = $(if ($coverage) { $coverage.covered.Count } else { 0 })
        modeMissing      = $(if ($coverage) { $coverage.missing } else { @() })
        verdict          = (Get-CaseVerdict)
        gates            = $script:AicGates
        gatesFailed      = @($script:AicGates | Where-Object { -not $_.ok }).Count
        cases            = $script:AicCases
        legs             = $script:AicCaseLegs
        superseded       = $script:AicSuperseded
        events           = $script:AicCaseEvents
        passes           = @($script:AicCases | Where-Object { $_.status -eq 'PASS' }).Count
        failures         = @($script:AicCases | Where-Object { $_.status -eq 'FAIL' }).Count
        blocked          = @($script:AicCases | Where-Object { $_.status -eq 'BLOCKED' }).Count
        notRun           = @($script:AicCases | Where-Object { $_.status -eq 'NOT_RUN' }).Count
        skipped          = @($script:AicCases | Where-Object { $_.status -eq 'SKIP' }).Count
        partial          = [bool]$script:AicIncomplete
        registryViolations = $script:AicRegistryViolations
        failuresDetail   = $script:AicFailures
    }
    Save-Json 'case-results.json' $summary | Out-Null
    $summary
}


# ------------------------- 原生调用与 git porcelain 解析（G125-T01/T02 可测载体） ----

function Invoke-NativeText([string]$FilePath, [string[]]$Arguments, [int]$TimeoutMs = 120000) {
    # 合同（G125-T02）：双流并发排空（顺序 ReadToEnd 在子进程写满另一缓冲时死锁）、
    # 显式 UTF-8 解码、限时退出 + 进程树清理、启动失败抛错而不是静默空输出。
    $psi = [System.Diagnostics.ProcessStartInfo]::new()
    $psi.FileName = $FilePath
    foreach ($a in $Arguments) { $psi.ArgumentList.Add($a) }
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.StandardOutputEncoding = [System.Text.Encoding]::UTF8
    $psi.StandardErrorEncoding = [System.Text.Encoding]::UTF8
    $psi.UseShellExecute = $false
    $p = [System.Diagnostics.Process]::Start($psi)
    $stdoutTask = $p.StandardOutput.ReadToEndAsync()
    $stderrTask = $p.StandardError.ReadToEndAsync()
    if (-not $p.WaitForExit($TimeoutMs)) {
        try { $p.Kill($true) } catch { try { $p.Kill() } catch { } }
        $p.WaitForExit(10000) | Out-Null
        return [pscustomobject]@{
            exitCode = $null; timedOut = $true
            stdout = ''; stderr = ('[invoke-native-timeout ' + $TimeoutMs + 'ms] ' + $FilePath)
        }
    }
    $stdout = $stdoutTask.GetAwaiter().GetResult()
    $stderr = $stderrTask.GetAwaiter().GetResult()
    return [pscustomobject]@{
        exitCode = $p.ExitCode; timedOut = $false
        stdout = $stdout; stderr = $stderr
    }
}


# --- 文件指纹读取：容忍被 Office / WPS / 杀软 / 索引器独占（1030 F-1） ----------
# 旧实现直接 ReadAllBytes：一个被 WPS 打开的 pptx 就让整轮 Prepare 抛异常中止，
# 五个模式全部不可用（1030 实测复现）。这里改为「重试 -> 降级」，并且降级绝不
# 折成「干净/正常」：条目带 unreadable=true + unreadableReason，树摘要用固定占位
# 参与哈希（所以「含不可读文件的树」与「全可读的同一棵树」指纹必然不同），同时把
# 降级事实记进 $script:AicHashDegradations，由 runner 汇总进 manifest 供签收核对。
if (-not (Get-Variable -Name AicHashDegradations -Scope Script -ErrorAction SilentlyContinue)) {
    $script:AicHashDegradations = [System.Collections.ArrayList]::new()
}

function Read-AicFileFingerprint {
    param(
        [Parameter(Mandatory)][string]$Path,
        [ValidateSet('Sha256', 'Base64')][string]$Mode = 'Sha256',
        [int]$Attempts = 3,
        [int]$RetryDelayMs = 200
    )
    $lastReason = $null
    for ($attempt = 1; $attempt -le $Attempts; $attempt++) {
        $stream = $null
        try {
            # 请求侧放宽共享：持有者允许读就能读；FileShare.None 的独占仍失败 -> 重试/降级
            $share = [System.IO.FileShare]::ReadWrite -bor [System.IO.FileShare]::Delete
            $stream = [System.IO.File]::Open($Path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, $share)
            if ($Mode -eq 'Base64') {
                $buffer = [System.IO.MemoryStream]::new()
                try { $stream.CopyTo($buffer); $value = [Convert]::ToBase64String($buffer.ToArray()) }
                finally { $buffer.Dispose() }
            } else {
                $sha = [System.Security.Cryptography.SHA256]::Create()
                try { $value = [BitConverter]::ToString($sha.ComputeHash($stream)).Replace('-', '').ToLowerInvariant() }
                finally { $sha.Dispose() }
            }
            return [ordered]@{ value = $value; unreadable = $false; reason = $null }
        } catch {
            $lastReason = $_.Exception.Message
            if ($attempt -lt $Attempts) { Start-Sleep -Milliseconds $RetryDelayMs }
        } finally {
            if ($stream) { $stream.Dispose() }
        }
    }
    [void]$script:AicHashDegradations.Add([ordered]@{ path = $Path; reason = $lastReason; mode = $Mode })
    return [ordered]@{ value = $null; unreadable = $true; reason = $lastReason }
}

function ConvertFrom-AicPorcelain([string]$RepoRoot, [string]$StatusOutput) {
    # porcelain 逐记录解析：按行切分（整块字符串曾被当成一条路径，dirtyCount 恒 1）。
    # rename 记录 "R  old -> new" 拆出 previousPath；目录记 treeSha256、文件记 sha256。
    $entries = @()
    $lines = @(($StatusOutput -split "`r?`n") | Where-Object { $_ -and $_.Trim().Length -gt 0 })
    foreach ($line in $lines) {
        if ($line.Length -lt 4) { continue }
        $statusCode = $line.Substring(0, 2)
        $body = $line.Substring(3)
        $previousPath = $null
        if ($statusCode -match '^R' -and $body -match '^(.*) -> (.*)$') {
            $previousPath = $Matches[1].Trim().Trim('"')
            $relative = $Matches[2].Trim().Trim('"')
        } else {
            $relative = $body.Trim().Trim('"')
        }
        if (-not $relative) { continue }
        # 路径规范化：porcelain 的未跟踪目录带尾斜杠（"dir/"），-LiteralPath 对尾斜杠
        # 静默枚举失败会让树哈希取到 null（G125-T01 反例实测）
        $absolute = (Join-Path $RepoRoot $relative).TrimEnd('\', '/')
        $entry = [ordered]@{
            status = $statusCode.Trim()
            path   = $relative
            kind   = if (Test-Path -LiteralPath $absolute -PathType Container) { 'directory' } else { 'file' }
            sha256 = $null
        }
        if ($previousPath) { $entry['previousPath'] = $previousPath }
        if ($entry.kind -eq 'file' -and (Test-Path -LiteralPath $absolute -PathType Leaf)) {
            # 删除记录的文件已不在盘上：sha256 留空、状态 D 足以核对（G125-T01）
            $fingerprint = Read-AicFileFingerprint -Path $absolute -Mode 'Sha256'
            $entry['sha256'] = $fingerprint.value
            if ($fingerprint.unreadable) {
                $entry['unreadable'] = $true
                $entry['unreadableReason'] = $fingerprint.reason
            }
        } elseif ($entry.kind -eq 'file') {
            $entry['sha256'] = $null
        } else {
            # 树摘要：相对路径 + base64 内容拼接后一次 ComputeHash（空树也有确定值，无 null Hash）
            # 不可读文件用 "UNREADABLE:<bytes>" 占位：不进内容、也不冒充可读，指纹仍随内容/大小变化。
            $unreadableInTree = 0
            $treeParts = foreach ($file in (Get-ChildItem -LiteralPath $absolute -Recurse -File -ErrorAction SilentlyContinue |
                    Sort-Object FullName)) {
                $rel = $file.FullName.Substring($absolute.Length)
                $fingerprint = Read-AicFileFingerprint -Path $file.FullName -Mode 'Base64'
                if ($fingerprint.unreadable) {
                    $unreadableInTree++
                    "$rel`nUNREADABLE:$($file.Length)`n"
                } else {
                    "$rel`n$($fingerprint.value)`n"
                }
            }
            $treeInput = ($treeParts -join '')
            $treeSha = [System.Security.Cryptography.SHA256]::Create()
            try {
                $treeBytes = [Text.Encoding]::UTF8.GetBytes($treeInput)
                $entry['treeSha256'] = [BitConverter]::ToString($treeSha.ComputeHash($treeBytes)).Replace('-', '').ToLowerInvariant()
            } finally { $treeSha.Dispose() }
            if ($unreadableInTree -gt 0) {
                $entry['treeSha256Degraded'] = $true
                $entry['unreadableCount'] = $unreadableInTree
            }
        }
        $entries += $entry
    }
    return ,$entries
}
