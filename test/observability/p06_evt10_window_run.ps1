# P06 / EVT-10 投前 SQL 与四层诊断窗口：资源门 -> driver -> 基线自校验。
# 原生 oracle 须接入逐轮独立冻结、运行锁内的读前检查和真实双路转换。
# 来源未齐时默认挂起；显式诊断仍按既有资源门运行。
param(
  [string]$ReleaseId = 'jiuwen-p06d-1106-20261106-052500',
  [int]$Rounds = 5,
  # 资源门：低于任一阈值直接 STOP，不凑。
  [int]$MinFreeMemoryMb = 2500,
  [int]$MinFreeDiskGb = 5,
  [string]$Tag = 'evt10',
  # 单轮探针可放大此值（如 180）来区分「60 秒不够」和「永远不会监听」；默认与既有轮次一致。
  [int]$LayerReadySeconds = 60,
  [switch]$DiagnosticPreSql,
  # 保留旧参数用于明确拒绝只有 spec 路径的调用。
  [string]$SpecPath = ''
)
$ErrorActionPreference = 'Stop'
if (-not [string]::IsNullOrWhiteSpace($SpecPath)) {
  Write-Output 'EVT10_STOP=legacy-spec-path-rejected oracle=NOT_RUN'
  exit 2
}
if (-not $DiagnosticPreSql) {
  Write-Output 'EVT10_STOP=WAITING_SOURCE oracle=NOT_RUN reason=independent-round-inputs-required'
  exit 2
}
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$runRoot = Join-Path $repo 'tmp/test/p06c-round'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$outRoot = Join-Path $repo ('tmp/test/evt10-window/' + $Tag + '-' + $stamp)
$ports = @(19090, 19091, 16379, 14318, 14320, 19319, 19321, 18201, 19299, 18099)

. (Join-Path $repo 'test/observability/p06_evt10_capture.ps1')
# 宿主电源保护：窗口期阻止 Modern Standby，并记录 Standby 与窗口的重叠区间（失败归因用）。
. (Join-Path $repo 'scripts/observability/observability-host-power.ps1')

function Get-PortListening([int]$Port) {
  $client = $null
  try {
    $client = [System.Net.Sockets.TcpClient]::new()
    return $client.ConnectAsync('127.0.0.1', $Port).Wait(200)
  } catch {
    return $false
  } finally {
    if ($client) { $client.Dispose() }
  }
}

function Write-Json([string]$Path, $Object) {
  [System.IO.File]::WriteAllText($Path, (ConvertTo-Json -InputObject $Object -Depth 8), [System.Text.UTF8Encoding]::new($false))
}

# ---- 资源门 ----
$gateProblems = New-Object System.Collections.Generic.List[string]
$os = Get-CimInstance Win32_OperatingSystem
$memFreeMb = [int]($os.FreePhysicalMemory / 1KB)
if ($memFreeMb -lt $MinFreeMemoryMb) { $gateProblems.Add('memory-low:' + $memFreeMb + 'MB<' + $MinFreeMemoryMb + 'MB') }
$diskFreeGb = (Get-PSDrive D).Free / 1GB
if ($diskFreeGb -lt $MinFreeDiskGb) { $gateProblems.Add(('disk-low:{0:N2}GB<{1}GB' -f $diskFreeGb, $MinFreeDiskGb)) }
foreach ($p in $ports) {
  if (Get-PortListening $p) { $gateProblems.Add('port-occupied:' + $p) }
}
$manifestPath = Join-Path $repo ('tmp/test/releases/' + $ReleaseId + '/manifest.json')
if (-not (Test-Path -LiteralPath $manifestPath)) { $gateProblems.Add('release-manifest-missing:' + $ReleaseId) }

$gate = [ordered]@{
  checkedAt = (Get-Date).ToUniversalTime().ToString('o')
  memoryFreeMb = $memFreeMb
  minMemoryMb = $MinFreeMemoryMb
  diskFreeGb = [Math]::Round($diskFreeGb, 2)
  minDiskGb = $MinFreeDiskGb
  portsProbed = $ports
  portsFree = (@($gateProblems | Where-Object { $_ -like 'port-*' }).Count -eq 0)
  releaseManifest = $manifestPath
  mode = 'diagnostic-pre-sql'
  problems = $gateProblems.ToArray()
  verdict = if ($gateProblems.Count -eq 0) { 'PASS' } else { 'STOP' }
}

New-Item -ItemType Directory -Path $outRoot | Out-Null
Write-Json (Join-Path $outRoot 'resource-gate.json') $gate
if ($gate.verdict -ne 'PASS') {
  Write-Output ('EVT10_STOP=' + (@($gateProblems) -join ';'))
  Write-Json (Join-Path $outRoot 'window-result.json') ([ordered]@{ state = 'STOPPED'; stage = 'resource-gate'; gate = $gate; rounds = @(); oracle = [ordered]@{ verdict = 'NOT_RUN'; reason = 'resource-gate-blocked' } })
  exit 2
}

$tempDir = Join-Path $outRoot 'ps-temp'
New-Item -ItemType Directory -Path $tempDir | Out-Null
$env:TEMP = $tempDir
$env:TMP = $tempDir

# 窗口期阻止 Modern Standby：Standby 会挂起/压缩桌面进程，collector 会「活着但不绑定端口」。
$keepAwake = Enter-ObservabilityKeepAwake -Reason 'p06-evt10-window'

# ---- 五轮 driver（每轮带 -PreSqlSnapshot） ----
# 资源合同要求 run 根目录必须已存在（driver 不连带建父层）；此前清理已把该目录整体删掉，这里显式重建。
if (-not (Test-Path -LiteralPath $runRoot)) { New-Item -ItemType Directory -Path $runRoot | Out-Null }
$windowStart = Get-Date
$roundsLog = New-Object System.Collections.Generic.List[object]
$roundIndex = 0
foreach ($round in 1..$Rounds) {
  $roundIndex++
  $runId = ('p06-evt10-' + $Tag + '-r' + $roundIndex + '-' + $stamp)
  $driverLog = Join-Path $outRoot ('r' + $roundIndex + '-driver.log')
  Write-Output ('ROUND_BEGIN=' + $roundIndex + '/' + $Rounds + ' runId=' + $runId)
  $output = & pwsh -NoProfile -File (Join-Path $repo 'test/observability/p06_c_round_driver.ps1') `
    -ReleaseId $ReleaseId -RunId $runId -PreSqlSnapshot -LayerReadyTimeoutSeconds $LayerReadySeconds 2>&1 | Out-String
  $driverExit = $LASTEXITCODE
  [System.IO.File]::WriteAllText($driverLog, $output, [System.Text.UTF8Encoding]::new($false))
  $runDir = Join-Path $runRoot $runId
  $snap = $null
  if (Test-Path -LiteralPath $runDir) { $snap = Assert-P06PreSqlSnapshot -RunDir $runDir -RunId $runId }
  $preSqlLine = @($output -split "`n" | Where-Object { $_ -match '^PRE_SQL=' } | Select-Object -First 1)
  $preSqlSwitchLine = @($output -split "`n" | Where-Object { $_ -match '^PRE_SQL_SWITCH=' } | Select-Object -First 1)
  $preSqlPointLine = @($output -split "`n" | Where-Object { $_ -match '^PRE_SQL_POINT=' } | Select-Object -First 1)
  $entry = [ordered]@{
    round = $roundIndex
    runId = $runId
    driverExit = [int]$driverExit
    preSqlSwitch = [string]$preSqlSwitchLine
    preSqlPoint = [string]$preSqlPointLine
    # enter/done/skipped 全部落盘：只看 enter 只能证明到了插入点，看不到快照函数是否返回。
    preSqlPointLines = @($output -split "`n" | Where-Object { $_ -match '^PRE_SQL_POINT=' })
    preSqlLine = [string]$preSqlLine
    preSqlVerdict = if ($snap) { $snap.Verdict } else { 'RED' }
    preSqlReason = if ($snap) { $snap.Reason } else { 'run-dir-missing' }
    preSqlDetail = if ($snap) { $snap.Detail } else { '' }
    runDir = $runDir
    driverLog = $driverLog
  }
  $roundsLog.Add($entry) | Out-Null
  Write-Output ('ROUND_END=' + $roundIndex + ' exit=' + $driverExit + ' preSql=' + $entry.preSqlVerdict + '/' + $entry.preSqlReason)
  if ($driverExit -ne 0) { break }
}

$elapsedSeconds = [Math]::Round(((Get-Date) - $windowStart).TotalSeconds, 1)

$oracle = [ordered]@{ verdict = 'NOT_RUN'; reason = 'diagnostic-pre-sql'; rounds = @() }

$preSqlPass = @($roundsLog | Where-Object { $_.preSqlVerdict -eq 'PASS' }).Count
$standbyOverlaps = Get-ObservabilityStandbyOverlaps -Since $windowStart -Until (Get-Date)
$keepAwake = Exit-ObservabilityKeepAwake
$state = if (@($roundsLog | Where-Object { $_.driverExit -ne 0 }).Count -gt 0 -or @($roundsLog | Where-Object { $_.preSqlVerdict -ne 'PASS' }).Count -gt 0) { 'FAIL' } else { 'NOT_RUN' }

$result = [ordered]@{
  state = $state
  releaseId = $ReleaseId
  roundsRequested = $Rounds
  roundsCompleted = $roundsLog.Count
  preSqlPass = $preSqlPass
  elapsedSeconds = $elapsedSeconds
  layerReadySeconds = $LayerReadySeconds
  keepAwake = $keepAwake
  hostStandbyOverlaps = $standbyOverlaps
  startedAt = $windowStart.ToUniversalTime().ToString('o')
  gate = $gate
  rounds = $roundsLog.ToArray()
  oracle = $oracle
  memoryFreeMbAfter = [int]((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1KB)
  diskFreeGbAfter = [Math]::Round(((Get-PSDrive D).Free / 1GB), 2)
}
Write-Json (Join-Path $outRoot 'window-result.json') $result
Write-Output ('EVT10_WINDOW=' + $state + ' preSql=' + $preSqlPass + '/' + $Rounds + ' oracle=' + $oracle.verdict + '/' + $oracle.reason + ' elapsed=' + $elapsedSeconds + 's')
if ($state -eq 'NOT_RUN') { exit 0 } else { exit 1 }
