# P06 span-layer launcher.
# Dot-source this file. It starts nothing until Invoke-P06SpanLayerLaunch is called,
# and that function only stops processes through p06_run_resource.ps1.

. (Join-Path $PSScriptRoot 'p06_run_resource.ps1')

$script:P06FixedCollectorPort = 19319
$script:P06FixedPrometheusPort = 19321

function New-P06LaunchResult {
  param(
    [Parameter(Mandatory)]$ResourceResult,
    [object[]]$Plan = @()
  )
  $ResourceResult | Add-Member -NotePropertyName Plan -NotePropertyValue @($Plan) -Force
  return $ResourceResult
}

function Test-P06CollectorConfig {
  param([Parameter(Mandatory)][string]$Path)
  if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
    return (New-P06Result -Verdict 'RED' -Reason 'missing-input' -Detail "collector config missing: $Path")
  }
  # This launcher supports the pinned fixed-port template only. Validate the whole
  # approved input instead of matching endpoint strings in arbitrary YAML/comments.
  $text = [System.IO.File]::ReadAllText($Path).Replace("`r`n", "`n").TrimEnd([char[]]"`r`n")
  $algorithm = [System.Security.Cryptography.SHA256]::Create()
  try {
    $actual = [Convert]::ToHexString($algorithm.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($text)))
  } finally { $algorithm.Dispose() }
  if ($actual -ne '7d8bb7d924b2aab4c916c4c5312a46c1381fa970b02d2c5235cc6d409bb296c4') {
    return (New-P06Result -Verdict 'RED' -Reason 'collector-config-unexpected' -Detail 'only the pinned fixed-port template is supported')
  }
  return (New-P06Result -Verdict 'PASS' -Reason 'ok')
}

function Get-P06SpanLayerPlan {
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [Parameter(Mandatory)][int]$ExportTapPort,
    [Parameter(Mandatory)][int]$IngestTapPort,
    [Parameter(Mandatory)][string]$IngestDownstream,
    [Parameter(Mandatory)][string]$CollectorConfig,
    [Parameter(Mandatory)][string]$CollectorExe,
    [Parameter(Mandatory)][string]$JavaExe,
    [Parameter(Mandatory)][string]$ClassPath,
    [Parameter(Mandatory)][string]$IngestToken,
    [Parameter(Mandatory)][string]$WorkingDirectory
  )
  $exportLedger = Join-Path $RunDirectory 'export-tap.jsonl'
  $ingestLedger = Join-Path $RunDirectory 'ingest-tap.jsonl'
  $collectorLedger = Join-Path $RunDirectory 'collector-traces.jsonl'
  $exportReadiness = [pscustomobject]@{
    Layer = 'export-tap'
    Ports = @($ExportTapPort)
    ConnectPorts = @($ExportTapPort)
    LogFiles = @('export-tap.log')
    LogPattern = ''
    HttpProbe = ('http://127.0.0.1:{0}/health' -f $ExportTapPort)
  }
  $ingestReadiness = [pscustomobject]@{
    Layer = 'ingest-tap'
    Ports = @($IngestTapPort)
    ConnectPorts = @($IngestTapPort)
    LogFiles = @('ingest-tap.log')
    LogPattern = ''
    HttpProbe = ('http://127.0.0.1:{0}/health' -f $IngestTapPort)
  }
  $collectorReadiness = [pscustomobject]@{
    Layer = 'collector'
    Ports = @($script:P06FixedCollectorPort, $script:P06FixedPrometheusPort)
    ConnectPorts = @($script:P06FixedCollectorPort, $script:P06FixedPrometheusPort)
    LogFiles = @('collector.log', 'collector.err.log')
    LogPattern = ''
    HttpProbe = ('http://127.0.0.1:{0}/metrics' -f $script:P06FixedPrometheusPort)
  }
  $export = [pscustomobject]@{
    Name = 'export-tap'
    FileName = $JavaExe
    Arguments = @('-cp', $ClassPath, 'OtlpTraceTap', '--port', "$ExportTapPort", '--downstream', "http://127.0.0.1:$script:P06FixedCollectorPort", '--ledger', $exportLedger, '--label', 'sdk-export')
    Environment = @{}
    WorkingDirectory = $WorkingDirectory
    Readiness = $exportReadiness
  }
  $ingest = [pscustomobject]@{
    Name = 'ingest-tap'
    FileName = $JavaExe
    Arguments = @('-cp', $ClassPath, 'OtlpTraceTap', '--port', "$IngestTapPort", '--downstream', $IngestDownstream, '--ledger', $ingestLedger, '--label', 'ingest-delivered')
    Environment = @{}
    WorkingDirectory = $WorkingDirectory
    Readiness = $ingestReadiness
  }
  $collector = [pscustomobject]@{
    Name = 'collector'
    FileName = $CollectorExe
    Arguments = @('--config', $CollectorConfig)
    Environment = @{
      JIUWEN_COLLECTOR_TRACES_PATH = $collectorLedger
      P06_INGEST_TAP_URL = "http://127.0.0.1:$IngestTapPort"
      OBS_E2E_INGEST_TOKEN = $IngestToken
    }
    WorkingDirectory = $WorkingDirectory
    Readiness = $collectorReadiness
    # 394 MB 单线程冷启动：抬高优先级，避免被同机 JVM 压到极低 CPU 份额后「活着但不监听」。
    PriorityClass = 'High'
  }
  return @($export, $ingest, $collector)
}

function ConvertTo-P06PublicPlan {
  param([object[]]$Plan)
  $public = New-Object System.Collections.Generic.List[object]
  foreach ($spec in @($Plan)) {
    $names = New-Object System.Collections.Generic.List[string]
    foreach ($key in $spec.Environment.Keys) { $names.Add([string]$key) | Out-Null }
    $public.Add([pscustomobject]@{
      Name = [string]$spec.Name
      FileName = [string]$spec.FileName
      Arguments = [string[]]$spec.Arguments
      EnvironmentNames = $names.ToArray()
    }) | Out-Null
  }
  return $public.ToArray()
}

function Start-P06PlannedProcess {
  param($Spec, [Parameter(Mandatory)][string]$RunDirectory)
  $stdout = Join-Path $RunDirectory ($Spec.Name + '.log')
  $stderr = Join-Path $RunDirectory ($Spec.Name + '.err.log')
  $previous = @{}
  foreach ($key in $Spec.Environment.Keys) {
    $previous[$key] = [System.Environment]::GetEnvironmentVariable([string]$key, 'Process')
  }
  try {
    foreach ($key in $Spec.Environment.Keys) {
      [System.Environment]::SetEnvironmentVariable([string]$key, [string]$Spec.Environment[$key], 'Process')
    }
    $proc = Start-Process -FilePath $Spec.FileName -ArgumentList @($Spec.Arguments) -WorkingDirectory $Spec.WorkingDirectory `
      -PassThru -WindowStyle Hidden -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    # 本机 PowerShell 的 Start-Process 无 -PriorityClass 参数：collector 是 394 MB 的单线程冷启动，
    # 在 JVM/构建饱和时会被压到极低 CPU 份额（日志 0 字节、端口不监听），这里显式提到 High。
    if ($Spec.PSObject.Properties.Name -contains 'PriorityClass' -and $Spec.PriorityClass) {
      try { $proc.PriorityClass = [string]$Spec.PriorityClass }
      catch { Write-Warning ('set priority failed for {0}: {1}' -f $Spec.Name, $_.Exception.Message) }
    }
    return $proc
  } finally {
    foreach ($key in $Spec.Environment.Keys) {
      [System.Environment]::SetEnvironmentVariable([string]$key, $previous[$key], 'Process')
    }
  }
}

function Test-P06TcpReady {
  param([Parameter(Mandatory)][int]$Port, [int]$TimeoutMilliseconds = 1500)
  $client = $null
  try {
    $client = [System.Net.Sockets.TcpClient]::new()
    $task = $client.ConnectAsync('127.0.0.1', $Port)
    if (-not $task.Wait($TimeoutMilliseconds)) { return $false }
    return $client.Connected
  } catch {
    return $false
  } finally {
    if ($client) { $client.Dispose() }
  }
}

function Test-P06HttpReady {
  param([Parameter(Mandatory)][string]$Url, [int]$TimeoutSeconds = 3)
  try {
    $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec $TimeoutSeconds -ErrorAction Stop
    return ([int]$response.StatusCode -eq 200)
  } catch {
    return $false
  }
}

function Test-P06LogSignal {
  param([string[]]$Paths = @(), [string]$Pattern = '')
  if ([string]::IsNullOrWhiteSpace($Pattern)) { return $true }
  foreach ($path in @($Paths)) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { continue }
    try {
      $text = [System.IO.File]::ReadAllText($path)
    } catch {
      continue
    }
    if ($text -match $Pattern) { return $true }
  }
  return $false
}

function Wait-P06LayerReady {
  param(
    [Parameter(Mandatory)]$Spec,
    [Parameter(Mandatory)]$Record,
    [Parameter(Mandatory)][string]$RunDirectory,
    [int]$TimeoutSeconds = 20,
    # 探针用：给出路径时每次轮询追加一行 JSONL（时间戳、归属、端口、http/tcp、日志体积），
    # 用来区分「启动超时」「从未监听」「重定向没写进文件」。默认空串，行为与既有用例一致。
    [string]$DiagPath = ''
  )
  $readiness = $Spec.Readiness
  $ports = @($readiness.Ports)
  $logFiles = @($readiness.LogFiles | ForEach-Object { Join-Path $RunDirectory $_ })
  $ownedCount = 0
  $logOk = $false
  $httpOk = $false
  $tcpOk = $false
  $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
  do {
    try { $Record.Process.Refresh() } catch { }
    if ($Record.Process.HasExited) {
      return (New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail ("{0} exited before readiness (exit={1})" -f $Spec.Name, $Record.Process.ExitCode) -RunDirectory $RunDirectory -Records @($Record))
    }
    $ownedCount = 0
    $foreignOwners = @()
    foreach ($port in $ports) {
      $owners = @(Get-P06ListenOwners -Port $port)
      foreach ($owner in $owners) {
        if ([int]$owner -ne [int]$Record.Pid) { $foreignOwners += [int]$owner }
      }
      if ($owners -contains [int]$Record.Pid) { $ownedCount++ }
    }
    if ($foreignOwners.Count -gt 0) {
      # A port this layer must own is already held by a process that is not this layer.
      return (New-P06Result -Verdict 'RED' -Reason 'port-occupied' -Detail ("{0}: port held by foreign pid {1}" -f $Spec.Name, ($foreignOwners -join ',')) -RunDirectory $RunDirectory -Records @($Record) -Owners @($foreignOwners))
    }
    $allOwned = ($ports.Count -eq $ownedCount)
    $logOk = Test-P06LogSignal -Paths $logFiles -Pattern ([string]$readiness.LogPattern)
    $httpOk = if ([string]::IsNullOrWhiteSpace([string]$readiness.HttpProbe)) { $true } else { Test-P06HttpReady -Url ([string]$readiness.HttpProbe) }
    $tcpOk = $true
    foreach ($port in @($readiness.ConnectPorts)) {
      if (-not (Test-P06TcpReady -Port ([int]$port))) { $tcpOk = $false }
    }
    if (-not [string]::IsNullOrWhiteSpace($DiagPath)) {
      $exited = $false
      $exitCode = $null
      $cpuSeconds = $null
      $wsMb = $null
      try {
        $Record.Process.Refresh()
        $exited = [bool]$Record.Process.HasExited
        if ($exited) { $exitCode = $Record.Process.ExitCode }
        # 未退出时用 CPU 与工作集区分「还在初始化」和「挂住不动」。
        if (-not $exited) {
          $cpuSeconds = [Math]::Round($Record.Process.TotalProcessorTime.TotalSeconds, 1)
          $wsMb = [int]($Record.Process.WorkingSet64 / 1MB)
        }
      } catch { }
      $diag = [ordered]@{
        ts = (Get-Date).ToUniversalTime().ToString('o')
        layer = [string]$Spec.Name
        pid = [int]$Record.Pid
        exited = $exited
        exitCode = $exitCode
        owned = $ownedCount
        ports = @($ports)
        foreign = @($foreignOwners)
        cpuSeconds = $cpuSeconds
        wsMb = $wsMb
        logOk = $logOk
        httpOk = $httpOk
        tcpOk = $tcpOk
        logSizes = @($logFiles | ForEach-Object { if (Test-Path -LiteralPath $_) { (New-Object IO.FileInfo $_).Length } else { -1 } })
      }
      [IO.File]::AppendAllText($DiagPath, ((ConvertTo-Json -InputObject $diag -Compress) + "`n"), [Text.UTF8Encoding]::new($false))
    }
    if ($allOwned -and $logOk -and $httpOk -and $tcpOk) {
      return (New-P06Result -Verdict 'PASS' -Reason 'ok' -Detail ("{0} ready: owned={1}/{2} log={3} http={4} tcp={5}" -f $Spec.Name, $ownedCount, $ports.Count, $logOk, $httpOk, $tcpOk) -RunDirectory $RunDirectory -Records @($Record))
    }
    Start-Sleep -Milliseconds 250
  } while ((Get-Date) -lt $deadline)
  return (New-P06Result -Verdict 'RED' -Reason 'layer-not-ready' -Detail ("{0}: owned={1}/{2} log={3} http={4} tcp={5} after {6}s" -f $Spec.Name, $ownedCount, $ports.Count, $logOk, $httpOk, $tcpOk, $TimeoutSeconds) -RunDirectory $RunDirectory -Records @($Record))
}

function Invoke-P06SpanLayerLaunch {
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [Parameter(Mandatory)][string]$AllowedRoot,
    [Parameter(Mandatory)][int]$ExportTapPort,
    [Parameter(Mandatory)][int]$IngestTapPort,
    [Parameter(Mandatory)][string]$IngestDownstream,
    [Parameter(Mandatory)][string]$CollectorConfig,
    [Parameter(Mandatory)][string]$CollectorExe,
    [Parameter(Mandatory)][string]$JavaExe,
    [Parameter(Mandatory)][string]$ClassPath,
    [Parameter(Mandatory)][string]$WorkingDirectory,
    [string]$IngestToken = '',
    [switch]$VerifyBinding,
    [string]$BindRunId = '',
    [string]$BindAdapterScope = '',
    [string]$BindExportLedger = '',
    [string]$BindCollectorLedger = '',
    [string]$BindIngestLedger = '',
    [string]$BindPersistLedger = '',
    [string]$BindReportPath = '',
    [string[]]$BindAllowedScopes = @(),
    [string]$BindAdapterScopePrefix = '',
    [switch]$VerifyReadiness,
    [int]$ReadinessTimeoutSeconds = 20,
    [scriptblock]$AfterPrecheckAction = $null,
    [scriptblock]$StartAction = $null
  )
  if ($ExportTapPort -eq $IngestTapPort) {
    return (New-P06LaunchResult -ResourceResult (New-P06Result -Verdict 'RED' -Reason 'duplicate-port' -Detail ("export={0} ingest={1}" -f $ExportTapPort, $IngestTapPort)))
  }
  $config = Test-P06CollectorConfig -Path $CollectorConfig
  if ($config.Verdict -ne 'PASS') { return (New-P06LaunchResult -ResourceResult $config) }
  foreach ($pair in @(
      @($CollectorExe, 'collector exe'),
      @($JavaExe, 'java exe'),
      @($WorkingDirectory, 'working directory')
  )) {
    if (-not (Test-Path -LiteralPath $pair[0])) {
      return (New-P06LaunchResult -ResourceResult (New-P06Result -Verdict 'RED' -Reason 'missing-input' -Detail $pair[1]))
    }
  }
  $classFound = $false
  foreach ($entry in ($ClassPath -split ';')) {
    if ([string]::IsNullOrWhiteSpace($entry)) { continue }
    $classFile = Join-Path $entry 'OtlpTraceTap.class'
    if (Test-Path -LiteralPath $classFile -PathType Leaf) { $classFound = $true }
  }
  if (-not $classFound) {
    return (New-P06LaunchResult -ResourceResult (New-P06Result -Verdict 'RED' -Reason 'missing-input' -Detail 'OtlpTraceTap.class'))
  }
  if ([string]::IsNullOrWhiteSpace($IngestToken) -or $IngestToken.Length -lt 16) {
    return (New-P06LaunchResult -ResourceResult (New-P06Result -Verdict 'RED' -Reason 'missing-input' -Detail 'ingest token'))
  }
  $ports = @($ExportTapPort, $IngestTapPort, $script:P06FixedCollectorPort, $script:P06FixedPrometheusPort)
  $distinct = @($ports | Select-Object -Unique)
  if ($distinct.Count -ne $ports.Count) {
    return (New-P06LaunchResult -ResourceResult (New-P06Result -Verdict 'RED' -Reason 'port-collision' -Detail ($ports -join ',')))
  }
  $initialized = Initialize-P06RunDirectory -RunDirectory $RunDirectory -AllowedRoot $AllowedRoot -Ports $ports -HoldLock
  if ($initialized.Verdict -ne 'PASS') { return (New-P06LaunchResult -ResourceResult $initialized) }
  # The same run lifecycle lock the resumer takes is held across every layer start,
  # readiness gate and the binding gate. On PASS it is returned to the caller, which
  # releases it only after recycling this round's own processes.
  $lock = $initialized.Lock
  $releaseRunLock = {
    param([string]$Verdict, [string]$Reason)
    if ($lock) { Exit-P06RunLock -Lock $lock -Outcome 'released' -Verdict $Verdict -Reason $Reason }
  }
  if ($AfterPrecheckAction) {
    # Test seam for the timing takeover: the precheck and the create-only directory
    # already happened, and the marker exists, but no layer has been started yet.
    & $AfterPrecheckAction $initialized.RunDirectory
  }
  $plan = @(Get-P06SpanLayerPlan -RunDirectory $initialized.RunDirectory -ExportTapPort $ExportTapPort -IngestTapPort $IngestTapPort `
      -IngestDownstream $IngestDownstream -CollectorConfig $CollectorConfig -CollectorExe $CollectorExe -JavaExe $JavaExe `
      -ClassPath $ClassPath -IngestToken $IngestToken -WorkingDirectory $WorkingDirectory)
  $publicPlan = @(ConvertTo-P06PublicPlan -Plan $plan)
  $records = New-Object System.Collections.Generic.List[object]
  foreach ($spec in $plan) {
    try {
      if ($StartAction) { $process = & $StartAction $spec }
      else { $process = Start-P06PlannedProcess -Spec $spec -RunDirectory $initialized.RunDirectory }
    } catch {
      $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
      & $releaseRunLock 'RED' 'startup-failed'
      $failed = New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $_.Exception.Message -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup
      return (New-P06LaunchResult -ResourceResult $failed -Plan $publicPlan)
    }
    $registered = Register-P06StartedProcess -Process $process -Name $spec.Name
    if ($registered.Verdict -ne 'PASS') {
      $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
      & $releaseRunLock 'RED' 'startup-failed'
      $failed = New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $registered.Detail -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup
      return (New-P06LaunchResult -ResourceResult $failed -Plan $publicPlan)
    }
    $owned = $registered.Records[0]
    if ($VerifyReadiness) {
      # Per-layer readiness: listen socket ownership plus a real application signal.
      # "The process is still alive" is not readiness and cannot pass this gate.
      $ready = Wait-P06LayerReady -Spec $spec -Record $owned -RunDirectory $initialized.RunDirectory -TimeoutSeconds $ReadinessTimeoutSeconds
      $records.Add($owned) | Out-Null
      if ($ready.Verdict -ne 'PASS') {
        $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
        & $releaseRunLock 'RED' $ready.Reason
        $failed = New-P06Result -Verdict 'RED' -Reason $ready.Reason -Detail ("{0}: {1}" -f $ready.Reason, $ready.Detail) -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup -Owners @($ready.Owners)
        return (New-P06LaunchResult -ResourceResult $failed -Plan $publicPlan)
      }
      continue
    }
    $surviveUntil = (Get-Date).AddSeconds(1)
    do {
      try { $owned.Process.Refresh() } catch { }
      if ($owned.Process.HasExited) {
        $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
        & $releaseRunLock 'RED' 'startup-failed'
        $failed = New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail ("{0} exited within the start window" -f $spec.Name) -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup
        return (New-P06LaunchResult -ResourceResult $failed -Plan $publicPlan)
      }
      if ((Get-Date) -ge $surviveUntil) { break }
      Start-Sleep -Milliseconds 100
    } while ($true)
    $records.Add($owned) | Out-Null
  }
  if ($VerifyBinding) {
    # The formal path runs the evidence-binding gate before it accepts the round.
    # A non-PASS verdict is propagated as-is, and every owned process is recycled.
    if (-not (Get-Command Invoke-P06BindingCheck -ErrorAction SilentlyContinue)) {
      . (Join-Path $PSScriptRoot 'p06_evidence_bind.ps1')
    }
    $bind = Invoke-P06BindingCheck -RunDirectory $initialized.RunDirectory -RunId $BindRunId `
      -Export $BindExportLedger -Collector $BindCollectorLedger -Ingest $BindIngestLedger -Persist $BindPersistLedger `
      -AdapterScope $BindAdapterScope -AllowedScopes $BindAllowedScopes -AdapterScopePrefix $BindAdapterScopePrefix -ReportPath $BindReportPath
    if ($bind.Verdict -ne 'PASS') {
      $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
      & $releaseRunLock $bind.Verdict $bind.Reason
      $blocked = New-P06Result -Verdict $bind.Verdict -Reason $bind.Reason -Detail ("binding gate blocked acceptance: {0}" -f $bind.Detail) -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup
      return (New-P06LaunchResult -ResourceResult $blocked -Plan $publicPlan)
    }
  }
  $saved = Save-P06Ownership -RunDirectory $initialized.RunDirectory -Records @($records.ToArray())
  if ($saved.Verdict -ne 'PASS') {
    $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
    & $releaseRunLock 'RED' 'startup-failed'
    $failed = New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail ("ownership save rejected: {0} {1}" -f $saved.Reason, $saved.Detail) -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup
    return (New-P06LaunchResult -ResourceResult $failed -Plan $publicPlan)
  }
  $ok = New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Lock $lock
  return (New-P06LaunchResult -ResourceResult $ok -Plan $publicPlan)
}

if ($MyInvocation.InvocationName -ne '.') {
  Write-Output 'p06_span_layer_launch.ps1 is a library. Dot-source it. It does not start a stack.'
  exit 2
}
