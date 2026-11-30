#Requires -Version 7.0
<#
.SYNOPSIS
  为手工验收启动或停止隔离的 Jiuwen 栈，并在结束后保持进程运行。
.DESCRIPTION
  -WorkflowBank 选择 1119 手机银行组合；省略时沿用下述 Swarm 手工栈。
  拉起：观测后端、观测界面、本机 Collector、确定性本地模型、事件代理、
  Swarm 后端（jiuwenswarm.app）、Swarm 原界面。
  不启动、不停止 Spring AI（8080）与手机银行 UI（5173）。观测平台使用与标准栈相同的默认端口
  （9090/9092/8765），两栈因此互斥，不能同时运行。
  端口被占用时直接退出，不杀占用者。停止时只结束本脚本记下的进程，并且核对进程路径与启动时间。
  观测账号库固定保留。Swarm 工作区每轮使用 tmp/test/jiuwen-task6 下的新目录，旧目录保留。
  观测库与标准栈共用 observability/backend/data/observability（2026-10-09 统一），账号写入该库后可反复登录。
  只有空库第一次启动才生成口令，并写到同目录的 accounts.local.txt（该目录已被 git 忽略）。
  库里已有账号时，不再读取环境变量，也不重置口令。
  Swarm 工作区仍每轮换新目录。明文口令不写入仓库，也不写入 manual-current.json。
.PARAMETER Action
  start、stop、restart 或只读 status。默认 restart。
.PARAMETER Scenario
  normal、failure、cancel、sample0。决定本地模型行为。sample0 会把采样率设为 0。
.EXAMPLE
  pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart -Scenario normal
.EXAMPLE
  pwsh -File scripts/observability/restart-jiuwen-manual-stack.ps1 -WorkflowBank -Action start
#>
param(
  [ValidateSet('start', 'stop', 'restart', 'status', 'preflight')][string]$Action = 'restart',
  [ValidateSet('normal', 'failure', 'cancel', 'sample0')][string]$Scenario = 'normal',
  [ValidateRange(0.0, 1.0)][double]$SampleRate = 1.0,
  [int]$BackendPort = 9090,
  [int]$UiPort = 8765,
  [string]$SwarmRoot = 'D:/GitHub/jiuwenswarm',
  [switch]$CaptureMetrics,
  [switch]$CaptureContext,
  [switch]$IncrementalBuild,
  [string]$StatePath = '',
  [switch]$WorkflowBank,
  [string]$CandidateManifest
)

if ($WorkflowBank) {
  foreach ($name in @('Scenario', 'SampleRate', 'BackendPort', 'UiPort', 'SwarmRoot',
      'CaptureMetrics', 'CaptureContext', 'IncrementalBuild', 'StatePath')) {
    if ($PSBoundParameters.ContainsKey($name)) { throw "-$name 只用于 Swarm 手工栈。" }
  }
  $pwshPath = (Get-Command pwsh.exe -ErrorAction Stop).Source
  & $pwshPath -File (Join-Path $PSScriptRoot 'start-jiuwen-workflow-bank-manual.ps1') -Action $Action -CandidateManifest $CandidateManifest
  exit $LASTEXITCODE
}
if ($Action -eq 'preflight') { throw '-Action preflight 需搭配 -WorkflowBank。' }
if ($CandidateManifest) { throw '-CandidateManifest 需搭配 -WorkflowBank。' }

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$ownedTask6 = [System.IO.Path]::GetFullPath((Join-Path $repoRoot 'tmp/test/jiuwen-task6'))
$defaultPointer = Join-Path $ownedTask6 'manual-current.json'
$pointerPath = $defaultPointer
if ($StatePath) {
  $pointerPath = [System.IO.Path]::GetFullPath($StatePath)
  if (-not $pointerPath.StartsWith($ownedTask6 + [System.IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'StatePath must stay inside the owned Task6 directory.'
  }
  if ($Action -notin @('status', 'stop') -and $pointerPath -ne $defaultPointer) {
    throw 'An alternate StatePath is only allowed for status/stop.'
  }
}
# Reject junction/symlink escapes even when their lexical path is inside Task6.
$stateAncestor = $pointerPath
while ($stateAncestor -and $stateAncestor.Length -ge $ownedTask6.Length) {
  if (Test-Path -LiteralPath $stateAncestor) {
    if ((Get-Item -Force -LiteralPath $stateAncestor).Attributes -band [IO.FileAttributes]::ReparsePoint) {
      throw 'StatePath cannot traverse a reparse point outside the owned Task6 boundary.'
    }
  }
  $stateAncestor = [IO.Path]::GetDirectoryName($stateAncestor)
}
# 9090/9092/8765 是与标准栈共用的观测平台默认端口，不再列入保护名单；
# 两栈互斥改由 Assert-PortFree 的"已被占用"检查保证（报错信息更准确）。
$protectedPorts = @(8080, 5173, 9091, 4317, 4318, 13133)
$nativePorts = @(19301, 19302, 19303, 19305, 19310, 19311, 19318, 19320, 18767)

function Read-Pointer {
  if (-not (Test-Path -LiteralPath $pointerPath)) { return $null }
  return Get-Content -Raw -LiteralPath $pointerPath | ConvertFrom-Json
}

function Assert-RecordedIdentity($Entry) {
  if (-not $Entry.pid -or [int]$Entry.pid -le 0 -or -not $Entry.path -or -not $Entry.startUtc) {
    throw 'Invalid process identity in state; record preserved.'
  }
  $live = Get-Process -Id $Entry.pid -ErrorAction SilentlyContinue
  if (-not $live) { return $null }
  # ConvertFrom-Json can materialize an ISO timestamp as DateTime; string casting
  # then uses culture formatting, incorrectly rejecting a genuinely owned PID.
  $recordedStart = if ($Entry.startUtc -is [datetime]) {
    $Entry.startUtc.ToUniversalTime().ToString('o')
  } elseif ($Entry.startUtc -is [datetimeoffset]) {
    $Entry.startUtc.UtcDateTime.ToString('o')
  } else { [string]$Entry.startUtc }
  $sameStart = $live.StartTime.ToUniversalTime().ToString('o') -eq $recordedStart
  $samePath = [string]::Equals([string]$live.Path, [string]$Entry.path, [StringComparison]::OrdinalIgnoreCase)
  if (-not $sameStart -or -not $samePath) {
    throw "Process identity mismatch for PID $($Entry.pid). No recorded process will be stopped; state preserved."
  }
  return $live
}

function Save-CurrentState {
  $script:currentState.processes = $script:processes.ToArray()
  $pending = "$pointerPath.pending"
  $script:currentState | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $pending -Encoding utf8
  Move-Item -LiteralPath $pending -Destination $pointerPath -Force
}

function Stop-RecordedStack {
  $state = Read-Pointer
  if (-not $state) {
    Write-Host '没有正在记录的 Jiuwen 手工栈。'
    return
  }
  if ($null -eq $state.processes) { throw 'Invalid state: missing process identity records.' }
  # Preflight every entry before stopping any; an identity conflict must not cause a partial stop.
  foreach ($entry in @($state.processes)) { Assert-RecordedIdentity $entry | Out-Null }
  foreach ($entry in @($state.processes)) {
    $live = Assert-RecordedIdentity $entry
    if (-not $live) { continue }
    & taskkill.exe /T /F /PID $entry.pid | Out-Null
    if ($LASTEXITCODE -ne 0 -and (Get-Process -Id $entry.pid -ErrorAction SilentlyContinue)) {
      throw "Failed to stop PID $($entry.pid); state preserved."
    }
    Write-Host "已停止 $($entry.name) PID $($entry.pid)"
  }
  $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
  $retired = "$pointerPath.stopped-$stamp"
  Move-Item -LiteralPath $pointerPath -Destination $retired
  Write-Host "状态已改名为 $retired。数据库和日志仍留在 $($state.logDir)"
}

function Assert-PortFree([int]$Port, [string]$Name) {
  if ($protectedPorts -contains $Port) {
    throw "端口 $Port 属于 Spring AI 或原观测全栈，本脚本不使用它。"
  }
  $busy = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue
  if ($busy) { throw "端口 $Port（$Name）已被占用。本脚本不会结束占用者。若是上次手工栈，请先 -Action stop。" }
}

function Start-OwnedProcess([System.Collections.Generic.List[object]]$Bag, [string]$Exe, [string[]]$Arguments, [string]$Directory, [string]$Name, [string]$LogDir) {
  $process = Start-Process -FilePath $Exe -ArgumentList $Arguments -WorkingDirectory $Directory -WindowStyle Hidden -PassThru `
    -RedirectStandardOutput (Join-Path $LogDir "$Name.log") -RedirectStandardError (Join-Path $LogDir "$Name.err.log")
  # The freshly returned wrapper can have an empty cached Path (observed for
  # mvn.cmd). Requery the OS identity before persisting a stoppable record.
  $identityDeadline = (Get-Date).AddSeconds(2)
  do {
    $identity = Get-Process -Id $process.Id -ErrorAction SilentlyContinue
    if ($identity -and $identity.Path) { break }
    Start-Sleep -Milliseconds 50
  } while ((Get-Date) -lt $identityDeadline)
  if (-not $identity -or -not $identity.Path) {
    throw "Cannot obtain process identity for $Name PID $($process.Id); no invalid ownership record was saved."
  }
  $Bag.Add([pscustomobject]@{
    name = $Name
    pid = $process.Id
    path = [string]$identity.Path
    startUtc = $identity.StartTime.ToUniversalTime().ToString('o')
  }) | Out-Null
  Save-CurrentState
  return $process
}

function Wait-OwnedPort([System.Collections.Generic.List[object]]$Bag, [int]$Port, [string]$LogDir) {
  $deadline = (Get-Date).AddMinutes(3)
  while ((Get-Date) -lt $deadline) {
    foreach ($entry in $Bag) {
      $live = Get-Process -Id $entry.pid -ErrorAction SilentlyContinue
      if (-not $live) { throw "进程 $($entry.name) 已退出。查看 $LogDir\$($entry.name).err.log" }
    }
    if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) { return }
    Start-Sleep -Milliseconds 500
  }
  throw "等待端口 $Port 超时。日志在 $LogDir"
}

function New-ManualPassword {
  $alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'.ToCharArray()
  $bytes = [byte[]]::new(20)
  [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
  -join ($bytes | ForEach-Object { $alphabet[$_ % $alphabet.Length] })
}

function Get-BcryptHash([string]$Plain, [string]$CryptoJar, [string]$WorkDir) {
  $source = Join-Path $WorkDir 'HashManualPassword.java'
  if (-not (Test-Path -LiteralPath (Join-Path $WorkDir 'HashManualPassword.class'))) {
    @(
      'public class HashManualPassword {'
      '  public static void main(String[] args) {'
      '    var encoder = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder();'
      '    System.out.print("{bcrypt}" + encoder.encode(args[0]));'
      '  }'
      '}'
    ) | Set-Content -LiteralPath $source -Encoding ascii
    & javac -encoding UTF-8 -cp $CryptoJar -d $WorkDir $source
    if ($LASTEXITCODE -ne 0) { throw '无法编译本地口令哈希工具。' }
  }
  $logging = Get-ChildItem -Path (Join-Path $env:USERPROFILE '.m2\repository\commons-logging\commons-logging') -Recurse -Filter 'commons-logging-1*.jar' |
    Sort-Object FullName -Descending | Select-Object -First 1
  if (-not $logging) { throw '找不到 commons-logging，无法生成口令哈希。' }
  $hash = & java -cp "$WorkDir;$CryptoJar;$($logging.FullName)" HashManualPassword $Plain
  if ($LASTEXITCODE -ne 0 -or -not "$hash".StartsWith('{bcrypt}$2')) { throw '口令哈希失败。' }
  return "$hash".Trim()
}

function Get-H2Scalar([string]$Jar, [string]$Jdbc, [string]$Sql) {
  $raw = & java -cp $Jar org.h2.tools.Shell '-url' $Jdbc '-user' 'sa' '-sql' $Sql 2>&1
  if ($LASTEXITCODE -ne 0) { throw "H2 查询失败：$Sql" }
  $text = ($raw | Out-String)
  $match = [regex]::Match($text, '(?m)^\s*(\d+)\s*$')
  if (-not $match.Success) { return $text }
  return $match.Groups[1].Value
}

if ($Action -eq 'status') {
  $state = Read-Pointer
  if (-not $state) { Write-Host 'STOPPED: no manual stack record'; exit 0 }
  $alive = 0
  foreach ($entry in @($state.processes)) { if (Assert-RecordedIdentity $entry) { $alive++ } }
  Write-Host "Recorded phase=$($state.phase); alive=$alive/$(@($state.processes).Count)"
  Write-Host "Logs: $($state.logDir)"
  Write-Host "Observability: $($state.observabilityUi)"
  Write-Host "Swarm: $($state.swarmUi)"
  if ($state.phase -ne 'READY' -or @($state.processes).Count -ne 7 -or $alive -ne @($state.processes).Count) { exit 2 }
  exit 0
}
if ($Action -eq 'stop') {
  Stop-RecordedStack
  exit 0
}

# 10-22 token 收口：共享环境不再随机生成，统一读权威文件（普通重启不换令牌）。
# 必须在任何停服务操作之前完成校验——拿不到有效令牌就直接失败，不动现有进程。
. (Join-Path $repoRoot 'scripts\observability\Resolve-IngestToken.ps1')
$ingestToken = Resolve-IngestToken -RepoRoot $repoRoot
# 旧文件 ingest.local.txt 已退役：全部消费端改读权威来源（见 docs/plans/obs-ingest-token统一方案-1022.md §7）

# Configuration checks must happen before stop, account generation, or database access.
if ($BackendPort -lt 1 -or $BackendPort -gt 65535 -or $UiPort -lt 1 -or $UiPort -gt 65535) {
  throw 'BackendPort and UiPort must be valid TCP ports.'
}
if ($BackendPort -eq $UiPort -or $nativePorts -contains $BackendPort -or $nativePorts -contains $UiPort) {
  throw 'BackendPort and UiPort must not overlap each other or the native service ports.'
}
foreach ($port in @($BackendPort, $UiPort)) {
  if ($protectedPorts -contains $port) { throw "端口 $port 属于 Spring AI 或原观测全栈，本脚本不使用它。" }
}
# ── 启动前预检（设计 81 §4.3）：令牌 → 目标 → 进程身份 → 后端是否真的接受该凭据 ──
# 必须在任何 Stop-RecordedStack / 账号种子 / 数据库访问之前完成；失败一行都不动。
$launchContext = $null
$envPrevious = $null
if ($Action -in @('start', 'restart')) {
  $preflightModule = Join-Path $repoRoot 'scripts\observability\IngestLaunchPreflight.ps1'
  if (-not (Test-Path -LiteralPath $preflightModule)) { throw "缺少预检模块：$preflightModule" }
  . $preflightModule

  $backendUri = "http://127.0.0.1:$BackendPort"
  $listening = $false
  $tcp = $null
  try {
    $tcp = [System.Net.Sockets.TcpClient]::new()
    $ar = $tcp.BeginConnect('127.0.0.1', $BackendPort, $null, $null)
    $listening = ($ar.AsyncWaitHandle.WaitOne(1200) -and $tcp.Connected)
  } catch { $listening = $false } finally { if ($tcp) { try { $tcp.Close() } catch { } } }

  # 只有目标在监听时才拿身份记录去核对；冷启动没有可停对象，传空清单
  $identities = @()
  if ($listening) {
    $recState = Read-Pointer
    if ($recState -and $recState.processes) {
      foreach ($e in @($recState.processes)) {
        $identities += [pscustomobject]@{ Pid = [int]$e.pid; Path = [string]$e.path; StartTime = $e.startUtc }
      }
    }
  }
  $actionName = if ($Action -eq 'restart') { 'Restart' } else { 'Start' }
  try {
    $launchContext = New-IngestLaunchContext -RepoRoot $repoRoot -Action $actionName -BackendUri $backendUri `
      -CredentialMode 'Shared' -ExpectedProcesses $identities -TargetRunning:$listening
    if ($listening) {
      $probe = Assert-IngestBackendCredential -BackendUri $backendUri -Token $launchContext.TokenSnapshot.Value -TimeoutSeconds 3
      Write-Host "  [PREFLIGHT] 已识别手工栈实例，后端接受权威凭据（code=$($probe.Code) parsed=$($probe.Parsed)）"
    } else {
      Write-Host '  [PREFLIGHT] 后端端口空闲：冷启动，启动完成后再核验凭据'
    }
    $envPrevious = Set-IngestTokenEnvironment -Token $launchContext.TokenSnapshot.Value
  } catch {
    if ($null -ne $launchContext) { try { Close-IngestLaunchContext -Context $launchContext } catch { } }
    throw "启动前检查失败，未停止任何服务：$($_.Exception.Message)"
  }
}

# 凭据一旦分发到进程环境并持有快照，后续任何终止性错误都必须还原父环境、释放句柄。
# 不能只依赖脚本末尾的还原——审核已复现「start 因已有状态记录抛错后，四个环境变量仍被改、句柄未释放」。
trap {
  $trapMessage = $_.Exception.Message
  if ($null -ne $envPrevious) { try { Restore-IngestTokenEnvironment -Previous $envPrevious } catch { } }
  if ($null -ne $launchContext) { try { Close-IngestLaunchContext -Context $launchContext } catch { } }
  Write-Host "[✗] 启动中断，已还原环境并释放凭据句柄：$trapMessage" -ForegroundColor Red
  throw
}

if ($Action -eq 'start' -and (Read-Pointer)) {
  throw 'Existing manual stack record must be checked with status and stopped before start.'
}
if ($Action -eq 'restart') {
  if (Read-Pointer) { Stop-RecordedStack }
}
foreach ($port in @($BackendPort, $UiPort) + $nativePorts) { Assert-PortFree $port $port }

# Validate any requested overlay before launching services or touching the durable account store.
# The installed Swarm SDK does not export TODO_GENERATION_TOKEN_SESSION_KEY. When the
# operator does not set the variable, use the overlay already proven on this machine.
if (-not $env:JIUWEN_NATIVE_CORE_OVERLAY) {
  $env:JIUWEN_NATIVE_CORE_OVERLAY = Join-Path $repoRoot 'tmp/test/native-user-rerun/core-overlay'
}
$coreOverlay = $null
if ($env:JIUWEN_NATIVE_CORE_OVERLAY) {
  $coreOverlay = [IO.Path]::GetFullPath($env:JIUWEN_NATIVE_CORE_OVERLAY)
  $testRoot = [IO.Path]::GetFullPath((Join-Path $repoRoot 'tmp/test'))
  $metadata = Join-Path $coreOverlay 'openjiuwen-0.1.16.dist-info/METADATA'
  if (-not $coreOverlay.StartsWith($testRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase) -or
      -not (Test-Path -LiteralPath (Join-Path $coreOverlay 'openjiuwen/__init__.py')) -or
      -not (Test-Path -LiteralPath $metadata) -or
      -not (Select-String -LiteralPath $metadata -Pattern '^Version: 0\.1\.16$' -Quiet)) {
    throw 'JIUWEN_NATIVE_CORE_OVERLAY must be a reviewed 0.1.16 unpacked directory inside this repository tmp/test.'
  }
}

$durableHome = Join-Path $repoRoot 'tmp/test/jiuwen-manual-durable'
$accountFile = Join-Path $durableHome 'accounts.local.txt'
New-Item -ItemType Directory -Path $durableHome -Force | Out-Null

# ★ 2026-10-09 统一观测库（唯一库）：手工栈不再自建一份 tmp/.../db 的库，改为与标准栈
#   共用 observability/backend/data/observability。
#   理由：两库并存会把「同一个用户名/口令在 A 栈能登、在 B 栈报用户名或密码错误」变成
#   长期假故障（2026-10-09 真实踩到：jiuwen-admin 只种在手工库，跑标准栈必然 401，
#   而后端对所有失败原因统一返回同一句文案，从报错根本看不出是「库不对」）。
#   仅明文口令文件 accounts.local.txt 仍留在 $durableHome（不进 git）；ingest token 自 10-22 起改读权威文件。
#   ★ 两套栈共用一库时不要同时跑：都会跑迁移/定时任务，同时运行属未验证组合。
$dbDir = Join-Path $repoRoot 'observability\backend\data'
New-Item -ItemType Directory -Path $dbDir -Force | Out-Null
$jdbcPath = ($dbDir -replace '\\', '/') + '/observability'
$jdbc = "jdbc:h2:file:${jdbcPath};MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE"
$h2 = Get-ChildItem -Path (Join-Path $env:USERPROFILE '.m2\repository\com\h2database\h2') -Recurse -Filter 'h2-*.jar' |
  Sort-Object FullName -Descending | Select-Object -First 1
if (-not $h2) { throw '本地 Maven 仓库里没有 H2 jar。先让观测后端成功编译一次。' }
$dbFile = Join-Path $dbDir 'observability.mv.db'

# 先读回已有明文口令（若文件还在），保证「补账号时不改掉用户已知的旧口令」
$knownPasswords = @{}
if (Test-Path -LiteralPath $accountFile) {
  foreach ($line in (Get-Content -LiteralPath $accountFile)) {
    $parts = @($line -split '\s+' | Where-Object { $_ -ne '' })
    if ($parts.Count -ge 3 -and $parts[0] -like 'jiuwen-*') { $knownPasswords[$parts[0]] = $parts[2] }
  }
}

# 四条必备账号。库为空 -> bootstrap 建 jiuwen-admin + SQL 补其余三角色（原路径，不动）；
# 库非空（= 标准栈那个库）-> 缺谁补谁，jiuwen-admin 也必须走 SQL —— 因为
# SecurityBootstrapInitializer.credentialsIfDatabaseIsEmpty 只对「库为空」生效，
# 库非空时它根本不会创建管理员，这是统一到一个库之后必须补上的一环。
$requiredAccounts = @(
  [pscustomobject]@{ username = 'jiuwen-admin';    role = 'SUPER_ADMIN'; display = 'Jiuwen admin' }
  [pscustomobject]@{ username = 'jiuwen-operator'; role = 'OPERATOR';    display = 'Jiuwen operator' }
  [pscustomobject]@{ username = 'jiuwen-viewer';   role = 'VIEWER';      display = 'Jiuwen viewer' }
  [pscustomobject]@{ username = 'jiuwen-auditor';  role = 'AUDITOR';     display = 'Jiuwen auditor' }
)
$existingUsers = 0
$missingAccounts = @()
if (Test-Path -LiteralPath $dbFile) {
  $existingUsers = [int](Get-H2Scalar $h2.FullName $jdbc 'SELECT COUNT(*) FROM auth_user')
  if ($existingUsers -gt 0) {
    # 逐条探测：Get-H2Scalar 是单值取值，解析多行输出不稳。
    foreach ($cand in $requiredAccounts) {
      $hit = [int](Get-H2Scalar $h2.FullName $jdbc "SELECT COUNT(*) FROM auth_user WHERE username='$($cand.username)'")
      if ($hit -eq 0) { $missingAccounts += $cand }
    }
  }
}
$seedAccounts = $null
$skipAdminInSql = $false
if ($existingUsers -eq 0) {
  $seedAccounts = @(
    [pscustomobject]@{ username = 'jiuwen-admin'; role = 'SUPER_ADMIN'; display = 'Jiuwen admin'; password = (New-ManualPassword) }
    [pscustomobject]@{ username = 'jiuwen-operator'; role = 'OPERATOR'; display = 'Jiuwen operator'; password = (New-ManualPassword) }
    [pscustomobject]@{ username = 'jiuwen-viewer'; role = 'VIEWER'; display = 'Jiuwen viewer'; password = (New-ManualPassword) }
    [pscustomobject]@{ username = 'jiuwen-auditor'; role = 'AUDITOR'; display = 'Jiuwen auditor'; password = (New-ManualPassword) }
  )
  $env:OBS_BOOTSTRAP_ADMIN_USERNAME = 'jiuwen-admin'
  $env:OBS_BOOTSTRAP_ADMIN_PASSWORD = $seedAccounts[0].password
  $skipAdminInSql = $true
  foreach ($account in $seedAccounts) { $knownPasswords[$account.username] = $account.password }
  $early = @('这些账号只存在于本机统一观测库。口令已哈希入库，此文件不进入 git。')
  foreach ($acct in $requiredAccounts) {
    if ($knownPasswords.ContainsKey($acct.username)) { $early += "$($acct.username)  $($acct.role)  $($knownPasswords[$acct.username])" }
  }
  $early | Set-Content -LiteralPath $accountFile -Encoding utf8
} else {
  Remove-Item Env:OBS_BOOTSTRAP_ADMIN_USERNAME -ErrorAction SilentlyContinue
  Remove-Item Env:OBS_BOOTSTRAP_ADMIN_PASSWORD -ErrorAction SilentlyContinue
  if ($missingAccounts.Count -gt 0) {
    Write-Host ("[INFO] 统一观测库里缺 {0} 个账号，按 SQL 补齐：{1}" -f $missingAccounts.Count, (($missingAccounts | ForEach-Object { $_.username }) -join ', ')) -ForegroundColor DarkCyan
    $seedAccounts = @()
    foreach ($m in $missingAccounts) {
      $pwd = $null
      if ($knownPasswords.ContainsKey($m.username)) { $pwd = $knownPasswords[$m.username] }
      if (-not $pwd) { $pwd = New-ManualPassword }
      $knownPasswords[$m.username] = $pwd
      $seedAccounts += [pscustomobject]@{ username = $m.username; role = $m.role; display = $m.display; password = $pwd }
    }
    $early = @('这些账号只存在于本机统一观测库。口令已哈希入库，此文件不进入 git。')
    foreach ($acct in $requiredAccounts) {
      if ($knownPasswords.ContainsKey($acct.username)) { $early += "$($acct.username)  $($acct.role)  $($knownPasswords[$acct.username])" }
    }
    $early | Set-Content -LiteralPath $accountFile -Encoding utf8
  }
}

$python = Join-Path $SwarmRoot '.venv/Scripts/python.exe'
$collector = Join-Path $repoRoot 'observability/otelcol-contrib.exe'
if (-not (Test-Path -LiteralPath $python)) { throw "找不到 Swarm Python：$python" }
if (-not (Test-Path -LiteralPath $collector)) { throw "找不到 Collector：$collector" }
$mvnCmd = (Get-Command mvn.cmd -ErrorAction Stop).Source
$npmCmd = (Get-Command npm.cmd -ErrorAction Stop).Source

if ($Scenario -eq 'sample0') { $SampleRate = 0.0 }
$runId = 'manual-' + (Get-Date -Format 'yyyyMMdd-HHmmss')
$logDir = Join-Path $repoRoot "tmp/test/jiuwen-task6/$runId"
New-Item -ItemType Directory -Path $logDir -Force | Out-Null
$env:JIUWEN_RAW_METRICS_PATH = Join-Path $logDir 'native-metrics.jsonl'

$env:SPRING_DATASOURCE_URL = $jdbc
$env:SERVER_PORT = "$BackendPort"
$env:SERVER_ADDRESS = '127.0.0.1'
$env:MANAGEMENT_SERVER_PORT = '9092'
$env:MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED = 'true'
$env:MANAGEMENT_SERVER_ADDRESS = '127.0.0.1'
$env:OBS_TASK6_FRESH_DATABASE = 'jiuwen-manual-durable'

# ★ 防误设防线（2026-10-10）：observability.retention.days 设正值会真的删除历史数据
#   （2026-10-09 曾以 retention=7 清掉 spans/metric_fact/logs 共 107,246 行，不可逆）。
#   本脚本自身从不设置该值，但 Start-Process 会继承调用方 shell 的环境变量——其它
#   会话/AI 若 export 过 OBS_RETENTION_DAYS，后端进程会原样吃进去。这里一律强制归 0：
#   既有正值先告警再覆盖，未设置则显式写入，保证后端拿到的永远是 0（永久保留）。
$requestedRetention = $env:OBS_RETENTION_DAYS
if (-not [string]::IsNullOrWhiteSpace($requestedRetention) -and
    $requestedRetention -match '^\d+$' -and [int]$requestedRetention -gt 0) {
  Write-Host "  [GUARD] 检测到外部 OBS_RETENTION_DAYS=$requestedRetention（正值会永久删除历史数据），已强制归 0" -ForegroundColor Red
}
$env:OBS_RETENTION_DAYS = '0'
$env:OBS_INGEST_TOKEN = $ingestToken
$env:OBS_E2E_INGEST_TOKEN = $ingestToken
$env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'true'
$env:OBS_AI_INSIGHTS_ENABLED = 'true'
$env:OBS_SESSION_COMPOSITE_IDENTITY_ENABLED = 'true'
$env:OBS_ALERT_SCHEDULER_ENABLED = 'false'
$env:OBS_METRIC_CACHE_ENABLED = 'false'
# This seven-process local stack does not start Prometheus. Match the standard
# sql profile explicitly instead of inheriting an unavailable hot query source.
$env:OBS_METRIC_QUERY_SOURCE = 'sql'
$env:OBS_PROMETHEUS_ENABLED = 'false'
$env:OBS_REDIS_NAMESPACE = 'manual:' + $runId
$env:OBS_UI_PORT = "$UiPort"
$env:VITE_BASE = '/'
$env:OBS_API_PROXY_TARGET = "http://127.0.0.1:$BackendPort"
$env:OBS_UI_BASE_URL = "http://127.0.0.1:$UiPort"
$env:OBS_CORS_ALLOWED_ORIGINS = "http://127.0.0.1:$UiPort,http://localhost:$UiPort"
$env:OBS_NATIVE_PLATFORM_URL = $env:OBS_API_PROXY_TARGET

$processes = [System.Collections.Generic.List[object]]::new()
$currentState = [ordered]@{
  phase = 'STARTING'
  logDir = $logDir
  scenario = $Scenario
  sampleRate = $SampleRate
  captureMetrics = [bool]$CaptureMetrics
  captureContext = [bool]$CaptureContext
  backendUrl = "http://127.0.0.1:$BackendPort"
  observabilityUi = "http://127.0.0.1:$UiPort/"
  swarmUi = 'http://127.0.0.1:18767/'
  systemKey = 'native-jiuwen'
  producer = 'native-jiuwen-e2e'
  processes = @()
}
Save-CurrentState
try {
  $corsOrigin = "http://127.0.0.1:${UiPort},http://localhost:${UiPort}"
  # 76 接线：迭代期用 -IncrementalBuild 复用固定构建目录（实测 130s -> 21s）。
  # 默认不传 => 落到新的时间戳目录 => 全量，与 AGENTS.md §5 签收口径一致。
  # 注意：命令行 --management.server.port 已删除（命令行优先级高于环境变量，
  # 留着会让 $env:MANAGEMENT_SERVER_PORT 失效）；
  # 该固定目录与 mvnw test 的固定目录分离，避免 classes/test-classes 混用。
  $backendMvnArgs = @('-q', 'spring-boot:run', '-DskipTests')
  if ($IncrementalBuild) {
    $stackBuildDir = (Join-Path $repoRoot 'tmp/test/maven-targets/stack-incremental/observability-backend') -replace '\\', '/'
    $backendMvnArgs += "-Dobservability.build.dir=$stackBuildDir"
    Write-Host "  [BUILD] 复用构建目录（增量编译）：$stackBuildDir" -ForegroundColor Cyan
  }
  # ★ 共用观测库（2026-10-09 统一）是"老库"，session-identity-v1 迁移检查点不会自行产生：
  #   SessionIdentityMigrationStartup 只在"库全空"或显式开启时才跑。而手工栈的多系统
  #   合并读依赖该检查点 COMPLETED，故这里显式开启一次性迁移；COMPLETED 之后幂等短路，
  #   不影响后续启动。影响面：仅新建 4 张备份表并写状态行，不改动 sessions/turns/facts/outbox。
  #   属性名与 @Value("${observability.session.identity-migration.run-on-startup:false}") 同源。
  # ★ 值的多段 -D 之间是空格，必须用「内嵌双引号」把整串包成单个 argv：Start-Process
  #   -ArgumentList 不会自动加引号，不加引号时只有第一个 -D 会成为插件参数，其余退化成
  #   Maven 用户属性、永远到不了 fork 出来的应用 JVM（2026-10-09 实测：argv 被拆成两项，
  #   迁移开关因此静默失效）。Spring 官方文档同样要求 jvmArguments 多值用引号包住。
  $backendJvmArgs = "-Dh2.bindAddress=127.0.0.1 -Dapp.cors.allowed-origins=$corsOrigin -Dobservability.session.identity-migration.run-on-startup=true"
  $backendMvnArgs += '-Dspring-boot.run.jvmArguments="' + $backendJvmArgs + '"'
  Start-OwnedProcess $processes $mvnCmd $backendMvnArgs (Join-Path $repoRoot 'observability\backend') 'obs-backend' $logDir | Out-Null

  # HTTP listening and an old COMPLETED row precede ApplicationReadyEvent
  # listeners. Only readiness after schema/migration checks may release the stack.
  $backendEntry = @($processes | Where-Object { $_.name -eq 'obs-backend' })[0]
  & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'wait-jiuwen-backend-ready.ps1') -BackendProcessId $backendEntry.pid
  if ($LASTEXITCODE -ne 0) { throw "观测后端未通过迁移后readiness。查看 $logDir\obs-backend.log" }

  # 新后端就绪还不算数：必须证明它接受同一个凭据，才允许继续播种与启动发送器
  $newBackendUri = "http://127.0.0.1:$BackendPort"
  $newProbe = Assert-IngestBackendCredential -BackendUri $newBackendUri -Token $launchContext.TokenSnapshot.Value -TimeoutSeconds 5
  Write-Host ("  [PREFLIGHT] 新后端已就绪并接受权威凭据（code={0} parsed={1}）" -f $newProbe.Code, $newProbe.Parsed) -ForegroundColor Green

  $h2 = Get-ChildItem -Path (Join-Path $env:USERPROFILE '.m2\repository\com\h2database\h2') -Recurse -Filter 'h2-*.jar' |
    Sort-Object FullName -Descending | Select-Object -First 1
  if (-not $h2) { throw '本地 Maven 仓库里没有 H2 jar。先让观测后端成功编译一次。' }
  $checkpointReady = $false
  $deadline = (Get-Date).AddMinutes(2)
  while ((Get-Date) -lt $deadline) {
    $checkpoint = & java -cp $h2.FullName org.h2.tools.Shell '-url' $jdbc '-user' 'sa' '-sql' "SELECT state FROM obs_migration_state WHERE migration_key='session-identity-v1'" 2>&1
    if ($LASTEXITCODE -eq 0 -and ($checkpoint -join ' ').Contains('COMPLETED')) { $checkpointReady = $true; break }
    Start-Sleep -Seconds 1
  }
  if (-not $checkpointReady) { throw '新库迁移检查点没有变成 COMPLETED。' }
  & java -cp $h2.FullName org.h2.tools.RunScript '-url' $jdbc '-user' 'sa' '-script' (Join-Path $repoRoot 'test/observability/fixtures/b1-scope-systems.sql')
  if ($LASTEXITCODE -ne 0) { throw '系统范围夹具导入失败。' }
  $nativeReady = Get-H2Scalar $h2.FullName $jdbc "SELECT COUNT(*) FROM obs_system WHERE system_key='native-jiuwen'"
  if ([int]$nativeReady -eq 0) {
    & java -cp $h2.FullName org.h2.tools.RunScript '-url' $jdbc '-user' 'sa' '-script' (Join-Path $repoRoot 'test/observability/fixtures/native-reconciliation-systems.sql')
    if ($LASTEXITCODE -ne 0) { throw 'Native 系统注册失败。' }
  }
  & java -cp $h2.FullName org.h2.tools.RunScript '-url' $jdbc '-user' 'sa' '-script' (Join-Path $repoRoot 'test/observability/fixtures/java-demo-systems.sql')
  if ($LASTEXITCODE -ne 0) { throw 'Java 演示系统注册失败。' }
  # 高码 Java 银行业务验收载体（详设 79）。两条都要：OTLP 归属看 resource_service_names，
  # 会话事件归属看 obs_system_producer —— 少一条就有一半证据落 UNKNOWN（2026-10-14 实测）。
  & java -cp $h2.FullName org.h2.tools.RunScript '-url' $jdbc '-user' 'sa' '-script' (Join-Path $repoRoot 'test/observability/fixtures/mobile-bank-jiuwen-java-systems.sql')
  if ($LASTEXITCODE -ne 0) { throw '高码 Java 银行业务载体系统注册失败。' }
  & java -cp $h2.FullName org.h2.tools.RunScript '-url' $jdbc '-user' 'sa' '-script' (Join-Path $repoRoot 'test/observability/fixtures/swarm-desktop-systems.sql')
  if ($LASTEXITCODE -ne 0) { throw '桌面 Swarm 系统注册失败。' }
  if ($seedAccounts) {
    $crypto = Join-Path $env:USERPROFILE '.m2\repository\org\springframework\security\spring-security-crypto\6.5.3\spring-security-crypto-6.5.3.jar'
    if (-not (Test-Path -LiteralPath $crypto)) { throw "找不到 $crypto" }
    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add('-- local manual accounts; hashes only') | Out-Null
    foreach ($account in $seedAccounts) {
      # 仅当「库为空、jiuwen-admin 交给 bootstrap 创建」时跳过；库非空时它必须走 SQL
      if ($skipAdminInSql -and $account.username -eq 'jiuwen-admin') { continue }
      $hash = (Get-BcryptHash $account.password $crypto $durableHome).Replace("'", "''")
      $lines.Add("INSERT INTO auth_user (username, display_name, password_hash, enabled, must_change_password, failed_attempts, password_changed_at, auth_version, created_at, updated_at, version) SELECT '$($account.username)', '$($account.display)', '$hash', TRUE, FALSE, 0, CURRENT_TIMESTAMP, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0 WHERE NOT EXISTS (SELECT 1 FROM auth_user WHERE username='$($account.username)');") | Out-Null
      $lines.Add("INSERT INTO auth_user_role (user_id, role_id) SELECT u.id, r.id FROM auth_user u JOIN auth_role r ON r.code='$($account.role)' WHERE u.username='$($account.username)' AND NOT EXISTS (SELECT 1 FROM auth_user_role ur WHERE ur.user_id=u.id AND ur.role_id=r.id);") | Out-Null
    }
    $lines.Add("UPDATE auth_user SET must_change_password=FALSE WHERE username='jiuwen-admin';") | Out-Null
    $seedSql = Join-Path $durableHome 'seed-accounts.sql'
    # ★ 必须写「无 BOM」UTF-8：H2 RunScript 会把 BOM 当 SQL 首字符并报
    #   Syntax error in SQL statement "[*]\feff-- ..."（2026-10-09 实际踩到）。
    #   PS 5.1 的 Set-Content -Encoding utf8 是带 BOM 的，不能用。
    [System.IO.File]::WriteAllText($seedSql, ($lines -join "`r`n"), (New-Object System.Text.UTF8Encoding($false)))
    & java -cp $h2.FullName org.h2.tools.RunScript '-url' $jdbc '-user' 'sa' '-script' $seedSql
    if ($LASTEXITCODE -ne 0) { throw '账号入库失败。' }
    $publicLines = @('这些账号只存在于本机统一观测库。口令已哈希入库，此文件不进入 git。')
    foreach ($acct in $requiredAccounts) {
      if ($knownPasswords.ContainsKey($acct.username)) { $publicLines += "$($acct.username)  $($acct.role)  $($knownPasswords[$acct.username])" }
    }
    $publicLines | Set-Content -LiteralPath $accountFile -Encoding utf8
  }

  # Reconcile the three demo accounts on every restart, including existing databases.
  $scopeSeedSql = Join-Path $PSScriptRoot 'seed-jiuwen-manual-system-scopes.sql'
  & java -cp $h2.FullName org.h2.tools.RunScript '-url' $jdbc '-user' 'sa' '-script' $scopeSeedSql
  if ($LASTEXITCODE -ne 0) { throw '演示账号系统授权播种失败。' }

  Start-OwnedProcess $processes $npmCmd @('run', 'dev', '--', '--host', '127.0.0.1') (Join-Path $repoRoot 'observability\frontend') 'obs-ui' $logDir | Out-Null
  Wait-OwnedPort $processes $UiPort $logDir

  $env:JIUWENSWARM_DATA_DIR = Join-Path $logDir 'native-workspace'
  $env:JIUWENSWARM_ROOT = $env:JIUWENSWARM_DATA_DIR
  $env:JIUWENSWARM_CLI_PORTS = '1'
  $env:JIUWENSWARM_EDITION = 'personal'
  $env:AGENT_PORT = '19301'
  $env:GATEWAY_PORT = '19302'
  $env:WEB_PORT = '19303'
  $env:FRONTEND_PORT = '18767'
  $env:BANK_OBS_OUTBOX_PATH = Join-Path $env:JIUWENSWARM_DATA_DIR 'native-outbox.sqlite3'
  $env:BANK_OBS_PRODUCER = 'native-jiuwen-e2e'
  $env:BANK_OBS_CAPTURE_CONTEXT = if ($CaptureContext) { 'true' } else { 'false' }
  $env:BANK_OBS_INGEST_TOKEN = $ingestToken
  $env:BANK_OBS_INGEST_URL = 'http://127.0.0.1:19311'
  $env:OTEL_ENABLED = 'true'
  $env:OTEL_EXPORTER_TYPE = 'otlp'
  $env:OTEL_SERVICE_NAME = 'native-jiuwen-e2e'
  $env:OTEL_SAMPLE_RATE = $SampleRate.ToString('R', [Globalization.CultureInfo]::InvariantCulture)
  $env:OTEL_LOG_MESSAGES = 'true'
  $env:JIUWEN_NATIVE_SCENARIO = $Scenario
  $env:OTEL_REDACT_PROMPTS = 'false'
  $env:OTEL_REDACT_COMPLETIONS = 'false'
  $env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://127.0.0.1:19318'
  $env:OTEL_EXPORTER_OTLP_PROTOCOL = 'http'
  $env:OTEL_TRACES_EXPORTER = 'otlp'
  $env:OTEL_METRICS_EXPORTER = 'otlp'
  $env:OTEL_LOGS_EXPORTER = 'otlp'
  $env:OTEL_EXPORTER_OTLP_TRACES_ENDPOINT = 'http://127.0.0.1:19318/v1/traces'
  $env:OTEL_EXPORTER_OTLP_METRICS_ENDPOINT = 'http://127.0.0.1:19318/v1/metrics'
  $env:OTEL_EXPORTER_OTLP_LOGS_ENDPOINT = 'http://127.0.0.1:19318/v1/logs'
  $nativePythonPath = Join-Path $repoRoot 'adapters/openjiuwen-python'
  if ($coreOverlay) {
    $nativePythonPath += [System.IO.Path]::PathSeparator + $coreOverlay
  }
  $env:PYTHONPATH = $nativePythonPath
  $env:PYTHONUTF8 = '1'
  $env:PYTHONIOENCODING = 'utf-8'
  & $python (Join-Path $repoRoot 'test/observability/fixtures/prepare_native_reconciliation.py') *> (Join-Path $logDir 'native-prepare.log')
  if ($LASTEXITCODE -ne 0) { throw "Swarm 工作区准备失败。查看 $logDir\native-prepare.log" }

  $collectorConfig = if ($CaptureMetrics) { 'native-dual-run-collector.yaml' } else { 'native-reconciliation-collector.yaml' }
  Start-OwnedProcess $processes $collector @('--config', (Join-Path $repoRoot ('test/observability/fixtures/' + $collectorConfig))) $repoRoot 'collector' $logDir | Out-Null
  $modelScenario = if ($Scenario -in @('failure', 'cancel')) { $Scenario } else { 'normal' }
  Start-OwnedProcess $processes $python @(
    (Join-Path $repoRoot 'test/observability/fixtures/native_model_server.py'),
    '--port', '19310', '--scenario', $modelScenario, '--defer-faults'
  ) $repoRoot 'local-model' $logDir | Out-Null
  Start-OwnedProcess $processes $python @(
    (Join-Path $repoRoot 'test/observability/fixtures/native_event_ack_proxy.py'), '--port', '19311'
  ) $repoRoot 'event-proxy' $logDir | Out-Null
  Wait-OwnedPort $processes 19318 $logDir
  Wait-OwnedPort $processes 19310 $logDir
  Wait-OwnedPort $processes 19311 $logDir
  Start-OwnedProcess $processes $python @('-m', 'jiuwenswarm.app') $SwarmRoot 'swarm-backend' $logDir | Out-Null
  Wait-OwnedPort $processes 19301 $logDir
  Wait-OwnedPort $processes 19303 $logDir
  Start-OwnedProcess $processes $npmCmd @('run', 'dev', '--', '--host', '127.0.0.1') (Join-Path $SwarmRoot 'jiuwenswarm/channels/web/frontend') 'swarm-ui' $logDir | Out-Null
  Wait-OwnedPort $processes 18767 $logDir
  & curl.exe -s -o NUL --max-time 5 'http://127.0.0.1:19310/arm'
  if ($LASTEXITCODE -ne 0) { throw '本地模型未能 arm。下一条对话不会按所选场景执行。' }
}
catch {
  $startupError = $_
  try { Stop-RecordedStack } catch { Write-Warning "Cleanup refused or incomplete: $_. State preserved for status/stop." }
  throw $startupError
}

$currentState.phase = 'READY'
Save-CurrentState
$state = $currentState
Write-Host ''
Write-Host 'Jiuwen 手工栈已留下运行。Spring AI 没有被启动或停止。'
Write-Host "观测平台界面  $($state.observabilityUi)"
Write-Host "Swarm 原界面   $($state.swarmUi)"
Write-Host "系统 $($state.systemKey)    生产者 $($state.producer)"
Write-Host "场景 $Scenario    采样率 $SampleRate"
Write-Host "日志目录 $logDir"
Write-Host ('共享观测库 ' + (Join-Path $repoRoot 'observability/backend/data/observability.mv.db'))
Write-Host "本机账号说明目录 $durableHome"
if (Test-Path -LiteralPath $accountFile) {
  Write-Host "登录账号见 $accountFile 。已入库，之后重启不用再设环境变量，也不用改初始密码。"
} else {
  Write-Host '沿用库里已有账号。口令文件若还在，路径是 tmp/test/jiuwen-manual-durable/accounts.local.txt'
}
Write-Host '停止只结束这次记下的进程：'
Write-Host '  pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action stop'

# 收尾：精确还原父环境并释放只读快照（本脚本不走 Environment.Exit）
if ($null -ne $envPrevious) { Restore-IngestTokenEnvironment -Previous $envPrevious }
if ($null -ne $launchContext) { Close-IngestLaunchContext -Context $launchContext }
