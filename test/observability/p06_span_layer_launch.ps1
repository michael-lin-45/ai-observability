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
  $export = [pscustomobject]@{
    Name = 'export-tap'
    FileName = $JavaExe
    Arguments = @('-cp', $ClassPath, 'OtlpTraceTap', '--port', "$ExportTapPort", '--downstream', "http://127.0.0.1:$script:P06FixedCollectorPort", '--ledger', $exportLedger, '--label', 'sdk-export')
    Environment = @{}
    WorkingDirectory = $WorkingDirectory
  }
  $ingest = [pscustomobject]@{
    Name = 'ingest-tap'
    FileName = $JavaExe
    Arguments = @('-cp', $ClassPath, 'OtlpTraceTap', '--port', "$IngestTapPort", '--downstream', $IngestDownstream, '--ledger', $ingestLedger, '--label', 'ingest-delivered')
    Environment = @{}
    WorkingDirectory = $WorkingDirectory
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
    return Start-Process -FilePath $Spec.FileName -ArgumentList @($Spec.Arguments) -WorkingDirectory $Spec.WorkingDirectory `
      -PassThru -WindowStyle Hidden -RedirectStandardOutput $stdout -RedirectStandardError $stderr
  } finally {
    foreach ($key in $Spec.Environment.Keys) {
      [System.Environment]::SetEnvironmentVariable([string]$key, $previous[$key], 'Process')
    }
  }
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
    [scriptblock]$StartAction = $null
  )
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
  $initialized = Initialize-P06RunDirectory -RunDirectory $RunDirectory -AllowedRoot $AllowedRoot -Ports $ports
  if ($initialized.Verdict -ne 'PASS') { return (New-P06LaunchResult -ResourceResult $initialized) }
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
      $failed = New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $_.Exception.Message -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup
      return (New-P06LaunchResult -ResourceResult $failed -Plan $publicPlan)
    }
    $registered = Register-P06StartedProcess -Process $process -Name $spec.Name
    if ($registered.Verdict -ne 'PASS') {
      $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
      $failed = New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $registered.Detail -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup
      return (New-P06LaunchResult -ResourceResult $failed -Plan $publicPlan)
    }
    $owned = $registered.Records[0]
    $surviveUntil = (Get-Date).AddSeconds(1)
    do {
      try { $owned.Process.Refresh() } catch { }
      if ($owned.Process.HasExited) {
        $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
        $failed = New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail ("{0} exited within the start window" -f $spec.Name) -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup
        return (New-P06LaunchResult -ResourceResult $failed -Plan $publicPlan)
      }
      if ((Get-Date) -ge $surviveUntil) { break }
      Start-Sleep -Milliseconds 100
    } while ($true)
    $records.Add($owned) | Out-Null
  }
  try {
    Save-P06Ownership -RunDirectory $initialized.RunDirectory -Records @($records.ToArray())
  } catch {
    $cleanup = Invoke-P06OwnedCleanup -Records @($records.ToArray())
    $failed = New-P06Result -Verdict 'RED' -Reason 'startup-failed' -Detail $_.Exception.Message -RunDirectory $initialized.RunDirectory -Records @($records.ToArray()) -Cleanup $cleanup
    return (New-P06LaunchResult -ResourceResult $failed -Plan $publicPlan)
  }
  $ok = New-P06Result -Verdict 'PASS' -Reason 'ok' -RunDirectory $initialized.RunDirectory -Records @($records.ToArray())
  return (New-P06LaunchResult -ResourceResult $ok -Plan $publicPlan)
}

if ($MyInvocation.InvocationName -ne '.') {
  Write-Output 'p06_span_layer_launch.ps1 is a library. Dot-source it. It does not start a stack.'
  exit 2
}
