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

$script:P06SourceRequiredRoles = @('fixture-model', 'mock-reranker-snapshot', 'balance-exploded-classpath', 'java', 'python')

function Get-P06SourceEntryCanonical {
  # Fixed field order so the frozen baseline and the runtime rows hash identically.
  # pathMode says how the executed input is produced from its pinned source:
  #   literal                 the shown path is loaded as-is
  #   git-blob-derived        a snapshot from sourceCommit:sourceRef, never implicit HEAD
  #   jar-extraction-derived  a directory unpacked into the run dir from a frozen jar
  param($Entry)
  return [ordered]@{
    role = [string]$Entry.role
    kind = [string]$Entry.kind
    pathMode = if ($Entry.pathMode) { [string]$Entry.pathMode } else { 'literal' }
    path = ([string]$Entry.path).Replace('\', '/')
    sourceRef = [string]$Entry.sourceRef
    sourceCommit = [string]$Entry.sourceCommit
    sourceState = [string]$Entry.sourceState
    loading = [string]$Entry.loading
    digestMode = if ($Entry.digestMode) { [string]$Entry.digestMode } else { 'file' }
    expectedSha256 = if ($Entry.expectedSha256) { ([string]$Entry.expectedSha256).ToLower() } else { '' }
    sourceSha256 = if ($Entry.sourceSha256) { ([string]$Entry.sourceSha256).ToLower() } else { '' }
    version = [string]$Entry.version
    blobSha256 = if ($Entry.blobSha256) { ([string]$Entry.blobSha256).ToLower() } else { '' }
  }
}

function Get-P06BytesSha256 {
  param([Parameter(Mandatory)][AllowEmptyCollection()][byte[]]$Bytes)
  $sha = [System.Security.Cryptography.SHA256]::Create()
  try {
    $hash = $sha.ComputeHash($Bytes)
    return ((($hash | ForEach-Object { $_.ToString('x2') }) -join ''))
  } finally { $sha.Dispose() }
}

function Get-P06GitBlobBytes {
  # Raw bytes of a git blob. A pipeline would pass text and let the console encoding
  # rewrite the snapshot, so both freeze and run read the same bytes through this helper.
  param([Parameter(Mandatory)][string]$Repo, [Parameter(Mandatory)][string]$Spec)
  $psi = [System.Diagnostics.ProcessStartInfo]::new()
  $psi.FileName = 'git'
  foreach ($argument in @('-C', $Repo, 'cat-file', 'blob', $Spec)) { $psi.ArgumentList.Add($argument) }
  $psi.UseShellExecute = $false
  $psi.RedirectStandardOutput = $true
  $psi.RedirectStandardError = $true
  $process = [System.Diagnostics.Process]::Start($psi)
  $memory = [System.IO.MemoryStream]::new()
  try {
    $process.StandardOutput.BaseStream.CopyTo($memory)
    $stderr = $process.StandardError.ReadToEnd()
    $process.WaitForExit()
    if ($process.ExitCode -ne 0) { throw ("git cat-file blob {0} failed: {1}" -f $Spec, $stderr.Trim()) }
    return ,$memory.ToArray()
  } finally { $memory.Dispose(); $process.Dispose() }
}

function Get-P06PinnedGitSource {
  # A declared identity must resolve as that exact commit and a repository-relative blob.
  # No abbreviations, revision expressions, HEAD fallback, or working-tree text reads.
  param([Parameter(Mandatory)][string]$Repo, [Parameter(Mandatory)]$Entry)
  $commit = [string]$Entry.sourceCommit
  $ref = [string]$Entry.sourceRef
  if ($commit -cnotmatch '^[0-9a-f]{40}$') { throw 'source-pin-invalid: full lowercase commit required' }
  if (-not $ref -or $ref -match '[:\\\x00-\x1f]' -or $ref.StartsWith('/') -or
      @($ref.Split('/') | Where-Object { $_ -in @('', '.', '..') }).Count) {
    throw 'source-pin-invalid: sourceRef must be a canonical repository-relative path'
  }
  $resolved = (& git -C $Repo rev-parse --verify ($commit + '^{commit}') 2>$null | Out-String).Trim()
  if ($LASTEXITCODE -ne 0 -or $resolved -cne $commit) { throw 'source-pin-invalid: commit is missing or is not a commit object' }
  $spec = $commit + ':' + $ref
  $type = (& git -C $Repo cat-file -t $spec 2>$null | Out-String).Trim()
  if ($LASTEXITCODE -ne 0 -or $type -ne 'blob') { throw ('source-pin-invalid: sourceRef is not a blob: ' + $ref) }
  $blobId = (& git -C $Repo rev-parse --verify $spec 2>$null | Out-String).Trim()
  if ($LASTEXITCODE -ne 0) { throw ('source-pin-invalid: cannot resolve ' + $ref) }
  [byte[]]$bytes = Get-P06GitBlobBytes -Repo $Repo -Spec $spec
  return [pscustomobject]@{ bytes = $bytes; sha256 = (Get-P06BytesSha256 -Bytes $bytes); blobId = $blobId }
}

function Assert-P06GitSourceDigest {
  param([Parameter(Mandatory)]$Entry, [Parameter(Mandatory)]$Pinned, [switch]$Frozen)
  foreach ($field in @('expectedSha256', 'sourceSha256')) {
    $expected = [string]$Entry.$field
    if (($Frozen -or $expected) -and $expected -cne $Pinned.sha256) {
      throw ('source-pin-mismatch: ' + $field + ' differs from declared commit/blob')
    }
  }
  $blob = [string]$Entry.blobSha256 # Historical field name: this is a Git object ID.
  if (($Frozen -or $blob) -and $blob -cne $Pinned.blobId) { throw 'source-pin-mismatch: blob object ID differs' }
}

function Get-P06SourceBaselineDigest {
  # Self-digest of the frozen baseline. A baseline edited after freeze is
  # source-baseline-tampered, not silently accepted. ConvertFrom-Json turns an ISO
  # timestamp back into a DateTime, so it is normalized first or a freshly written
  # baseline would look tampered after the round trip.
  param([Parameter(Mandatory)]$Document)
  $frozenAt = $Document.frozenAt
  if ($frozenAt -is [datetime]) { $frozenAt = $frozenAt.ToString('yyyy-MM-ddTHH:mm:ss.fffffffzzz') } else { $frozenAt = [string]$frozenAt }
  $payload = [ordered]@{
    schema = [string]$Document.schema
    frozenAt = $frozenAt
    repo = [string]$Document.repo
    repoHead = [string]$Document.repoHead
    releaseId = [string]$Document.releaseId
    sourceCommit = [string]$Document.sourceCommit
    entries = @(@($Document.entries) | ForEach-Object { Get-P06SourceEntryCanonical -Entry $_ })
  }
  $json = ConvertTo-Json -InputObject $payload -Depth 8 -Compress
  $sha = [System.Security.Cryptography.SHA256]::Create()
  try {
    $bytes = $sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($json))
    return (($bytes | ForEach-Object { $_.ToString('x2') }) -join '')
  } finally { $sha.Dispose() }
}

function Write-P06ExecutionSourceBaseline {
  # Freeze-time only. Produces the trusted baseline exactly once; runs must compare their
  # actual inputs against these pinned digests. Re-hashing each run is not a baseline, and
  # freezing again at the same path would let a changed input rewrite the yardstick.
  # Create-only: an existing baseline is source-baseline-duplicate and is never overwritten.
  param(
    [Parameter(Mandatory)][string]$BaselinePath,
    [Parameter(Mandatory)][string]$Repo,
    [Parameter(Mandatory)][object[]]$Entries,
    [string]$ReleaseId = '',
    [string]$SourceCommit = '',
    [string]$WorkDirectory = ''
  )
  $target = [System.IO.Path]::GetFullPath($BaselinePath)
  if (Test-Path -LiteralPath $target) {
    throw [System.InvalidOperationException]::new('source-baseline-duplicate: baseline already frozen at ' + $target)
  }
  # One role names one input. A repeated role would make the second entry silently replace
  # the first in any role-keyed map, so duplicates are refused instead of collapsed.
  $seenRoles = New-Object System.Collections.Generic.HashSet[string]
  foreach ($entry in @($Entries)) {
    $role = [string]$entry.role
    if ([string]::IsNullOrWhiteSpace($role)) {
      throw [System.InvalidOperationException]::new('source-role-duplicate: blank role in baseline entries')
    }
    if (-not $seenRoles.Add($role)) {
      throw [System.InvalidOperationException]::new('source-role-duplicate: ' + $role)
    }
  }
  $head = (& git -C $Repo rev-parse HEAD 2>$null | Out-String).Trim()
  if ($LASTEXITCODE -ne 0) { throw "git rev-parse HEAD failed in $Repo" }
  if ([string]::IsNullOrWhiteSpace($WorkDirectory)) {
    $WorkDirectory = Join-Path ([System.IO.Path]::GetTempPath()) ('p06-baseline-work-' + [guid]::NewGuid().ToString('n'))
  }
  $rows = New-Object System.Collections.Generic.List[object]
  foreach ($entry in @($Entries)) {
    $canonical = Get-P06SourceEntryCanonical -Entry $entry
    $problem = Get-P06SourceProvenanceProblem -Entry $canonical
    if ($problem) { throw ("baseline provenance invalid: {0}: {1}" -f $canonical.role, $problem) }
    if ($canonical.pathMode -eq 'literal') {
      if (-not (Test-Path -LiteralPath ([string]$entry.path))) { throw ("baseline input missing: {0}" -f [string]$entry.path) }
      if ($canonical.digestMode -eq 'directory') {
        $canonical.expectedSha256 = Get-P06DirectoryDigest -Path [string]$entry.path
      } else {
        $canonical.expectedSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath ([string]$entry.path)).Hash.ToLower()
      }
    } elseif ($canonical.pathMode -eq 'git-blob-derived') {
      # Pin the bytes the run will write as its snapshot, from the same commit.
      if ($canonical.kind -ne 'git-blob-snapshot' -or $canonical.path -cne $canonical.sourceRef) {
        throw 'source-pin-invalid: derived snapshot path must equal sourceRef'
      }
      $pinned = Get-P06PinnedGitSource -Repo $Repo -Entry $canonical
      Assert-P06GitSourceDigest -Entry $canonical -Pinned $pinned
      $canonical.expectedSha256 = $pinned.sha256
      $canonical.sourceSha256 = $canonical.expectedSha256
    } elseif ($canonical.pathMode -eq 'jar-extraction-derived') {
      # Pin the digest of the tree the run will unpack, derived only from the frozen jar.
      if (-not (Test-Path -LiteralPath ([string]$entry.path))) { throw ("baseline jar missing: {0}" -f [string]$entry.path) }
      $canonical.sourceSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath ([string]$entry.path)).Hash.ToLower()
      $workPath = Join-Path $WorkDirectory $canonical.role
      if (Test-Path -LiteralPath $workPath) { throw ("baseline work dir already exists: {0}" -f $workPath) }
      New-Item -ItemType Directory -Path $WorkDirectory -Force | Out-Null
      [System.IO.Compression.ZipFile]::ExtractToDirectory([string]$entry.path, $workPath)
      $canonical.digestMode = 'directory'
      $canonical.expectedSha256 = Get-P06DirectoryDigest -Path $workPath
    } else {
      throw ("baseline pathMode unknown: {0}" -f $canonical.pathMode)
    }
    if ($canonical.sourceRef -and ($canonical.kind -in @('worktree-script', 'git-blob-snapshot'))) {
      if (($canonical.kind -eq 'worktree-script' -and $canonical.pathMode -ne 'literal') -or
          ($canonical.kind -eq 'git-blob-snapshot' -and $canonical.pathMode -ne 'git-blob-derived')) {
        throw 'source-pin-invalid: code input kind/pathMode mismatch'
      }
      $pinned = Get-P06PinnedGitSource -Repo $Repo -Entry $canonical
      Assert-P06GitSourceDigest -Entry $canonical -Pinned $pinned
      $canonical.sourceSha256 = $pinned.sha256
      $canonical.blobSha256 = $pinned.blobId
    }
    $rows.Add($canonical) | Out-Null
  }
  $document = [ordered]@{
    schema = 'p06-execution-inputs-baseline/v1'
    frozenAt = (Get-Date).ToString('o')
    repo = $Repo
    repoHead = $head
    releaseId = $ReleaseId
    sourceCommit = $SourceCommit
    entries = @($rows.ToArray())
  }
  $document['baselineSha256'] = Get-P06SourceBaselineDigest -Document $document
  $parent = [System.IO.Path]::GetDirectoryName($target)
  if ($parent -and -not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
  $json = ConvertTo-Json -InputObject $document -Depth 8
  # CreateNew is the create-only write: it fails if the path appeared meanwhile instead of
  # truncating an already frozen baseline.
  try {
    $stream = [System.IO.File]::Open($target, [System.IO.FileMode]::CreateNew, [System.IO.FileAccess]::Write, [System.IO.FileShare]::None)
  } catch {
    throw [System.InvalidOperationException]::new('source-baseline-duplicate: baseline already frozen at ' + $target)
  }
  try {
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
  } finally {
    $stream.Dispose()
  }
  return $document
}

function Get-P06SourceProvenanceProblem {
  # Required provenance is validated per kind: code inputs cannot pass with a bare path.
  param($Entry)
  $kind = [string]$Entry.kind
  $commitLike = [string]$Entry.sourceCommit
  if ($kind -in @('worktree-script', 'git-blob-snapshot', 'frozen-jar-extraction', 'frozen-manifest')) {
    if ([string]::IsNullOrWhiteSpace([string]$Entry.sourceRef)) { return 'source-provenance-missing:sourceRef' }
    if ($commitLike -cnotmatch '^[0-9a-f]{40}$') { return 'source-provenance-missing:sourceCommit' }
    if ([string]::IsNullOrWhiteSpace([string]$Entry.sourceState)) { return 'source-provenance-missing:sourceState' }
    return ''
  }
  if ($kind -eq 'toolchain') {
    if ([string]::IsNullOrWhiteSpace([string]$Entry.sourceRef)) { return 'source-provenance-missing:sourceRef' }
    if ([string]::IsNullOrWhiteSpace([string]$Entry.version) -and [string]::IsNullOrWhiteSpace([string]$Entry.sourceState)) { return 'source-provenance-missing:version' }
    return ''
  }
  return ('source-kind-unknown:' + $kind)
}

function ConvertTo-P06ComparablePath {
  # Repo-relative paths (git blobs) and absolute paths are both compared separator-insensitively.
  param([string]$Path)
  return ([string]$Path).Replace('\', '/').Trim().TrimEnd('/').ToLowerInvariant()
}

function Test-P06ExecutionSourceBinding {
  # Compares the actually executed inputs against the frozen baseline (pre and post run).
  # The baseline is read-only here; when a manifest is supplied its executionInputsBaseline
  # anchor pins the baseline bytes, the release id and the input set, so a baseline edited
  # or replaced outside the freeze step cannot be adopted silently.
  # Fixed reasons: source-baseline-missing / source-baseline-unreadable / source-baseline-tampered /
  # source-baseline-empty / source-baseline-anchor-missing / source-baseline-anchor-mismatch /
  # source-role-missing / source-role-duplicate / source-role-set-mismatch / source-provenance-missing /
  # source-expectation-missing / source-path-mismatch / source-kind-mismatch / source-binding-missing /
  # source-binding-unverified / source-input-mutated / source-toolchain-version-mismatch.
  param(
    [Parameter(Mandatory)][string]$BaselinePath,
    [Parameter(Mandatory)][object[]]$Entries,
    [Parameter(Mandatory)][string]$RunDirectory,
    [ValidateSet('pre', 'post')][string]$Phase = 'pre',
    [object]$PreActual = $null,
    [string]$ManifestPath = '',
    [string]$ExpectedReleaseId = ''
  )
  $documentName = if ($Phase -eq 'post') { 'source-bind-post.json' } else { 'source-bind.json' }
  $problems = New-Object System.Collections.Generic.List[object]
  $rows = New-Object System.Collections.Generic.List[object]
  $actualMap = [ordered]@{}
  $base = [ordered]@{ path = $BaselinePath; baselineSha256 = ''; fileSha256 = ''; repoHead = ''; releaseId = '' }
  $baseline = $null
  $baselineBytes = $null
  $baselineFileSha = ''
  if (-not (Test-Path -LiteralPath $BaselinePath)) {
    $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-missing'; detail = $BaselinePath }) | Out-Null
  } else {
    try {
      $baselineBytes = [System.IO.File]::ReadAllBytes([System.IO.Path]::GetFullPath($BaselinePath))
      $baselineFileSha = Get-P06BytesSha256 -Bytes $baselineBytes
      $baseline = ConvertFrom-Json -InputObject ([System.Text.Encoding]::UTF8.GetString($baselineBytes))
    } catch {
      $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-unreadable'; detail = "$_" }) | Out-Null
      $baseline = $null
    }
  }
  $base['fileSha256'] = $baselineFileSha
  if ($baseline) {
    # External anchor: the manifest freezes the baseline bytes, the release id and the
    # input set. Without it a run would trust whatever baseline file happens to sit there.
    if (-not [string]::IsNullOrWhiteSpace($ManifestPath)) {
      $manifest = $null
      if (-not (Test-Path -LiteralPath $ManifestPath -PathType Leaf)) {
        $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-anchor-missing'; detail = ("manifest missing: {0}" -f $ManifestPath) }) | Out-Null
      } else {
        try {
          $manifest = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($ManifestPath))
        } catch {
          $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-anchor-missing'; detail = ("manifest unreadable: {0}" -f $_.Exception.Message) }) | Out-Null
        }
      }
      $anchor = $null
      if ($manifest -and ($manifest.PSObject.Properties.Name -contains 'executionInputsBaseline')) { $anchor = $manifest.executionInputsBaseline }
      if (-not $anchor) {
        $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-anchor-missing'; detail = 'manifest has no executionInputsBaseline anchor' }) | Out-Null
      } else {
        $anchorSha = [string]$anchor.baselineSha256
        if ($anchorSha -and ($anchorSha.ToLower() -ne $baselineFileSha)) {
          $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-anchor-mismatch'; detail = ("baselineSha256 anchor={0} file={1}" -f $anchorSha, $baselineFileSha) }) | Out-Null
        } elseif (-not $anchorSha) {
          $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-anchor-missing'; detail = 'anchor has no baselineSha256' }) | Out-Null
        }
        if ([string]$anchor.releaseId -ne [string]$baseline.releaseId) {
          $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-anchor-mismatch'; detail = ("releaseId anchor={0} baseline={1}" -f [string]$anchor.releaseId, [string]$baseline.releaseId) }) | Out-Null
        }
        $anchorRoles = @($anchor.roles | ForEach-Object { [string]$_ } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Sort-Object)
        $frozenRolesSorted = @(@($baseline.entries) | ForEach-Object { [string]$_.role } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Sort-Object)
        if (($anchorRoles -join ',') -ne ($frozenRolesSorted -join ',')) {
          $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-anchor-mismatch'; detail = ("roles anchor={0} baseline={1}" -f ($anchorRoles -join ','), ($frozenRolesSorted -join ',')) }) | Out-Null
        }
      }
    }
    if (-not [string]::IsNullOrWhiteSpace($ExpectedReleaseId) -and ($ExpectedReleaseId -ne [string]$baseline.releaseId)) {
      $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-anchor-mismatch'; detail = ("releaseId run={0} baseline={1}" -f $ExpectedReleaseId, [string]$baseline.releaseId) }) | Out-Null
    }
    $base['baselineSha256'] = [string]$baseline.baselineSha256
    $base['repoHead'] = [string]$baseline.repoHead
    $base['releaseId'] = [string]$baseline.releaseId
    $recomputed = Get-P06SourceBaselineDigest -Document $baseline
    if ($recomputed -ne ([string]$baseline.baselineSha256).ToLower()) {
      $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-tampered'; detail = ("stored={0} recomputed={1}" -f [string]$baseline.baselineSha256, $recomputed) }) | Out-Null
    }
    $frozen = @(@($baseline.entries) | ForEach-Object { Get-P06SourceEntryCanonical -Entry $_ })
    if ($frozen.Count -eq 0) {
      $problems.Add([ordered]@{ role = ''; reason = 'source-baseline-empty'; detail = $BaselinePath }) | Out-Null
    }
    foreach ($required in $script:P06SourceRequiredRoles) {
      if (@($frozen | Where-Object { $_.role -eq $required }).Count -eq 0) {
        $problems.Add([ordered]@{ role = $required; reason = 'source-role-missing'; detail = 'baseline lacks required role' }) | Out-Null
      }
    }
    # A role names exactly one input. Repeats are refused here as well, so neither the
    # frozen set nor the actual set can collapse two inputs onto one key silently.
    $frozenSeen = New-Object System.Collections.Generic.HashSet[string]
    foreach ($expectEntry in $frozen) {
      if (-not $frozenSeen.Add([string]$expectEntry.role)) {
        $problems.Add([ordered]@{ role = [string]$expectEntry.role; reason = 'source-role-duplicate'; detail = 'baseline repeats a role' }) | Out-Null
      }
    }
    $actualByRole = [ordered]@{}
    foreach ($entry in @($Entries)) {
      $role = [string]$entry.role
      if ($actualByRole.Contains($role)) {
        $problems.Add([ordered]@{ role = $role; reason = 'source-role-duplicate'; detail = 'actual input repeats a role' }) | Out-Null
        continue
      }
      $actualByRole[$role] = $entry
    }
    $frozenRoles = @($frozen | ForEach-Object { $_.role })
    foreach ($role in $frozenRoles) {
      if (-not $actualByRole.Contains($role)) {
        $problems.Add([ordered]@{ role = $role; reason = 'source-role-set-mismatch'; detail = 'actual input missing' }) | Out-Null
      }
    }
    foreach ($actualRole in $actualByRole.Keys) {
      if ($frozenRoles -notcontains $actualRole) {
        $problems.Add([ordered]@{ role = [string]$actualRole; reason = 'source-role-set-mismatch'; detail = 'actual input not in baseline' }) | Out-Null
      }
    }
    foreach ($expect in $frozen) {
      $row = [ordered]@{
        role = $expect.role
        kind = $expect.kind
        path = $expect.path
        expectedSha256 = $expect.expectedSha256
        actualSha256 = ''
        sourceRef = $expect.sourceRef
        sourceCommit = $expect.sourceCommit
        sourceState = $expect.sourceState
        loading = $expect.loading
        digestMode = $expect.digestMode
        verified = $false
      }
      $actual = if ($actualByRole.Contains($expect.role)) { $actualByRole[$expect.role] } else { $null }
      $provenance = Get-P06SourceProvenanceProblem -Entry $expect
      if ($provenance) {
        $problems.Add([ordered]@{ role = $expect.role; reason = 'source-provenance-missing'; detail = $provenance }) | Out-Null
      }
      if ($expect.kind -in @('worktree-script', 'git-blob-snapshot')) {
        try {
          if (($expect.kind -eq 'worktree-script' -and $expect.pathMode -ne 'literal') -or
              ($expect.kind -eq 'git-blob-snapshot' -and ($expect.pathMode -ne 'git-blob-derived' -or $expect.path -cne $expect.sourceRef))) {
            throw 'source-pin-invalid: code input kind/pathMode/sourceRef mismatch'
          }
          $pinned = Get-P06PinnedGitSource -Repo ([string]$baseline.repo) -Entry $expect
          Assert-P06GitSourceDigest -Entry $expect -Pinned $pinned -Frozen
        } catch {
          $problems.Add([ordered]@{ role = $expect.role; reason = 'source-pin-unverified'; detail = $_.Exception.Message }) | Out-Null
        }
      }
      if ([string]::IsNullOrWhiteSpace([string]$expect.expectedSha256)) {
        $problems.Add([ordered]@{ role = $expect.role; reason = 'source-expectation-missing'; detail = 'baseline has no expected digest' }) | Out-Null
      }
      # Where the run actually loads from, and which pinned source it must have come from.
      $actualPath = if ($actual) { [string]$actual.path } else { '' }
      $actualSourcePath = if ($actual) { [string]$actual.sourcePath } else { '' }
      if ([string]::IsNullOrWhiteSpace($actualSourcePath)) { $actualSourcePath = $actualPath }
      $expectedSourcePath = [string]$expect.path
      $samePath = $false
      if ($actualPath) {
        if ($expect.pathMode -eq 'literal') {
          $samePath = ([string]$actualPath -eq $expectedSourcePath) -or
            ((ConvertTo-P06ComparablePath $actualPath) -eq (ConvertTo-P06ComparablePath $expectedSourcePath))
        } else {
          # Derived inputs are re-created inside the run dir; the pinned source must match.
          $samePath = (ConvertTo-P06ComparablePath $actualSourcePath) -eq (ConvertTo-P06ComparablePath $expectedSourcePath)
        }
      }
      if ($actual -and ([string]$actual.kind -ne [string]$expect.kind)) {
        $problems.Add([ordered]@{ role = $expect.role; reason = 'source-kind-mismatch'; detail = ("baseline={0} actual={1}" -f $expect.kind, $actual.kind) }) | Out-Null
      }
      if ($actual -and -not $samePath) {
        $problems.Add([ordered]@{ role = $expect.role; reason = 'source-path-mismatch'; detail = ("baseline={0} actual={1}" -f $expectedSourcePath, $actualSourcePath) }) | Out-Null
      }
      if ($expect.pathMode -ne 'literal' -and [string]::IsNullOrWhiteSpace([string]$expect.sourceSha256)) {
        $problems.Add([ordered]@{ role = $expect.role; reason = 'source-provenance-missing'; detail = 'derived input has no pinned source sha' }) | Out-Null
      }
      if ($actual -and $samePath -and -not (Test-Path -LiteralPath $actualPath)) {
        $problems.Add([ordered]@{ role = $expect.role; reason = 'source-binding-missing'; detail = $actualPath }) | Out-Null
      } elseif ($actual -and $samePath) {
        $row['actualSha256'] = if ($expect.digestMode -eq 'directory') {
          Get-P06DirectoryDigest -Path $actualPath
        } else {
          (Get-FileHash -Algorithm SHA256 -LiteralPath $actualPath).Hash.ToLower()
        }
        if ($expect.pathMode -eq 'jar-extraction-derived' -and $expect.sourceSha256) {
          $actualSourceSha = (Get-FileHash -Algorithm SHA256 -LiteralPath $actualSourcePath).Hash.ToLower()
          if ($actualSourceSha -ne [string]$expect.sourceSha256) {
            $reason = if ($Phase -eq 'post') { 'source-input-mutated' } else { 'source-binding-unverified' }
            $problems.Add([ordered]@{ role = $expect.role; reason = $reason; detail = ("source expected={0} actual={1}" -f $expect.sourceSha256, $actualSourceSha) }) | Out-Null
          }
        }
        $actualMap[$expect.role] = $row['actualSha256']
        $baselineVersion = [string]$expect.version
        $actualVersion = [string]$actual.version
        if ($baselineVersion -and $actualVersion -and ($baselineVersion -ne $actualVersion)) {
          $problems.Add([ordered]@{ role = $expect.role; reason = 'source-toolchain-version-mismatch'; detail = ("baseline={0} actual={1}" -f $baselineVersion, $actualVersion) }) | Out-Null
        }
        if ($Phase -eq 'post' -and $PreActual) {
          $pre = [string]$PreActual[$expect.role]
          if ($pre -and ($pre -ne $row['actualSha256'])) {
            $problems.Add([ordered]@{ role = $expect.role; reason = 'source-input-mutated'; detail = ("pre={0} post={1}" -f $pre, $row['actualSha256']) }) | Out-Null
          }
        }
        if ($expect.expectedSha256 -and ($row['actualSha256'] -ne [string]$expect.expectedSha256)) {
          $reason = if ($Phase -eq 'post') { 'source-input-mutated' } else { 'source-binding-unverified' }
          $problems.Add([ordered]@{ role = $expect.role; reason = $reason; detail = ("expected={0} actual={1}" -f $expect.expectedSha256, $row['actualSha256']) }) | Out-Null
        }
        $row['verified'] = ($problems | Where-Object { $_.role -eq $expect.role }).Count -eq 0
      }
      $rows.Add($row) | Out-Null
    }
  }
  $document = [ordered]@{
    capturedAt = (Get-Date).ToString('o')
    phase = $Phase
    runDirectory = $RunDirectory
    baseline = $base
    entries = @($rows.ToArray())
    problems = @($problems.ToArray())
  }
  [System.IO.File]::WriteAllText((Join-Path $RunDirectory $documentName), (ConvertTo-Json -InputObject $document -Depth 8), [System.Text.UTF8Encoding]::new($false))
  if ($problems.Count -gt 0) {
    return (New-P06BindResult -Verdict 'RED' -Reason ([string]$problems[0].reason) -Detail ("{0}: {1}" -f $problems[0].role, $problems[0].detail) -Report $document -Hashes $actualMap)
  }
  return (New-P06BindResult -Verdict 'PASS' -Reason 'ok' -Detail ("source binding {0}: {1} input(s) match the frozen baseline" -f $Phase, $rows.Count) -Report $document -Hashes $actualMap)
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
  # The manifest is the external anchor of the execution-input baseline: it pins the
  # baseline bytes, the release id and the input set. A freeze without it leaves the
  # baseline replaceable, so an incomplete anchor is freeze-incomplete.
  $anchor = $null
  if ($manifest.PSObject.Properties.Name -contains 'executionInputsBaseline') { $anchor = $manifest.executionInputsBaseline }
  if (-not $anchor) {
    $missing.Add('executionInputsBaseline') | Out-Null
  } else {
    if ([string]::IsNullOrWhiteSpace([string]$anchor.path)) { $missing.Add('executionInputsBaseline.path') | Out-Null }
    if ([string]$anchor.baselineSha256 -notmatch '^[0-9a-fA-F]{64}$') { $missing.Add('executionInputsBaseline.baselineSha256') | Out-Null }
    if ([string]::IsNullOrWhiteSpace([string]$anchor.releaseId)) { $missing.Add('executionInputsBaseline.releaseId') | Out-Null }
    if (@($anchor.roles).Count -eq 0) { $missing.Add('executionInputsBaseline.roles') | Out-Null }
  }
  if ($missing.Count -gt 0) {
    return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-incomplete' -Detail ($missing -join ','))
  }
  if ($anchor) {
    $anchorPath = [System.IO.Path]::GetFullPath([string]$anchor.path)
    if (-not (Test-Path -LiteralPath $anchorPath -PathType Leaf)) {
      return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-incomplete' -Detail ("anchor baseline missing: {0}" -f $anchorPath))
    }
    $anchorFileSha = Get-P06BytesSha256 -Bytes ([System.IO.File]::ReadAllBytes($anchorPath))
    if ($anchorFileSha -ne ([string]$anchor.baselineSha256).ToLower()) {
      return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-mutated' -Detail ("anchor baseline sha mismatch: {0}" -f $anchorPath))
    }
  }
  $entries = New-Object System.Collections.Generic.List[object]
  foreach ($key in @('backendJar', 'balanceJar', 'agentJar', 'protobufJar', 'otlpJar', 'collectorConfig', 'schemaSource')) {
    $entries.Add($manifest.$key) | Out-Null
  }
  foreach ($item in $ext) { $entries.Add($item) | Out-Null }
  foreach ($item in $tap) { $entries.Add($item) | Out-Null }
  # Delivered legacy manifests can omit these fields; every listed artifact is still
  # checked. The new offline tool contract requires its copied collector and H2.
  foreach ($key in @('collectorExe', 'h2Jar')) {
    if ($manifest.$key) {
      $entries.Add($manifest.$key) | Out-Null
    } elseif ($manifest.offlineToolContract -eq 'p06-offline-source-pin/v2') {
      return (New-P06BindResult -Verdict 'RED' -Reason 'freeze-incomplete' -Detail ('missing ' + $key))
    }
  }
  foreach ($item in @($manifest.externalAux)) {
    if ($item.sha256) { $entries.Add($item) | Out-Null }
  }
  if ($manifest.offlineToolContract -eq 'p06-offline-source-pin/v2') {
    try {
      $baseline = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText([string]$anchor.path))
      $pin = Get-P06PinnedGitSource -Repo ([string]$baseline.repo) -Entry $manifest.schemaSourceGit
      if ($pin.sha256 -cne ([string]$manifest.schemaSource.sha256).ToLowerInvariant() -or
          $pin.sha256 -cne [string]$manifest.schemaSourceGit.sha256 -or
          $pin.blobId -cne [string]$manifest.schemaSourceGit.blobId) { throw 'tap source pin mismatch' }
    } catch {
      return (New-P06BindResult -Verdict 'RED' -Reason 'source-pin-unverified' -Detail $_.Exception.Message)
    }
  }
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
