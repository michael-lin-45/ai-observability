# P06 evidence binding contract (design section 3.6).
# Dot-source this file. Running it directly does not start a stack.

$script:P06BindLibrary = $true

function New-P06BindResult {
  param(
    [Parameter(Mandatory)][string]$Verdict,
    [Parameter(Mandatory)][string]$Reason,
    [string]$Detail = '',
    [string]$RunId = '',
    [string]$AdapterScope = '',
    [int]$AdapterHits = 0,
    [object]$Report = $null,
    [object]$Hashes = $null
  )
  [pscustomobject]@{
    Verdict = $Verdict
    Reason = $Reason
    Detail = $Detail
    RunId = $RunId
    AdapterScope = $AdapterScope
    AdapterHits = $AdapterHits
    Report = $Report
    Hashes = $Hashes
  }
}

function Expand-P06Record {
  # 台账原件的三种形状：OTLP resourceSpans 文档、tap 记录 {"spans":[...]}、单条 span。
  # 读端必须按原件形状展开，不能要求上游为适配读端改写证据。
  param($Record)
  if (-not $Record) { return @() }
  $out = New-Object System.Collections.Generic.List[object]
  if ($Record.resourceSpans) {
    foreach ($resource in @($Record.resourceSpans)) {
      foreach ($scope in @($resource.scopeSpans)) {
        $scopeName = $scope.scope.name
        foreach ($span in @($scope.spans)) {
          $entry = $span | Select-Object *
          $entry | Add-Member -NotePropertyName '_scope' -NotePropertyValue $scopeName -Force
          $out.Add($entry) | Out-Null
        }
      }
    }
    return $out.ToArray()
  }
  $names = @($Record.PSObject.Properties.Name)
  if ($names -contains 'spans') {
    foreach ($span in @($Record.spans)) { $out.Add($span) | Out-Null }
    return $out.ToArray()
  }
  $out.Add($Record) | Out-Null
  return $out.ToArray()
}

function Read-P06SpanLedger {
  param([Parameter(Mandatory)][string]$Path)
  if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { throw "ledger missing: $Path" }
  $text = [System.IO.File]::ReadAllText($Path).Trim()
  if ([string]::IsNullOrWhiteSpace($text)) { return @() }
  $spans = New-Object System.Collections.Generic.List[object]
  if ($text.StartsWith('[')) {
    foreach ($item in @(ConvertFrom-Json -InputObject $text)) {
      foreach ($span in @(Expand-P06Record -Record $item)) { $spans.Add($span) | Out-Null }
    }
    return $spans.ToArray()
  }
  if ($text.StartsWith('{')) {
    try {
      $document = ConvertFrom-Json -InputObject $text
      foreach ($span in @(Expand-P06Record -Record $document)) { $spans.Add($span) | Out-Null }
      return $spans.ToArray()
    } catch {
      # 多个 JSON 文档逐行拼接（tap 台账/collector JSONL），转逐行解析。
    }
  }
  foreach ($line in ($text -split "`r?`n")) {
    if ([string]::IsNullOrWhiteSpace($line)) { continue }
    foreach ($span in @(Expand-P06Record -Record (ConvertFrom-Json -InputObject $line))) { $spans.Add($span) | Out-Null }
  }
  return $spans.ToArray()
}

function Get-P06AttributeMap {
  # 属性在原件里两种形状：OTLP/collector 的 [{key,value:{stringValue}}] 数组与已扁平的对象。
  param($Attributes)
  $map = @{}
  if (-not $Attributes) { return $map }
  if ($Attributes -is [System.Array]) {
    foreach ($item in $Attributes) {
      $key = [string]$item.key
      if ([string]::IsNullOrWhiteSpace($key)) { continue }
      $value = $item.value
      if ($value -is [pscustomobject]) {
        foreach ($candidate in @('stringValue', 'intValue', 'doubleValue', 'boolValue')) {
          if ($null -ne $value.$candidate) { $map[$key] = [string]$value.$candidate; break }
        }
      } elseif ($null -ne $value) {
        $map[$key] = [string]$value
      }
    }
    return $map
  }
  foreach ($name in @($Attributes.PSObject.Properties.Name)) { $map[$name] = [string]$Attributes.$name }
  return $map
}

function Get-P06SessionIds {
  param([object[]]$Spans = @())
  $ids = New-Object System.Collections.Generic.List[string]
  foreach ($span in @($Spans)) {
    foreach ($key in @('session.id', 'session_id', 'conversation_id', 'conversationId', 'runId', 'run_id')) {
      $value = $span.$key
      if ($value -and -not $ids.Contains([string]$value)) { $ids.Add([string]$value) | Out-Null }
    }
    $attributes = Get-P06AttributeMap -Attributes $span.attributes
    foreach ($key in @('session.id', 'session_id', 'conversation_id', 'conversationId', 'run.id')) {
      $value = $attributes[$key]
      if ($value -and -not $ids.Contains([string]$value)) { $ids.Add([string]$value) | Out-Null }
    }
  }
  return $ids.ToArray()
}

function Invoke-P06BindingCheck {
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [string]$RunId = '',
    [Parameter(Mandatory)][string]$Export,
    [Parameter(Mandatory)][string]$Collector,
    [Parameter(Mandatory)][string]$Ingest,
    [Parameter(Mandatory)][string]$Persist,
    [string]$AdapterScope = '',
    [string]$PythonExe = 'python',
    [string]$RecomputeScript = (Join-Path $PSScriptRoot 'jiuwen_sdk_span_source_diff.py'),
    [string]$ReportPath = ''
  )
  $resolvedRunId = $RunId
  if ([string]::IsNullOrWhiteSpace($resolvedRunId)) {
    $resolvedRunId = Split-Path -Leaf ($RunDirectory.TrimEnd('\', '/'))
  }
  if ([string]::IsNullOrWhiteSpace($resolvedRunId)) {
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'run-id-missing' -Detail 'runId cannot be read from the run directory name')
  }
  foreach ($pair in @(
      @($Export, 'export'),
      @($Collector, 'collector'),
      @($Ingest, 'ingest'),
      @($Persist, 'persist')
  )) {
    if (-not (Test-Path -LiteralPath $pair[0] -PathType Leaf)) {
      return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'layer-missing' -Detail ("{0} ledger missing: {1}" -f $pair[1], $pair[0]) -RunId $resolvedRunId -AdapterScope $AdapterScope)
    }
  }
  $sessionIds = New-Object System.Collections.Generic.List[string]
  foreach ($source in @($Export, $Collector, $Ingest, $Persist)) {
    foreach ($id in @(Get-P06SessionIds -Spans @(Read-P06SpanLedger -Path $source))) {
      if (-not $sessionIds.Contains([string]$id)) { $sessionIds.Add([string]$id) | Out-Null }
    }
  }
  if ($sessionIds.Count -eq 0) {
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'identity-missing' -Detail 'no session id in this run ledger' -RunId $resolvedRunId -AdapterScope $AdapterScope)
  }
  $foreign = @($sessionIds | Where-Object { $_ -ne $resolvedRunId })
  if ($foreign.Count -gt 0) {
    return (New-P06BindResult -Verdict 'RED' -Reason 'identity-unbound' -Detail ("runId={0} sessions={1}" -f $resolvedRunId, ($sessionIds -join ',')) -RunId $resolvedRunId -AdapterScope $AdapterScope)
  }
  if ([string]::IsNullOrWhiteSpace($AdapterScope)) {
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'adapter-scope-missing' -Detail 'adapterScope is required; an empty hit list is not zero hits' -RunId $resolvedRunId)
  }
  if (-not (Test-Path -LiteralPath $RecomputeScript -PathType Leaf)) {
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'recompute-missing' -Detail $RecomputeScript -RunId $resolvedRunId -AdapterScope $AdapterScope)
  }
  $arguments = @('-X', 'utf8', $RecomputeScript, '--export', $Export, '--collector', $Collector, '--ingest', $Ingest, '--persist', $Persist, '--run-id', $resolvedRunId, '--adapter-scope', $AdapterScope)
  if (-not [string]::IsNullOrWhiteSpace($ReportPath)) { $arguments += @('--report', $ReportPath) }
  $output = & $PythonExe @arguments 2>&1
  $exitCode = $LASTEXITCODE
  $reportText = if (-not [string]::IsNullOrWhiteSpace($ReportPath) -and (Test-Path -LiteralPath $ReportPath -PathType Leaf)) {
    [System.IO.File]::ReadAllText($ReportPath)
  } else {
    ($output | Out-String)
  }
  try {
    $report = ConvertFrom-Json -InputObject $reportText
  } catch {
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'recompute-unreadable' -Detail ("exit={0} {1}" -f $exitCode, $_.Exception.Message) -RunId $resolvedRunId -AdapterScope $AdapterScope)
  }
  $hits = @($report.adapterHits)
  if ($hits.Count -gt 0) {
    return (New-P06BindResult -Verdict 'RED' -Reason 'adapter-increment' -Detail ("adapterHits={0}" -f $hits.Count) -RunId $resolvedRunId -AdapterScope $AdapterScope -AdapterHits $hits.Count -Report $report)
  }
  if ([string]$report.verdict -eq 'PASS') {
    return (New-P06BindResult -Verdict 'PASS' -Reason 'ok' -Detail 'identity and adapter scope bound' -RunId $resolvedRunId -AdapterScope $AdapterScope -Report $report)
  }
  if ([string]$report.verdict -eq 'UNDECIDED') {
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'recompute-undecided' -Detail ([string]$report.summary) -RunId $resolvedRunId -AdapterScope $AdapterScope -Report $report)
  }
  return (New-P06BindResult -Verdict 'RED' -Reason 'recompute-red' -Detail ([string]$report.summary) -RunId $resolvedRunId -AdapterScope $AdapterScope -Report $report)
}

function Get-P06FreezeHashes {
  param([Parameter(Mandatory)][string]$Directory)
  if (-not (Test-Path -LiteralPath $Directory -PathType Container)) { throw "freeze directory missing: $Directory" }
  $map = [ordered]@{}
  foreach ($file in @(Get-ChildItem -LiteralPath $Directory -Recurse -File -Force | Sort-Object FullName)) {
    $map[[string]$file.FullName] = (Get-FileHash -Algorithm SHA256 -LiteralPath $file.FullName).Hash
  }
  return $map
}

function Compare-P06FreezeHashes {
  param(
    [Parameter(Mandatory)]$PreStart,
    [Parameter(Mandatory)]$PostRun,
    [string]$RunDirectory = ''
  )
  $before = @($PreStart.Keys | Sort-Object)
  $after = @($PostRun.Keys | Sort-Object)
  if (($before -join "`n") -ne ($after -join "`n")) {
    return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-mutated' -Detail 'freeze tree gained or lost a file' -Hashes $PostRun)
  }
  foreach ($path in $before) {
    if ([string]$PreStart[$path] -ne [string]$PostRun[$path]) {
      return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-mutated' -Detail ("bytes changed: {0}" -f $path) -Hashes $PostRun)
    }
  }
  return (New-P06BindResult -Verdict 'PASS' -Reason 'ok' -Detail 'preStartHashes == postRunHashes' -Hashes $PostRun)
}

function Test-P06FreezeManifest {
  param(
    [Parameter(Mandatory)][string]$ManifestPath,
    [string]$HashesPath = ''
  )
  if (-not (Test-Path -LiteralPath $ManifestPath -PathType Leaf)) {
    return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-incomplete' -Detail ("manifest missing: {0}" -f $ManifestPath))
  }
  try {
    $manifest = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($ManifestPath))
  } catch {
    return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-incomplete' -Detail ("manifest unreadable: {0}" -f $_.Exception.Message))
  }
  $missing = New-Object System.Collections.Generic.List[string]
  foreach ($key in @('backendJar', 'balanceJar', 'agentJar', 'protobufJar', 'otlpJar', 'collectorConfig', 'schemaSource')) {
    if (-not $manifest.$key -or -not $manifest.$key.path -or -not $manifest.$key.sha256) { $missing.Add($key) | Out-Null }
  }
  $ext = @($manifest.extJars)
  if ($ext.Count -lt 4) { $missing.Add('extJars(four)') | Out-Null }
  foreach ($item in $ext) {
    if (-not $item.path -or -not $item.sha256) { $missing.Add('extJars(entry)') | Out-Null }
  }
  $tap = @($manifest.tapClasses)
  if ($tap.Count -eq 0) { $missing.Add('tapClasses') | Out-Null }
  foreach ($item in $tap) {
    if (-not $item.path -or -not $item.sha256) { $missing.Add('tapClasses(entry)') | Out-Null }
  }
  if ([string]::IsNullOrWhiteSpace([string]$manifest.sourceCommit)) { $missing.Add('sourceCommit') | Out-Null }
  foreach ($key in @('pwsh', 'java', 'python')) {
    if (-not $manifest.toolchain -or [string]::IsNullOrWhiteSpace([string]$manifest.toolchain.$key)) { $missing.Add("toolchain.$key") | Out-Null }
  }
  if ($missing.Count -gt 0) {
    return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-incomplete' -Detail ($missing -join ','))
  }
  $entries = New-Object System.Collections.Generic.List[object]
  foreach ($key in @('backendJar', 'balanceJar', 'agentJar', 'protobufJar', 'otlpJar', 'collectorConfig', 'schemaSource')) {
    $entries.Add($manifest.$key) | Out-Null
  }
  foreach ($item in $ext) { $entries.Add($item) | Out-Null }
  foreach ($item in $tap) { $entries.Add($item) | Out-Null }
  $hashes = [ordered]@{}
  foreach ($entry in $entries) {
    $path = [string]$entry.path
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
      return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-incomplete' -Detail ("listed artifact missing: {0}" -f $path))
    }
    $actual = (Get-FileHash -Algorithm SHA256 -LiteralPath $path).Hash
    if ($actual -ne [string]$entry.sha256) {
      return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-mutated' -Detail ("pre-start sha mismatch: {0}" -f $path))
    }
    $hashes[$path] = $actual
  }
  if (-not [string]::IsNullOrWhiteSpace($HashesPath)) {
    $json = ConvertTo-Json -InputObject $hashes -Depth 4
    [System.IO.File]::WriteAllText($HashesPath, $json, [System.Text.UTF8Encoding]::new($false))
  }
  return (New-P06BindResult -Verdict 'PASS' -Reason 'ok' -Detail 'manifest complete and pre-start hashes recorded' -Hashes $hashes)
}

if ($MyInvocation.InvocationName -ne '.') {
  Write-Output 'p06_evidence_bind.ps1 is a library. Dot-source it. It does not start a stack.'
  exit 2
}
