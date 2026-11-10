#Requires -Version 7.0
<#
观测窗口的宿主电源保护（P05 / P06 两条线共用，dot-source 使用）。

背景：otelcol-contrib 0.156.0 是本机 394 MB 的 Go 二进制，启动时要在单核上跑满约
1.1–1.9 CPU 秒才写出第一行日志并绑定端口。若窗口运行期间宿主进入 Modern Standby
（connected standby，System 日志 Microsoft-Windows-Kernel-Power 506 进入 / 507 退出），
桌面进程会被挂起或压到极低份额，表现为「PID 还在、日志 0 字节、端口永不监听」，
而不是启动失败（与「二进制慢」是两类问题）。

本文件只做两件事，不改 collector 配置、不放松就绪判据、不延长超时：
  1) 窗口期持 SetThreadExecutionState(ES_CONTINUOUS|ES_SYSTEM_REQUIRED)，阻止系统进入 Standby；
  2) 读 Kernel-Power 506/507，给出与窗口重叠的 Standby 区间，供失败归因。
#>

if (-not ('ObsHostPower' -as [type])) {
  Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class ObsHostPower {
  // 返回 IntPtr：DWORD 0x80000000 在 PowerShell 里会被转成有符号 Int32，
  // 直接声明 uint 再强转 UInt32 会抛 "too large or too small for a UInt32"。
  [DllImport("kernel32.dll", SetLastError = true)]
  public static extern IntPtr SetThreadExecutionState(uint esFlags);
}
'@
}

$script:ObsKeepAwake = $null

function Enter-ObservabilityKeepAwake {
  # 0x80000000 = ES_CONTINUOUS，0x00000001 = ES_SYSTEM_REQUIRED。
  # 返回值是上一次的执行状态；0 表示调用失败（未登记请求）。
  param([string]$Reason = 'observability-window')
  if (-not $script:ObsKeepAwake) {
    $script:ObsKeepAwake = [ordered]@{
      held = $false; reason = $Reason; pid = $PID; flags = 'ES_CONTINUOUS|ES_SYSTEM_REQUIRED'
      enteredAt = $null; exitedAt = $null; apiReturn = $null; error = $null; systemRequests = @()
    }
  }
  if ($script:ObsKeepAwake.held) { return $script:ObsKeepAwake }
  try {
    # ES_CONTINUOUS(0x80000000) | ES_SYSTEM_REQUIRED(0x00000001)
    # 注意：PowerShell 的 0x80000001 字面量会退化成 Int32(-2147483647)，再转 UInt32 会抛
    # "Value was either too large or too small for a UInt32"，因此这里直接写十进制值。
    $previous = [ObsHostPower]::SetThreadExecutionState([uint32]2147483649)
    $previousRaw = $previous.ToInt64()
    $script:ObsKeepAwake.apiReturn = $previousRaw
    $script:ObsKeepAwake.held = ($previousRaw -ne 0)
    if (-not $script:ObsKeepAwake.held) { $script:ObsKeepAwake.error = 'SetThreadExecutionState returned 0' }
    $script:ObsKeepAwake.enteredAt = (Get-Date).ToUniversalTime().ToString('o')
    $script:ObsKeepAwake.systemRequests = @(Get-ObservabilityPowerRequests)
  } catch {
    $script:ObsKeepAwake.error = $_.Exception.Message
  }
  return $script:ObsKeepAwake
}

function Exit-ObservabilityKeepAwake {
  # 只清 ES_SYSTEM_REQUIRED：用 ES_CONTINUOUS 单独调用，避免影响其他电源请求。
  if (-not $script:ObsKeepAwake) { return $null }
  try {
    # 只保留 ES_CONTINUOUS(0x80000000)，清掉 ES_SYSTEM_REQUIRED；同样用十进制避免 Int32 退化。
    $null = [ObsHostPower]::SetThreadExecutionState([uint32]2147483648)
    $script:ObsKeepAwake.held = $false
    $script:ObsKeepAwake.exitedAt = (Get-Date).ToUniversalTime().ToString('o')
  } catch {
    $script:ObsKeepAwake.error = $_.Exception.Message
  }
  return $script:ObsKeepAwake
}

function Get-ObservabilityPowerRequests {
  # powercfg /requests 的输出随系统语言本地化；这里保留原始行，交由报告侧判读，
  # 不做本地化文本解析（避免把中文/英文标题写死成判据）。
  try { return @(& powercfg.exe /requests 2>$null) } catch { return @() }
}

function Get-ObservabilityStandbyOverlaps {
  param(
    [Parameter(Mandatory)][datetime]$Since,
    [datetime]$Until = (Get-Date),
    [int]$MaxEvents = 200
  )
  $sinceUtc = $Since.ToUniversalTime()
  $untilUtc = $Until.ToUniversalTime()
  $events = @()
  try {
    $events = @(Get-WinEvent -FilterHashtable @{
        LogName = 'System'; ProviderName = 'Microsoft-Windows-Kernel-Power'; Id = @(506, 507)
      } -MaxEvents $MaxEvents -ErrorAction SilentlyContinue |
        Sort-Object TimeCreated |
        ForEach-Object { [pscustomobject]@{ id = [int]$_.Id; timeUtc = $_.TimeCreated.ToUniversalTime() } })
  } catch {
    return [ordered]@{
      since = $sinceUtc.ToString('o'); until = $untilUtc.ToString('o'); overlapSeconds = 0
      overlaps = @(); eventsScanned = 0; error = $_.Exception.Message
    }
  }
  $intervals = New-Object System.Collections.Generic.List[object]
  $opened = $null
  foreach ($ev in $events) {
    if ($ev.id -eq 506) { $opened = $ev.timeUtc; continue }
    if ($ev.id -eq 507 -and $opened) {
      $intervals.Add([pscustomobject]@{ startUtc = $opened; endUtc = $ev.timeUtc }) | Out-Null
      $opened = $null
    }
  }
  if ($opened) { $intervals.Add([pscustomobject]@{ startUtc = $opened; endUtc = $null }) | Out-Null }
  $rows = New-Object System.Collections.Generic.List[object]
  $total = 0.0
  foreach ($iv in $intervals) {
    $end = $(if ($iv.endUtc) { $iv.endUtc } else { $untilUtc })
    $start = $(if ($iv.startUtc -gt $sinceUtc) { $iv.startUtc } else { $sinceUtc })
    $stop = $(if ($end -lt $untilUtc) { $end } else { $untilUtc })
    if ($stop -le $start) { continue }
    $seconds = [math]::Round(($stop - $start).TotalSeconds, 1)
    $total += $seconds
    $rows.Add([ordered]@{
        standbyStartUtc = $iv.startUtc.ToString('o')
        standbyEndUtc = $(if ($iv.endUtc) { $iv.endUtc.ToString('o') } else { $null })
        overlapStartUtc = $start.ToString('o')
        overlapEndUtc = $stop.ToString('o')
        overlapSeconds = $seconds
        stillInStandby = (-not $iv.endUtc)
      }) | Out-Null
  }
  return [ordered]@{
    since = $sinceUtc.ToString('o'); until = $untilUtc.ToString('o')
    overlapSeconds = [math]::Round($total, 1); overlaps = $rows.ToArray()
    eventsScanned = $events.Count; error = $null
  }
}
