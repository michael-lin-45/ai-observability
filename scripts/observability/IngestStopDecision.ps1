# 终止决策：把「能不能停这个进程」从启动/停止脚本里抽出来，做成可单测的纯逻辑。
# 设计依据：docs/specs/observability/design/81 §4.3、审核反馈 1023（PID 复用窗口）
#
# 约定：
#   * 本模块不终止任何进程，只返回决策，便于合同测试；
#   * 调用方负责在真正 Stop-Process 之前用同一份现场值再问一次。

$ErrorActionPreference = 'Stop'

function Get-IngestLiveProcessSnapshot {
    <#
    读取现场快照：路径、启动时间（UTC）、进程名。
    进程不存在或关键字段不可读时返回 $null，由决策函数判为不可终止。
    #>
    param([Parameter(Mandatory = $true)][int]$ProcessId)

    $proc = Get-Process -Id $ProcessId -ErrorAction SilentlyContinue
    if ($null -eq $proc) { return $null }

    $path = $null
    try { $path = $proc.Path } catch { $path = $null }
    $startUtc = $null
    try { $startUtc = $proc.StartTime.ToUniversalTime() } catch { $startUtc = $null }

    return [pscustomobject]@{
        Pid          = $ProcessId
        Path         = $path
        StartTimeUtc = $startUtc
        ProcessName  = $proc.ProcessName
    }
}

function Test-IngestStopDecision {
    <#
    判定是否允许终止。返回对象：
        Allow  = $true/$false
        Reason = 机器可读原因码
        Detail = 安全描述（不含秘密）

    规则（严格优先）：
      1. 进程不存在                 -> not-found（Allow=false，无需终止）
      2. 无身份记录                 -> identity-missing（一律拒停）
         没有身份就无从证明「它就是核准过的那个进程」；仅按进程名匹配等于退回盲杀。
      3. 有身份记录：
         a. 身份缺路径             -> identity-missing-path
         b. 现场路径不可读         -> live-path-unreadable
         c. 路径不一致             -> path-mismatch（疑似 PID 复用）
         d. 启动时间不可比对       -> starttime-unreadable
         e. 漂移 > MaxDrift        -> starttime-mismatch（疑似 PID 复用）
         f. 全部通过               -> allow-verified
    #>
    param(
        [Parameter(Mandatory = $true)][int]$ProcessId,
        $Identity = $null,
        [double]$MaxDriftSeconds = 2.0
    )

    $live = Get-IngestLiveProcessSnapshot -ProcessId $ProcessId
    if ($null -eq $live) {
        return [pscustomobject]@{ Allow = $false; Reason = 'not-found'; Detail = "pid=$ProcessId 已不存在" }
    }

    if ($null -eq $Identity) {
        return [pscustomobject]@{ Allow = $false; Reason = 'identity-missing'; Detail = "pid=$ProcessId 无身份记录，不予终止" }
    }

    $expPath = [string]$Identity.path
    if ([string]::IsNullOrWhiteSpace($expPath)) {
        return [pscustomobject]@{ Allow = $false; Reason = 'identity-missing-path'; Detail = "pid=$ProcessId 身份记录缺路径" }
    }
    if ([string]::IsNullOrWhiteSpace($live.Path)) {
        return [pscustomobject]@{ Allow = $false; Reason = 'live-path-unreadable'; Detail = "pid=$ProcessId 现场路径不可读" }
    }
    if (-not [string]::Equals($live.Path, $expPath, [System.StringComparison]::OrdinalIgnoreCase)) {
        return [pscustomobject]@{ Allow = $false; Reason = 'path-mismatch'; Detail = "pid=$ProcessId 路径不符（疑似 PID 复用）" }
    }

    # 字段统一：预检产出 StartTime（DateTime），状态文件产出 startUtc（ISO 字符串），两者都要能读
    $rawStart = $null
    if ($null -ne $Identity.startUtc) { $rawStart = $Identity.startUtc }
    elseif ($null -ne $Identity.StartTime) { $rawStart = $Identity.StartTime }
    $expStart = $null
    try { $expStart = ([datetime]$rawStart).ToUniversalTime() } catch { $expStart = $null }
    if ($null -eq $expStart -or $null -eq $live.StartTimeUtc) {
        return [pscustomobject]@{ Allow = $false; Reason = 'starttime-unreadable'; Detail = "pid=$ProcessId 启动时间不可比对" }
    }
    $drift = [math]::Abs(($live.StartTimeUtc - $expStart).TotalSeconds)
    if ($drift -gt $MaxDriftSeconds) {
        return [pscustomobject]@{ Allow = $false; Reason = 'starttime-mismatch'; Detail = "pid=$ProcessId 启动时间漂移 $([int]$drift)s（疑似 PID 复用）" }
    }

    return [pscustomobject]@{ Allow = $true; Reason = 'allow-verified'; Detail = "pid=$ProcessId 身份核验通过" }
}
