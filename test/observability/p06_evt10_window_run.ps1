# P06 / EVT-10 开窗一键执行：资源门 -> 五轮 driver（带投前 SQL 基线）-> 基线自校验 -> oracle 判定。
# 资源门不满足时直接 STOP，不创建目录、不启动任何进程。
# 中间产物一律落 D 盘工作树 tmp；C 盘只剩 1.5 GB，本脚本不写 C 盘（TEMP/TMP 亦重定向到 D）。
param(
  [string]$ReleaseId = 'jiuwen-p06d-1106-20261106-052500',
  [int]$Rounds = 5,
  # 资源门：低于任一阈值直接 STOP，不凑。
  [int]$MinFreeMemoryMb = 2500,
  [int]$MinFreeDiskGb = 5,
  [string]$Tag = 'evt10',
  # 单轮探针可放大此值（如 180）来区分「60 秒不够」和「永远不会监听」；默认与既有轮次一致。
  [int]$LayerReadySeconds = 60,
  # oracle 三段式输入：spec 必须已冻结；platform/source 按 <runId>-platform.json / <runId>-source.json 约定。
  [string]$SpecPath = '',
  [string]$HarnessPath = 'D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101/test/observability/jiuwen_evt10_span_oracle.py',
  [string]$PythonExe = ''
)
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$runRoot = Join-Path $repo 'tmp/test/p06c-round'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$outRoot = Join-Path $repo ('tmp/test/evt10-window/' + $Tag + '-' + $stamp)
$ports = @(19090, 19091, 16379, 14318, 14320, 19319, 19321, 18201, 19299, 18099)

. (Join-Path $repo 'test/observability/p06_evt10_capture.ps1')
# 宿主电源保护：窗口期阻止 Modern Standby，并记录 Standby 与窗口的重叠区间（失败归因用）。
. (Join-Path $repo 'scripts/observability/observability-host-power.ps1')

# C 盘只有 1.5 GB：把本进程与其所有子进程的临时目录指向 D 盘工作树。
$tempDir = Join-Path $repo 'tmp/ps-temp'
if (-not (Test-Path -LiteralPath $tempDir)) { New-Item -ItemType Directory -Path $tempDir | Out-Null }
$env:TEMP = $tempDir
$env:TMP = $tempDir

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
$specPresent = (-not [string]::IsNullOrWhiteSpace($SpecPath)) -and (Test-Path -LiteralPath $SpecPath)
$harnessPresent = Test-Path -LiteralPath $HarnessPath
if (-not $harnessPresent) { $gateProblems.Add('harness-missing') }

$gate = [ordered]@{
  checkedAt = (Get-Date).ToUniversalTime().ToString('o')
  memoryFreeMb = $memFreeMb
  minMemoryMb = $MinFreeMemoryMb
  diskFreeGb = [Math]::Round($diskFreeGb, 2)
  minDiskGb = $MinFreeDiskGb
  portsProbed = $ports
  portsFree = (@($gateProblems | Where-Object { $_ -like 'port-*' }).Count -eq 0)
  releaseManifest = $manifestPath
  specPath = $SpecPath
  specPresent = $specPresent
  harnessPresent = $harnessPresent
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

# ---- oracle 三段式：spec 未冻结或 platform/source 缺件一律 NOT_RUN，不凑 ----
$oracle = [ordered]@{ verdict = 'NOT_RUN'; reason = ''; rounds = @() }
if (-not $specPresent) {
  $oracle.reason = 'spec-missing'
} elseif (-not $harnessPresent) {
  $oracle.reason = 'harness-missing'
} else {
  $python = if ([string]::IsNullOrWhiteSpace($PythonExe)) { (Get-Command python).Source } else { $PythonExe }
  $receiptDir = Join-Path $outRoot 'oracle'
  New-Item -ItemType Directory -Path $receiptDir -Force | Out-Null
  $oracleRounds = New-Object System.Collections.Generic.List[object]
  foreach ($item in $roundsLog) {
    if ($item.driverExit -ne 0) { $oracleRounds.Add([ordered]@{ runId = $item.runId; verdict = 'NOT_RUN'; reason = 'driver-failed' }) | Out-Null; continue }
    $platform = Join-Path $item.runDir ($item.runId + '-platform.json')
    $source = Join-Path $item.runDir ($item.runId + '-source.json')
    if (-not (Test-Path -LiteralPath $platform) -or -not (Test-Path -LiteralPath $source)) {
      $oracleRounds.Add([ordered]@{ runId = $item.runId; verdict = 'NOT_RUN'; reason = $(if (-not (Test-Path -LiteralPath $platform)) { 'platform-rows-missing' } else { 'source-rows-missing' }) }) | Out-Null
      continue
    }
    $receipt = Join-Path $receiptDir ($item.runId + '-freeze.json')
    $null = New-P06OracleFreezeReceipt -SpecPath $SpecPath -ManifestPath $manifestPath -ReceiptPath $receipt
    $outputPath = Join-Path $receiptDir ($item.runId + '-oracle-verdicts.json')
    $call = Invoke-P06Evt10Oracle -ReceiptPath $receipt -PlatformPath $platform -SourcePath $source -OutputPath $outputPath -PythonExe $python -HarnessPath $HarnessPath
    $oracleRounds.Add([ordered]@{ runId = $item.runId; verdict = $call.Verdict; reason = $call.Reason; detail = $call.Detail; output = $outputPath }) | Out-Null
  }
  $oracle.rounds = $oracleRounds.ToArray()
  $oracle.verdict = if (@($oracleRounds | Where-Object { $_.verdict -eq 'PASS' }).Count -eq $Rounds -and $oracleRounds.Count -eq $Rounds) { 'PASS' } elseif (@($oracleRounds | Where-Object { $_.verdict -eq 'RED' }).Count -gt 0) { 'RED' } else { 'NOT_RUN' }
  $oracle.reason = if ($oracle.verdict -eq 'PASS') { 'ok' } else { 'evidence-incomplete' }
}

$preSqlPass = @($roundsLog | Where-Object { $_.preSqlVerdict -eq 'PASS' }).Count
$standbyOverlaps = Get-ObservabilityStandbyOverlaps -Since $windowStart -Until (Get-Date)
$keepAwake = Exit-ObservabilityKeepAwake
$state = if ($roundsLog.Count -eq $Rounds -and $preSqlPass -eq $Rounds -and $oracle.verdict -eq 'PASS') { 'PASS' } elseif (@($roundsLog | Where-Object { $_.driverExit -ne 0 }).Count -gt 0 -or @($roundsLog | Where-Object { $_.preSqlVerdict -ne 'PASS' }).Count -gt 0) { 'FAIL' } else { 'NOT_RUN' }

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
if ($state -eq 'PASS') { exit 0 } elseif ($state -eq 'NOT_RUN') { exit 0 } else { exit 1 }
