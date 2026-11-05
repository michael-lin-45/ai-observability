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
  # A record that declares its own parse failure is not "a record with some valid spans":
  # expanding spans must not drop the sibling parseError. Fixed reason code: parse-error.
  $errorProperty = $Record.PSObject.Properties['parseError']
  if ($errorProperty -and -not [string]::IsNullOrWhiteSpace([string]$errorProperty.Value)) {
    throw [System.InvalidOperationException]::new('parse-error: ' + [string]$errorProperty.Value)
  }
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
  $document = $null
  $documentParsed = $false
  if ($text.StartsWith('[') -or $text.StartsWith('{')) {
    try {
      $document = ConvertFrom-Json -InputObject $text
      $documentParsed = $true
    } catch {
      # 多个 JSON 文档逐行拼接（tap 台账/collector JSONL），转逐行解析。
    }
  }
  if ($documentParsed) {
    # Expand is outside the JSON try: a record-level parseError must propagate instead of
    # silently degrading into a line-by-line retry that could still look valid.
    foreach ($item in @($document)) {
      foreach ($span in @(Expand-P06Record -Record $item)) { $spans.Add($span) | Out-Null }
    }
    return $spans.ToArray()
  }
  $lineNo = 0
  foreach ($line in ($text -split "`r?`n")) {
    $lineNo++
    if ([string]::IsNullOrWhiteSpace($line)) { continue }
    try {
      $record = ConvertFrom-Json -InputObject $line
    } catch {
      throw [System.InvalidOperationException]::new(("parse-error: line {0} in {1}: {2}" -f $lineNo, $Path, $_.Exception.Message))
    }
    foreach ($span in @(Expand-P06Record -Record $record)) { $spans.Add($span) | Out-Null }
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
    [string[]]$AllowedScopes = @(),
    [string]$AdapterScopePrefix = '',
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
  try {
    foreach ($source in @($Export, $Collector, $Ingest, $Persist)) {
      foreach ($id in @(Get-P06SessionIds -Spans @(Read-P06SpanLedger -Path $source))) {
        if (-not $sessionIds.Contains([string]$id)) { $sessionIds.Add([string]$id) | Out-Null }
      }
    }
  } catch {
    $message = $_.Exception.Message
    if ($message -like '*parse-error*') {
      return (New-P06BindResult -Verdict 'RED' -Reason 'parse-error' -Detail $message -RunId $resolvedRunId -AdapterScope $AdapterScope)
    }
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'ledger-unreadable' -Detail $message -RunId $resolvedRunId -AdapterScope $AdapterScope)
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
  $declaredScopes = @($AllowedScopes | Where-Object { -not [string]::IsNullOrWhiteSpace([string]$_) } | ForEach-Object { [string]$_ })
  if ($declaredScopes.Count -eq 0) {
    # The old "zero hits on one meter scope" reading cannot distinguish no increment
    # from a meter/scope mismatch. Without a declared SDK scope inventory, refuse to pass.
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'adapter-scope-unverified' -Detail 'no SDK scope allowlist declared; meter-scope zero hit alone cannot decide adapter increment' -RunId $resolvedRunId -AdapterScope $AdapterScope)
  }
  if (-not (Test-Path -LiteralPath $RecomputeScript -PathType Leaf)) {
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'recompute-missing' -Detail $RecomputeScript -RunId $resolvedRunId -AdapterScope $AdapterScope)
  }
  $arguments = @('-X', 'utf8', $RecomputeScript, '--export', $Export, '--collector', $Collector, '--ingest', $Ingest, '--persist', $Persist, '--run-id', $resolvedRunId, '--adapter-scope', $AdapterScope)
  foreach ($scope in $declaredScopes) { $arguments += @('--allowed-scope', $scope) }
  if (-not [string]::IsNullOrWhiteSpace($AdapterScopePrefix)) { $arguments += @('--adapter-scope-prefix', $AdapterScopePrefix) }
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
  $unregistered = @($report.adapterZeroProof.unregisteredScopes)
  if ($unregistered.Count -gt 0) {
    return (New-P06BindResult -Verdict 'RED' -Reason 'unregistered-scope' -Detail ([string]$report.summary) -RunId $resolvedRunId -AdapterScope $AdapterScope -Report $report)
  }
  if ([string]$report.verdict -eq 'PASS') {
    return (New-P06BindResult -Verdict 'PASS' -Reason 'ok' -Detail 'identity bound; adapter increment decided by exhaustive SDK scope inventory' -RunId $resolvedRunId -AdapterScope $AdapterScope -Report $report)
  }
  if ([string]$report.verdict -eq 'UNDECIDED') {
    return (New-P06BindResult -Verdict 'UNDECIDED' -Reason 'recompute-undecided' -Detail ([string]$report.summary) -RunId $resolvedRunId -AdapterScope $AdapterScope -Report $report)
  }
  return (New-P06BindResult -Verdict 'RED' -Reason 'recompute-red' -Detail ([string]$report.summary) -RunId $resolvedRunId -AdapterScope $AdapterScope -Report $report)
}

function Get-P06DirectoryDigest {
  # Aggregate digest over sorted relative paths plus per-file SHA-256, so an exploded
  # classpath can be re-derived and compared instead of trusted by directory name.
  param([Parameter(Mandatory)][string]$Path)
  $lines = New-Object System.Collections.Generic.List[string]
  foreach ($file in @(Get-ChildItem -LiteralPath $Path -Recurse -File -Force | Sort-Object FullName)) {
    $relative = $file.FullName.Substring($Path.Length).TrimStart('\', '/').Replace('\', '/')
    $lines.Add(($relative + '=' + (Get-FileHash -Algorithm SHA256 -LiteralPath $file.FullName).Hash)) | Out-Null
  }
  $text = $lines -join "`n"
  $sha = [System.Security.Cryptography.SHA256]::Create()
  try {
    $bytes = $sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($text))
    return (($bytes | ForEach-Object { $_.ToString('x2') }) -join '')
  } finally { $sha.Dispose() }
}

function Get-P06GitProvenance {
  # Records which commit / worktree state an executing input was taken from.
  param([Parameter(Mandatory)][string]$Repo, [Parameter(Mandatory)][string]$Path)
  $head = (& git -C $Repo rev-parse HEAD 2>$null | Out-String).Trim()
  if ($LASTEXITCODE -ne 0) { throw "git rev-parse HEAD failed in $Repo" }
  $status = (& git -C $Repo status --porcelain -- $Path 2>$null | Out-String).Trim()
  return [pscustomobject]@{
    headCommit = $head
    pathStatus = $status
    worktreeClean = [string]::IsNullOrWhiteSpace($status)
  }
}

function Write-P06ExecutionSourceBinding {
  # Binds the *actually executed* inputs (fixture script, git-exported reranker snapshot,
  # exploded application classpath, toolchain) to their provenance and loading method.
  # A missing or re-hashed input is source-binding-unverified; nothing is inferred.
  param(
    [Parameter(Mandatory)][string]$RunDirectory,
    [Parameter(Mandatory)][object[]]$Entries
  )
  $rows = New-Object System.Collections.Generic.List[object]
  $problems = New-Object System.Collections.Generic.List[object]
  foreach ($entry in @($Entries)) {
    $row = [ordered]@{
      role = [string]$entry.role
      path = [string]$entry.path
      kind = [string]$entry.kind
      sourceRef = [string]$entry.sourceRef
      sourceCommit = [string]$entry.sourceCommit
      sourceState = [string]$entry.sourceState
      loading = [string]$entry.loading
      digestMode = if ($entry.digestMode) { [string]$entry.digestMode } else { 'file' }
    }
    if (-not (Test-Path -LiteralPath $row.path)) {
      $row['sha256'] = ''
      $row['verified'] = $false
      $problems.Add([ordered]@{ role = $row.role; reason = 'source-binding-missing'; detail = $row.path }) | Out-Null
      $rows.Add($row) | Out-Null
      continue
    }
    if ($row.digestMode -eq 'directory') {
      $row['sha256'] = Get-P06DirectoryDigest -Path $row.path
      $row['files'] = @(Get-ChildItem -LiteralPath $row.path -Recurse -File -Force).Count
    } else {
      $row['sha256'] = (Get-FileHash -Algorithm SHA256 -LiteralPath $row.path).Hash.ToLower()
    }
    if (-not [string]::IsNullOrWhiteSpace([string]$entry.expectedSha256)) {
      $expected = ([string]$entry.expectedSha256).ToLower()
      if ($row['sha256'] -ne $expected) {
        $row['verified'] = $false
        $problems.Add([ordered]@{ role = $row.role; reason = 'source-binding-unverified'; detail = ("expected={0} actual={1}" -f $expected, $row['sha256']) }) | Out-Null
      } else {
        $row['verified'] = $true
      }
    } else {
      $row['verified'] = $true
    }
    $rows.Add($row) | Out-Null
  }
  $document = [ordered]@{
    capturedAt = (Get-Date).ToString('o')
    runDirectory = $RunDirectory
    entries = @($rows.ToArray())
    problems = @($problems.ToArray())
  }
  [System.IO.File]::WriteAllText((Join-Path $RunDirectory 'source-bind.json'), (ConvertTo-Json -InputObject $document -Depth 8), [System.Text.UTF8Encoding]::new($false))
  if ($problems.Count -gt 0) {
    return (New-P06BindResult -Verdict 'RED' -Reason ([string]$problems[0].reason) -Detail ("{0}: {1}" -f $problems[0].role, $problems[0].detail) -Report $document)
  }
  return (New-P06BindResult -Verdict 'PASS' -Reason 'ok' -Detail ("source binding recorded: {0} input(s)" -f $rows.Count) -Report $document)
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
