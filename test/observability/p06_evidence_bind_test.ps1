# Direct contract tests for p06_evidence_bind.ps1 (BIND-01 to BIND-12).
param([string]$OutputRoot = '')
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$lib = Join-Path $repo 'test/observability/p06_evidence_bind.ps1'
. $lib

$java = (Get-Command java).Source
$python = (Get-Command python).Source
$proto = 'D:/GitHub/closures/r37-observation-1102-cache/repository/com/google/protobuf/protobuf-java/4.33.2/protobuf-java-4.33.2.jar'
$otlp = 'D:/GitHub/closures/r37-observation-1102-cache/repository/io/opentelemetry/proto/opentelemetry-proto/1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar'
$yaml = Join-Path $repo 'test/observability/fixtures/native-span-layers-collector.yaml'
$schemaSource = Join-Path $repo 'test/observability/OtlpTraceTap.java'

$parent = if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
  Join-Path $repo 'tmp/test/p06-bind'
} else {
  $OutputRoot
}
if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
$root = Join-Path $parent ('direct-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null

$started = Get-Date
$cases = New-Object System.Collections.Generic.List[object]
$failed = $false
$blocked = 0
$undecided = 0

function Add-Case {
  param([string]$Id, [string]$Status, [string]$Detail)
  $script:cases.Add([pscustomobject]@{ id = $Id; status = $Status; detail = $Detail }) | Out-Null
  Write-Output ("{0} {1} {2}" -f $Status, $Id, $Detail)
  if ($Status -eq 'FAIL') { $script:failed = $true }
  elseif ($Status -eq 'BLOCKED') { $script:blocked++ }
  elseif ($Status -eq 'UNDECIDED') { $script:undecided++ }
}

function New-Span {
  param([string]$SpanId, [string]$Scope, [string]$SessionId)
  [pscustomobject]@{
    spanId = $SpanId
    traceId = ('a' * 32)
    parentSpanId = ''
    name = 'bank.chat'
    startNanos = 1
    endNanos = 2
    _scope = $Scope
    attributes = [pscustomobject]@{ 'session.id' = $SessionId }
  }
}

function Write-Ledger {
  param([string]$Path, [object[]]$Spans)
  $items = foreach ($span in @($Spans)) { ConvertTo-Json -InputObject $span -Depth 8 -Compress }
  $json = '[' + ($items -join ',') + ']'
  [System.IO.File]::WriteAllText($Path, $json, [System.Text.UTF8Encoding]::new($false))
}

function New-LayerSet {
  param([string]$Directory, [string]$SessionId, [switch]$WithAdapter)
  New-Item -ItemType Directory -Path $Directory | Out-Null
  $spans = New-Object System.Collections.Generic.List[object]
  $spans.Add((New-Span -SpanId '1111111111111111' -Scope 'sdk.genai' -SessionId $SessionId)) | Out-Null
  if ($WithAdapter) {
    $spans.Add((New-Span -SpanId '2222222222222222' -Scope 'bank.adapter' -SessionId $SessionId)) | Out-Null
  }
  $set = @{}
  foreach ($layer in @('export', 'collector', 'ingest', 'persist')) {
    $path = Join-Path $Directory ($layer + '.json')
    Write-Ledger -Path $path -Spans @($spans.ToArray())
    $set[$layer] = $path
  }
  return $set
}

function Invoke-Bind {
  param([string]$Directory, [hashtable]$Layers, [string]$AdapterScope, [string]$ReportPath = '', [string[]]$AllowedScopes = @('sdk.genai'), [string]$Prefix = 'bank.', [switch]$NoAllowlist)
  $parameters = @{
    RunDirectory = $Directory
    Export = $Layers['export']
    Collector = $Layers['collector']
    Ingest = $Layers['ingest']
    Persist = $Layers['persist']
    AdapterScope = $AdapterScope
    AdapterScopePrefix = $Prefix
  }
  if ($NoAllowlist) { $parameters['AllowedScopes'] = @() } else { $parameters['AllowedScopes'] = $AllowedScopes }
  if (-not [string]::IsNullOrWhiteSpace($ReportPath)) { $parameters['ReportPath'] = $ReportPath }
  return (Invoke-P06BindingCheck @parameters)
}

try {
  # P06-BIND-01 session.id must equal the run directory name.
  $dir01 = Join-Path $root 'bind01-run'
  $layers01 = New-LayerSet -Directory $dir01 -SessionId 'some-other-run'
  $report01 = Join-Path $root 'bind01-report.json'
  $bind01 = Invoke-Bind -Directory $dir01 -Layers $layers01 -AdapterScope 'bank.adapter' -ReportPath $report01
  $greenDir01 = Join-Path $root 'bind01-green'
  $greenLayers01 = New-LayerSet -Directory $greenDir01 -SessionId 'bind01-green'
  $green01 = Invoke-Bind -Directory $greenDir01 -Layers $greenLayers01 -AdapterScope 'bank.adapter'
  $siblings = @(Get-ChildItem -LiteralPath $root -Directory | Where-Object { $_.Name -like 'bind01-*' } | Select-Object -ExpandProperty Name)
  $ok01 = $bind01.Verdict -eq 'RED' -and $bind01.Reason -eq 'identity-unbound' `
    -and -not (Test-Path -LiteralPath $report01) `
    -and ($siblings -contains 'bind01-run') -and ($siblings -contains 'bind01-green') `
    -and $green01.Verdict -eq 'PASS'
  Add-Case -Id 'P06-BIND-01' -Status $(if ($ok01) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1} reportWritten={2} dirs={3} green={4}" -f $bind01.Verdict, $bind01.Reason, (Test-Path -LiteralPath $report01), ($siblings -join ','), $green01.Verdict)

  # P06-BIND-02 adapterScope is required; a real adapter span is an increment.
  $dir02 = Join-Path $root 'bind02-run'
  $layers02 = New-LayerSet -Directory $dir02 -SessionId 'bind02-run'
  $missing02 = Invoke-Bind -Directory $dir02 -Layers $layers02 -AdapterScope ''
  $adapter02 = New-LayerSet -Directory (Join-Path $root 'bind02-adapter') -SessionId 'bind02-adapter' -WithAdapter
  $hit02 = Invoke-Bind -Directory (Join-Path $root 'bind02-adapter') -Layers $adapter02 -AdapterScope 'bank.adapter'
  $greenDir02 = Join-Path $root 'bind02-green'
  $greenLayers02 = New-LayerSet -Directory $greenDir02 -SessionId 'bind02-green'
  $green02 = Invoke-Bind -Directory $greenDir02 -Layers $greenLayers02 -AdapterScope 'bank.adapter'
  $ok02 = $missing02.Verdict -eq 'UNDECIDED' -and $missing02.Reason -eq 'adapter-scope-missing' `
    -and $hit02.Verdict -eq 'RED' -and $hit02.Reason -eq 'adapter-increment' -and [int]$hit02.AdapterHits -eq 1 `
    -and @($hit02.Report.adapterHits).Count -eq 1 `
    -and $green02.Verdict -eq 'PASS'
  Add-Case -Id 'P06-BIND-02' -Status $(if ($ok02) { 'PASS' } else { 'FAIL' }) -Detail ("missing={0}/{1} hit={2}/{3} adapterHits={4} green={5}" -f $missing02.Verdict, $missing02.Reason, $hit02.Verdict, $hit02.Reason, $hit02.AdapterHits, $green02.Verdict)

  # P06-BIND-03 manifest completeness and post-run byte equality.
  $freeze = Join-Path $root 'freeze'
  New-Item -ItemType Directory -Path $freeze | Out-Null
  foreach ($name in @('backend.jar', 'balance.jar', 'agent.jar', 'ext-0.jar', 'ext-1.jar', 'ext-2.jar', 'ext-3.jar', 'OtlpTraceTap.class')) {
    [System.IO.File]::WriteAllText((Join-Path $freeze $name), ("bytes-" + $name), [System.Text.UTF8Encoding]::new($false))
  }
  $javaVersion = (((& $java -version 2>&1 | Out-String).Trim() -split "`r?`n")[0])
  $pythonVersion = (((& python --version 2>&1 | Out-String).Trim() -split "`r?`n")[0])
  # The freeze manifest anchors the execution-input baseline: its byte SHA, release id
  # and input set are pinned there, so the baseline cannot be replaced after the freeze.
  $freezeBaseline = Join-Path $freeze 'execution-inputs-baseline.json'
  [System.IO.File]::WriteAllText($freezeBaseline, '{"releaseId":"bind03-release","entries":[{"role":"fixture-model"}]}', [System.Text.UTF8Encoding]::new($false))
  $manifest = [ordered]@{
    sourceCommit = 'BIND03-fixture'
    executionInputsBaseline = [ordered]@{
      path = $freezeBaseline
      baselineSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $freezeBaseline).Hash
      releaseId = 'bind03-release'
      roles = @('fixture-model')
    }
    toolchain = [ordered]@{ pwsh = $PSVersionTable.PSVersion.ToString(); java = $javaVersion; python = $pythonVersion }
    backendJar = [ordered]@{ path = (Join-Path $freeze 'backend.jar'); sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $freeze 'backend.jar')).Hash }
    balanceJar = [ordered]@{ path = (Join-Path $freeze 'balance.jar'); sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $freeze 'balance.jar')).Hash }
    agentJar = [ordered]@{ path = (Join-Path $freeze 'agent.jar'); sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $freeze 'agent.jar')).Hash }
    extJars = @(foreach ($index in 0..3) {
      $path = Join-Path $freeze ("ext-{0}.jar" -f $index)
      [ordered]@{ path = $path; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $path).Hash }
    })
    tapClasses = @([ordered]@{ path = (Join-Path $freeze 'OtlpTraceTap.class'); sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $freeze 'OtlpTraceTap.class')).Hash })
    protobufJar = [ordered]@{ path = $proto; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $proto).Hash }
    otlpJar = [ordered]@{ path = $otlp; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $otlp).Hash }
    collectorConfig = [ordered]@{ path = $yaml; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $yaml).Hash }
    schemaSource = [ordered]@{ path = $schemaSource; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $schemaSource).Hash }
  }
  $manifestPath = Join-Path $root 'freeze-manifest.json'
  [System.IO.File]::WriteAllText($manifestPath, (ConvertTo-Json -InputObject $manifest -Depth 12), [System.Text.UTF8Encoding]::new($false))
  $preStartPath = Join-Path $root 'pre-start-hashes.json'
  $manifestOk = Test-P06FreezeManifest -ManifestPath $manifestPath -HashesPath $preStartPath
  $incomplete = [ordered]@{}
  foreach ($key in $manifest.Keys) { if ($key -ne 'extJars') { $incomplete[$key] = $manifest[$key] } }
  $incompletePath = Join-Path $root 'freeze-manifest-no-ext.json'
  [System.IO.File]::WriteAllText($incompletePath, (ConvertTo-Json -InputObject $incomplete -Depth 12), [System.Text.UTF8Encoding]::new($false))
  $incompleteHashes = Join-Path $root 'incomplete-hashes.json'
  $incompleteResult = Test-P06FreezeManifest -ManifestPath $incompletePath -HashesPath $incompleteHashes
  $noAnchor = [ordered]@{}
  foreach ($key in $manifest.Keys) { if ($key -ne 'executionInputsBaseline') { $noAnchor[$key] = $manifest[$key] } }
  $noAnchorPath = Join-Path $root 'freeze-manifest-no-anchor.json'
  [System.IO.File]::WriteAllText($noAnchorPath, (ConvertTo-Json -InputObject $noAnchor -Depth 12), [System.Text.UTF8Encoding]::new($false))
  $noAnchorResult = Test-P06FreezeManifest -ManifestPath $noAnchorPath -HashesPath (Join-Path $root 'no-anchor-hashes.json')
  $preHashes = Get-P06FreezeHashes -Directory $freeze
  $unchanged = Compare-P06FreezeHashes -PreStart $preHashes -PostRun $preHashes
  [System.IO.File]::WriteAllText((Join-Path $freeze 'lazy.copy.class'), 'post-start-copy', [System.Text.UTF8Encoding]::new($false))
  $postHashes = Get-P06FreezeHashes -Directory $freeze
  $mutated = Compare-P06FreezeHashes -PreStart $preHashes -PostRun $postHashes
  $ok03 = $manifestOk.Verdict -eq 'PASS' -and (Test-Path -LiteralPath $preStartPath) `
    -and $incompleteResult.Verdict -eq 'RED' -and $incompleteResult.Reason -eq 'freeze-incomplete' `
    -and -not (Test-Path -LiteralPath $incompleteHashes) `
    -and $noAnchorResult.Verdict -eq 'RED' -and $noAnchorResult.Reason -eq 'freeze-incomplete' `
    -and $noAnchorResult.Detail -like '*executionInputsBaseline*' `
    -and $unchanged.Verdict -eq 'PASS' `
    -and $mutated.Verdict -eq 'RED' -and $mutated.Reason -eq 'freeze-mutated'
  Add-Case -Id 'P06-BIND-03' -Status $(if ($ok03) { 'PASS' } else { 'FAIL' }) -Detail ("manifest={0} incomplete={1}/{2} noAnchor={3}/{4} unchanged={5} mutated={6}/{7}" -f $manifestOk.Verdict, $incompleteResult.Verdict, $incompleteResult.Reason, $noAnchorResult.Verdict, $noAnchorResult.Reason, $unchanged.Verdict, $mutated.Verdict, $mutated.Reason)
  # P06-BIND-04 a record that carries valid spans plus a sibling parseError must not
  # expand to "valid spans only"; fixed reason code parse-error.
  $dir04 = Join-Path $root 'bind04-run'
  New-Item -ItemType Directory -Path $dir04 | Out-Null
  $errSpan = New-Span -SpanId '3333333333333333' -Scope 'sdk.genai' -SessionId 'bind04-run'
  $errRecord = [ordered]@{ spans = @($errSpan); parseError = 'truncated span payload' }
  $errJson = ConvertTo-Json -InputObject $errRecord -Depth 8
  $layers04 = @{}
  foreach ($layer in @('export', 'collector', 'ingest', 'persist')) {
    $path = Join-Path $dir04 ($layer + '.json')
    [System.IO.File]::WriteAllText($path, $errJson, [System.Text.UTF8Encoding]::new($false))
    $layers04[$layer] = $path
  }
  $parse04 = Invoke-Bind -Directory $dir04 -Layers $layers04 -AdapterScope 'bank.adapter'
  $greenDir04 = Join-Path $root 'bind04-green'
  $greenLayers04 = New-LayerSet -Directory $greenDir04 -SessionId 'bind04-green'
  $green04 = Invoke-Bind -Directory $greenDir04 -Layers $greenLayers04 -AdapterScope 'bank.adapter'
  $ok04 = $parse04.Verdict -eq 'RED' -and $parse04.Reason -eq 'parse-error' -and $green04.Verdict -eq 'PASS'
  Add-Case -Id 'P06-BIND-04' -Status $(if ($ok04) { 'PASS' } else { 'FAIL' }) -Detail ("parse={0}/{1} green={2}" -f $parse04.Verdict, $parse04.Reason, $green04.Verdict)

  # P06-BIND-05 a span on the existing meter scope bank.native-execution is outside the
  # declared SDK allowlist: the scope inventory catches the mismatch instead of reading
  # zero adapter hits as zero increment.
  $meterDir05 = Join-Path $root 'bind05-meter'
  New-Item -ItemType Directory -Path $meterDir05 | Out-Null
  $meterSpan = New-Span -SpanId '4444444444444444' -Scope 'bank.native-execution' -SessionId 'bind05-meter'
  $layers05 = @{}
  foreach ($layer in @('export', 'collector', 'ingest', 'persist')) {
    $path = Join-Path $meterDir05 ($layer + '.json')
    Write-Ledger -Path $path -Spans @($meterSpan)
    $layers05[$layer] = $path
  }
  $meter05 = Invoke-Bind -Directory $meterDir05 -Layers $layers05 -AdapterScope 'bank.adapter' -Prefix ''
  $ok05 = $meter05.Verdict -eq 'RED' -and $meter05.Reason -eq 'unregistered-scope' `
    -and @($meter05.Report.adapterZeroProof.unregisteredScopes).Count -ge 1
  Add-Case -Id 'P06-BIND-05' -Status $(if ($ok05) { 'PASS' } else { 'FAIL' }) -Detail ("meterScope={0}/{1} unregistered={2}" -f $meter05.Verdict, $meter05.Reason, @($meter05.Report.adapterZeroProof.unregisteredScopes).Count)

  # P06-BIND-06 without a declared SDK scope allowlist the old zero-hit reading cannot
  # pass: it is explicitly UNDECIDED.
  $greenDir06 = Join-Path $root 'bind06-green'
  $greenLayers06 = New-LayerSet -Directory $greenDir06 -SessionId 'bind06-green'
  $green06 = Invoke-Bind -Directory $greenDir06 -Layers $greenLayers06 -AdapterScope 'bank.native-execution' -NoAllowlist
  $ok06 = $green06.Verdict -eq 'UNDECIDED' -and $green06.Reason -eq 'adapter-scope-unverified'
  Add-Case -Id 'P06-BIND-06' -Status $(if ($ok06) { 'PASS' } else { 'FAIL' }) -Detail ("noAllowlist={0}/{1}" -f $green06.Verdict, $green06.Reason)

  # P06-BIND-07..12 execution-input source binding against a frozen baseline.
  # The baseline is produced once (freeze) and runs only compare against it; a missing
  # baseline, missing provenance, missing expectation, post-run mutation, wrong role set
  # and a path mismatch each get their own fixed reason code.
  $headCommit = (& git -C $repo rev-parse HEAD 2>$null | Out-String).Trim()
  if ($LASTEXITCODE -ne 0) { throw 'git HEAD unavailable' }
  $jarSource = Join-Path $root 'jar-src'
  New-Item -ItemType Directory -Path (Join-Path $jarSource 'BOOT-INF/classes') -Force | Out-Null
  New-Item -ItemType Directory -Path (Join-Path $jarSource 'META-INF') -Force | Out-Null
  [System.IO.File]::WriteAllText((Join-Path $jarSource 'BOOT-INF/classes/App.class'), 'app-class-bytes', [System.Text.UTF8Encoding]::new($false))
  [System.IO.File]::WriteAllText((Join-Path $jarSource 'META-INF/MANIFEST.MF'), "Start-Class: test.App`r`n", [System.Text.UTF8Encoding]::new($false))
  $jarPath = Join-Path $root 'balance-test.jar'
  [System.IO.Compression.ZipFile]::CreateFromDirectory($jarSource, $jarPath)
  $fixtureRef = 'demo/mobile-bank-jiuwen-java/adapter/testing/deterministic_model.py'
  $fixturePin = Get-P06PinnedGitSource -Repo $repo -Entry @{ sourceCommit = $headCommit; sourceRef = $fixtureRef }
  $fixtureCopy = Join-Path $root 'fixture-model.py'
  [System.IO.File]::WriteAllBytes($fixtureCopy, $fixturePin.bytes)
  $snapshotRel = 'demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/mock_reranker.py'

  function New-SourceActual {
    param(
      [string]$FixturePath, [string]$SnapshotPath, [string]$ExplodedDir, [string]$Jar,
      [string]$FixtureKind = 'worktree-script'
    )
    return @(
      [ordered]@{ role = 'fixture-model'; kind = $FixtureKind; path = $FixturePath; loading = 'python fixture' },
      [ordered]@{ role = 'mock-reranker-snapshot'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $SnapshotPath; sourcePath = $script:snapshotRel; loading = 'python snapshot' },
      [ordered]@{ role = 'balance-exploded-classpath'; kind = 'frozen-jar-extraction'; pathMode = 'jar-extraction-derived'; path = $ExplodedDir; sourcePath = $Jar; digestMode = 'directory'; loading = '-cp exploded' },
      [ordered]@{ role = 'java'; kind = 'toolchain'; path = $java; version = $javaVersion; loading = 'java launcher' },
      [ordered]@{ role = 'python'; kind = 'toolchain'; path = $python; version = $pythonVersion; loading = 'python launcher' }
    )
  }

  function New-SourceBaseline {
    param([string]$BaselinePath, [string]$WorkDirectory, [string]$FixturePath)
    $entries = @(
      [ordered]@{ role = 'fixture-model'; kind = 'worktree-script'; path = $FixturePath; sourceRef = $fixtureRef; sourceCommit = $script:headCommit; sourceState = 'test-copy'; loading = 'python fixture' },
      [ordered]@{ role = 'mock-reranker-snapshot'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $script:snapshotRel; sourceRef = $script:snapshotRel; sourceCommit = $script:headCommit; sourceState = 'head-blob'; loading = 'python snapshot' },
      [ordered]@{ role = 'balance-exploded-classpath'; kind = 'frozen-jar-extraction'; pathMode = 'jar-extraction-derived'; path = $script:jarPath; sourceRef = 'release=test'; sourceCommit = $script:headCommit; sourceState = 'frozen-test-jar'; loading = '-cp exploded'; digestMode = 'directory' },
      [ordered]@{ role = 'java'; kind = 'toolchain'; path = $java; sourceRef = $java; version = $javaVersion; loading = 'java launcher' },
      [ordered]@{ role = 'python'; kind = 'toolchain'; path = $python; sourceRef = $python; version = $pythonVersion; loading = 'python launcher' }
    )
    return (Write-P06ExecutionSourceBaseline -BaselinePath $BaselinePath -Repo $repo -Entries $entries -ReleaseId 'test-release' -SourceCommit $script:headCommit -WorkDirectory $WorkDirectory)
  }

  function Edit-Baseline {
    # Deliberately rewrites a copy of the frozen baseline and re-seals it, so the test
    # exercises the gate rather than the self-digest anti-tamper check.
    param([string]$SourcePath, [string]$TargetPath, [scriptblock]$Mutation)
    $document = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($SourcePath))
    & $Mutation $document
    $document.baselineSha256 = Get-P06SourceBaselineDigest -Document $document
    [System.IO.File]::WriteAllText($TargetPath, (ConvertTo-Json -InputObject $document -Depth 8), [System.Text.UTF8Encoding]::new($false))
    return $document
  }

  $baselineDir = Join-Path $root 'source-baseline'
  New-Item -ItemType Directory -Path $baselineDir | Out-Null
  $baselinePath = Join-Path $baselineDir 'execution-inputs-baseline.json'
  $null = New-SourceBaseline -BaselinePath $baselinePath -WorkDirectory (Join-Path $baselineDir 'work') -FixturePath $fixtureCopy
  $runDir07 = Join-Path $root 'bind07-run'
  New-Item -ItemType Directory -Path $runDir07 | Out-Null
  $exploded07 = Join-Path $runDir07 'exploded/balance'
  New-Item -ItemType Directory -Path $exploded07 -Force | Out-Null
  [System.IO.Compression.ZipFile]::ExtractToDirectory($jarPath, $exploded07)
  $snapshot07 = Join-Path $runDir07 'mock_reranker.snapshot.py'
  [System.IO.File]::WriteAllBytes($snapshot07, (Get-P06GitBlobBytes -Repo $repo -Spec ('HEAD:' + $snapshotRel)))
  $actual07 = New-SourceActual -FixturePath $fixtureCopy -SnapshotPath $snapshot07 -ExplodedDir $exploded07 -Jar $jarPath
  $pre07 = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual07 -RunDirectory $runDir07 -Phase pre
  $post07 = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual07 -RunDirectory $runDir07 -Phase post -PreActual $pre07.Hashes
  $tampered07 = Join-Path $baselineDir 'tampered.json'
  $tamperedDoc = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($baselinePath))
  $tamperedDoc.entries[0].expectedSha256 = ('0' * 64)
  [System.IO.File]::WriteAllText($tampered07, (ConvertTo-Json -InputObject $tamperedDoc -Depth 8), [System.Text.UTF8Encoding]::new($false))
  $tampered07Result = Test-P06ExecutionSourceBinding -BaselinePath $tampered07 -Entries $actual07 -RunDirectory $runDir07 -Phase pre
  $ok07 = $pre07.Verdict -eq 'PASS' -and $post07.Verdict -eq 'PASS' `
    -and @($pre07.Report.entries | Where-Object { -not $_.verified }).Count -eq 0 `
    -and (Test-Path -LiteralPath (Join-Path $runDir07 'source-bind.json')) `
    -and (Test-Path -LiteralPath (Join-Path $runDir07 'source-bind-post.json')) `
    -and $tampered07Result.Verdict -eq 'RED' -and $tampered07Result.Reason -eq 'source-baseline-tampered'
  Add-Case -Id 'P06-BIND-07' -Status $(if ($ok07) { 'PASS' } else { 'FAIL' }) -Detail ("pre={0} post={1} tampered={2}/{3}" -f $pre07.Verdict, $post07.Verdict, $tampered07Result.Verdict, $tampered07Result.Reason)

  # P06-BIND-08 a baseline entry that exists but records no source provenance is RED.
  $noProvenance = Join-Path $baselineDir 'no-provenance.json'
  $null = Edit-Baseline -SourcePath $baselinePath -TargetPath $noProvenance -Mutation {
    param($doc)
    $doc.entries[0].sourceRef = ''
  }
  $np08 = Test-P06ExecutionSourceBinding -BaselinePath $noProvenance -Entries $actual07 -RunDirectory $runDir07 -Phase pre
  $ok08 = $np08.Verdict -eq 'RED' -and $np08.Reason -eq 'source-provenance-missing'
  Add-Case -Id 'P06-BIND-08' -Status $(if ($ok08) { 'PASS' } else { 'FAIL' }) -Detail ("noProvenance={0}/{1}" -f $np08.Verdict, $np08.Reason)

  # P06-BIND-09 an existing file without a pinned expected digest can never PASS.
  $noExpectation = Join-Path $baselineDir 'no-expectation.json'
  $null = Edit-Baseline -SourcePath $baselinePath -TargetPath $noExpectation -Mutation {
    param($doc)
    $doc.entries[0].expectedSha256 = ''
  }
  $ne09 = Test-P06ExecutionSourceBinding -BaselinePath $noExpectation -Entries $actual07 -RunDirectory $runDir07 -Phase pre
  $ok09 = $ne09.Verdict -eq 'RED' -and $ne09.Reason -eq 'source-pin-unverified' `
    -and @($ne09.Report.problems | Where-Object {
      $_.role -eq 'fixture-model' -and $_.reason -eq 'source-pin-unverified' -and $_.detail -like '*expectedSha256*'
    }).Count -eq 1
  Add-Case -Id 'P06-BIND-09' -Status $(if ($ok09) { 'PASS' } else { 'FAIL' }) -Detail ("noExpectation={0}/{1}" -f $ne09.Verdict, $ne09.Reason)

  # P06-BIND-10 an input replaced during the run is caught by the post-run re-check.
  [System.IO.File]::WriteAllText($fixtureCopy, 'print("fixture-replaced")', [System.Text.UTF8Encoding]::new($false))
  $post10 = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual07 -RunDirectory $runDir07 -Phase post -PreActual $pre07.Hashes
  $ok10 = $post10.Verdict -eq 'RED' -and $post10.Reason -eq 'source-input-mutated'
  Add-Case -Id 'P06-BIND-10' -Status $(if ($ok10) { 'PASS' } else { 'FAIL' }) -Detail ("postReplaced={0}/{1}" -f $post10.Verdict, $post10.Reason)
  [System.IO.File]::WriteAllBytes($fixtureCopy, $fixturePin.bytes)

  # P06-BIND-11 empty baseline and a baseline missing a required role are RED, not skipped.
  $emptyBaseline = Join-Path $baselineDir 'empty.json'
  $emptyDoc = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($baselinePath))
  $emptyDoc.entries = @()
  $emptyDoc.baselineSha256 = Get-P06SourceBaselineDigest -Document $emptyDoc
  [System.IO.File]::WriteAllText($emptyBaseline, (ConvertTo-Json -InputObject $emptyDoc -Depth 8), [System.Text.UTF8Encoding]::new($false))
  $empty11 = Test-P06ExecutionSourceBinding -BaselinePath $emptyBaseline -Entries $actual07 -RunDirectory $runDir07 -Phase pre
  $missingRole = Join-Path $baselineDir 'missing-role.json'
  $missingDoc = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($baselinePath))
  $missingDoc.entries = @($missingDoc.entries | Where-Object { $_.role -ne 'java' })
  $missingDoc.baselineSha256 = Get-P06SourceBaselineDigest -Document $missingDoc
  [System.IO.File]::WriteAllText($missingRole, (ConvertTo-Json -InputObject $missingDoc -Depth 8), [System.Text.UTF8Encoding]::new($false))
  $missing11 = Test-P06ExecutionSourceBinding -BaselinePath $missingRole -Entries $actual07 -RunDirectory $runDir07 -Phase pre
  $ok11 = $empty11.Verdict -eq 'RED' -and $empty11.Reason -eq 'source-baseline-empty' `
    -and $missing11.Verdict -eq 'RED' -and $missing11.Reason -eq 'source-role-missing'
  Add-Case -Id 'P06-BIND-11' -Status $(if ($ok11) { 'PASS' } else { 'FAIL' }) -Detail ("empty={0}/{1} missingRole={2}/{3}" -f $empty11.Verdict, $empty11.Reason, $missing11.Verdict, $missing11.Reason)

  # P06-BIND-12 the same release id but a different script file or a different frozen jar
  # is a path mismatch, even when the bytes on disk happen to be identical.
  $otherFixture = Join-Path $root 'fixture-model-other.py'
  [System.IO.File]::WriteAllBytes($otherFixture, $fixturePin.bytes)
  $otherJar = Join-Path $root 'balance-test-other.jar'
  Copy-Item -LiteralPath $jarPath -Destination $otherJar
  $actual12 = New-SourceActual -FixturePath $otherFixture -SnapshotPath $snapshot07 -ExplodedDir $exploded07 -Jar $otherJar
  $path12 = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual12 -RunDirectory $runDir07 -Phase pre
  $mismatchRoles = @($path12.Report.problems | Where-Object { $_.reason -eq 'source-path-mismatch' } | ForEach-Object { $_.role })
  $ok12 = $path12.Verdict -eq 'RED' -and $path12.Reason -eq 'source-path-mismatch' `
    -and ($mismatchRoles -contains 'fixture-model') -and ($mismatchRoles -contains 'balance-exploded-classpath')
  Add-Case -Id 'P06-BIND-12' -Status $(if ($ok12) { 'PASS' } else { 'FAIL' }) -Detail ("pathMismatch={0}/{1} roles={2}" -f $path12.Verdict, $path12.Reason, ($mismatchRoles -join ','))

  # P06-BIND-13 the baseline is create-only: a second freeze at the same path and the same
  # release id fails with a fixed reason code and leaves the frozen bytes untouched.
  $dupDir = Join-Path $root 'source-baseline-dup'
  New-Item -ItemType Directory -Path $dupDir | Out-Null
  $dupPath = Join-Path $dupDir 'execution-inputs-baseline.json'
  $null = New-SourceBaseline -BaselinePath $dupPath -WorkDirectory (Join-Path $dupDir 'work') -FixturePath $fixtureCopy
  $dupShaBefore = (Get-FileHash -Algorithm SHA256 -LiteralPath $dupPath).Hash
  [System.IO.File]::WriteAllText($fixtureCopy, 'print("fixture-v2")', [System.Text.UTF8Encoding]::new($false))
  $dupError = ''
  try {
    $null = New-SourceBaseline -BaselinePath $dupPath -WorkDirectory (Join-Path $dupDir 'work2') -FixturePath $fixtureCopy
  } catch {
    $dupError = $_.Exception.Message
  }
  [System.IO.File]::WriteAllBytes($fixtureCopy, $fixturePin.bytes)
  $dupShaAfter = (Get-FileHash -Algorithm SHA256 -LiteralPath $dupPath).Hash
  $dupReadOnly = Test-P06ExecutionSourceBinding -BaselinePath $dupPath -Entries $actual07 -RunDirectory $runDir07 -Phase pre
  $ok13 = (Test-Path -LiteralPath $dupPath) -and ($dupError -like '*source-baseline-duplicate*') `
    -and ($dupShaBefore -eq $dupShaAfter) `
    -and $dupReadOnly.Verdict -eq 'PASS'
  Add-Case -Id 'P06-BIND-13' -Status $(if ($ok13) { 'PASS' } else { 'FAIL' }) -Detail ("secondFreeze={0} shaSame={1} readOnly={2}" -f ($dupError -replace '^.*: ', ''), ($dupShaBefore -eq $dupShaAfter), $dupReadOnly.Verdict)

  # P06-BIND-14 the manifest anchor pins the baseline bytes, the release id and the input
  # set; each of them, when it disagrees with the baseline, is a fixed anchor mismatch.
  $anchorDir = Join-Path $root 'anchor'
  New-Item -ItemType Directory -Path $anchorDir | Out-Null
  $baselineDoc14 = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($baselinePath))
  $baselineSha14 = (Get-FileHash -Algorithm SHA256 -LiteralPath $baselinePath).Hash.ToLower()
  $baselineRoles14 = @(@($baselineDoc14.entries) | ForEach-Object { [string]$_.role })
  function New-AnchorManifest {
    param([string]$Path, [string]$Sha, [string]$ReleaseId, [string[]]$Roles, [switch]$NoAnchor)
    $document = [ordered]@{ sourceCommit = $headCommit }
    if (-not $NoAnchor) {
      $document['executionInputsBaseline'] = [ordered]@{ path = $baselinePath; baselineSha256 = $Sha; releaseId = $ReleaseId; roles = @($Roles) }
    }
    [System.IO.File]::WriteAllText($Path, (ConvertTo-Json -InputObject $document -Depth 8), [System.Text.UTF8Encoding]::new($false))
  }
  $anchorGreen = Join-Path $anchorDir 'anchor-green.json'
  New-AnchorManifest -Path $anchorGreen -Sha $baselineSha14 -ReleaseId 'test-release' -Roles $baselineRoles14
  $anchorGreenResult = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual07 -RunDirectory $runDir07 -Phase pre -ManifestPath $anchorGreen
  $anchorSha = Join-Path $anchorDir 'anchor-sha.json'
  New-AnchorManifest -Path $anchorSha -Sha ('0' * 64) -ReleaseId 'test-release' -Roles $baselineRoles14
  $anchorShaResult = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual07 -RunDirectory $runDir07 -Phase pre -ManifestPath $anchorSha
  $anchorRelease = Join-Path $anchorDir 'anchor-release.json'
  New-AnchorManifest -Path $anchorRelease -Sha $baselineSha14 -ReleaseId 'other-release' -Roles $baselineRoles14
  $anchorReleaseResult = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual07 -RunDirectory $runDir07 -Phase pre -ManifestPath $anchorRelease
  $anchorRoles = Join-Path $anchorDir 'anchor-roles.json'
  New-AnchorManifest -Path $anchorRoles -Sha $baselineSha14 -ReleaseId 'test-release' -Roles @($baselineRoles14 | Select-Object -First 3)
  $anchorRolesResult = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual07 -RunDirectory $runDir07 -Phase pre -ManifestPath $anchorRoles
  $anchorMissing = Join-Path $anchorDir 'anchor-missing.json'
  New-AnchorManifest -Path $anchorMissing -Sha $baselineSha14 -ReleaseId 'test-release' -Roles $baselineRoles14 -NoAnchor
  $anchorMissingResult = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual07 -RunDirectory $runDir07 -Phase pre -ManifestPath $anchorMissing
  $runRelease = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actual07 -RunDirectory $runDir07 -Phase pre -ManifestPath $anchorGreen -ExpectedReleaseId 'run-release'
  $ok14 = $anchorGreenResult.Verdict -eq 'PASS' `
    -and $anchorShaResult.Verdict -eq 'RED' -and $anchorShaResult.Reason -eq 'source-baseline-anchor-mismatch' -and $anchorShaResult.Detail -like '*baselineSha256*' `
    -and $anchorReleaseResult.Verdict -eq 'RED' -and $anchorReleaseResult.Reason -eq 'source-baseline-anchor-mismatch' -and $anchorReleaseResult.Detail -like '*releaseId*' `
    -and $anchorRolesResult.Verdict -eq 'RED' -and $anchorRolesResult.Reason -eq 'source-baseline-anchor-mismatch' -and $anchorRolesResult.Detail -like '*roles*' `
    -and $anchorMissingResult.Verdict -eq 'RED' -and $anchorMissingResult.Reason -eq 'source-baseline-anchor-missing' `
    -and $runRelease.Verdict -eq 'RED' -and $runRelease.Reason -eq 'source-baseline-anchor-mismatch'
  Add-Case -Id 'P06-BIND-14' -Status $(if ($ok14) { 'PASS' } else { 'FAIL' }) -Detail ("green={0} sha={1}/{2} release={3}/{4} roles={5}/{6} missing={7}/{8} runRelease={9}/{10}" -f $anchorGreenResult.Verdict, $anchorShaResult.Verdict, $anchorShaResult.Reason, $anchorReleaseResult.Verdict, $anchorReleaseResult.Reason, $anchorRolesResult.Verdict, $anchorRolesResult.Reason, $anchorMissingResult.Verdict, $anchorMissingResult.Reason, $runRelease.Verdict, $runRelease.Reason)

  # P06-BIND-15 a repeated role never overwrites the earlier one: freeze refuses it and
  # the run comparison refuses a baseline or an actual set that repeats a role.
  $dupRoleDir = Join-Path $root 'role-duplicate'
  New-Item -ItemType Directory -Path $dupRoleDir | Out-Null
  $dupRolePath = Join-Path $dupRoleDir 'execution-inputs-baseline.json'
  $dupRoleEntries = @(
    [ordered]@{ role = 'fixture-model'; kind = 'worktree-script'; path = $fixtureCopy; sourceRef = $fixtureRef; sourceCommit = $headCommit; sourceState = 'test-copy'; loading = 'python fixture' },
    [ordered]@{ role = 'java'; kind = 'toolchain'; path = $java; sourceRef = $java; version = $javaVersion; loading = 'java launcher' },
    [ordered]@{ role = 'java'; kind = 'toolchain'; path = $java; sourceRef = $java; version = $javaVersion; loading = 'java launcher (duplicate)' }
  )
  $dupRoleFreeze = ''
  try {
    $null = Write-P06ExecutionSourceBaseline -BaselinePath $dupRolePath -Repo $repo -Entries $dupRoleEntries -ReleaseId 'dup-role-release' -SourceCommit $headCommit -WorkDirectory (Join-Path $dupRoleDir 'work')
  } catch {
    $dupRoleFreeze = $_.Exception.Message
  }
  $dupBaselineDoc = Join-Path $baselineDir 'duplicate-role.json'
  $null = Edit-Baseline -SourcePath $baselinePath -TargetPath $dupBaselineDoc -Mutation {
    param($document)
    $document.entries = @($document.entries) + @($document.entries[3])
  }
  $dupBaselineResult = Test-P06ExecutionSourceBinding -BaselinePath $dupBaselineDoc -Entries $actual07 -RunDirectory $runDir07 -Phase pre
  $actualDup = @($actual07) + @($actual07[3])
  $dupActualResult = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $actualDup -RunDirectory $runDir07 -Phase pre
  $ok15 = ($dupRoleFreeze -like '*source-role-duplicate*') `
    -and -not (Test-Path -LiteralPath $dupRolePath) `
    -and $dupBaselineResult.Verdict -eq 'RED' -and $dupBaselineResult.Reason -eq 'source-role-duplicate' `
    -and $dupActualResult.Verdict -eq 'RED' -and $dupActualResult.Reason -eq 'source-role-duplicate'
  Add-Case -Id 'P06-BIND-15' -Status $(if ($ok15) { 'PASS' } else { 'FAIL' }) -Detail ("freeze={0} baseline={1}/{2} actual={3}/{4}" -f ($dupRoleFreeze -replace '^.*: ', ''), $dupBaselineResult.Verdict, $dupBaselineResult.Reason, $dupActualResult.Verdict, $dupActualResult.Reason)

  # P06-BIND-16 a failing pre check blocks before any layer starts: zero processes, zero
  # requests, and the reason is the source reason, not a startup or port failure.
  $driverReleaseId = 'p06-bind16-' + (Get-Date -Format 'yyyyMMddHHmmss')
  $driverRelease = Join-Path $repo ('tmp/test/releases/' + $driverReleaseId)
  New-Item -ItemType Directory -Path $driverRelease -Force | Out-Null
  foreach ($name in @('backend.jar', 'agent.jar', 'ext-0.jar', 'ext-1.jar', 'ext-2.jar', 'ext-3.jar', 'OtlpTraceTap.class', 'aux-collector.bin', 'aux-redis.bin')) {
    [System.IO.File]::WriteAllText((Join-Path $driverRelease $name), ("bytes-" + $name), [System.Text.UTF8Encoding]::new($false))
  }
  $driverBalanceJar = Join-Path $driverRelease 'balance.jar'
  Copy-Item -LiteralPath $jarPath -Destination $driverBalanceJar
  $driverFixtureRel = 'demo/mobile-bank-jiuwen-java/adapter/testing/deterministic_model.py'
  $driverBaselinePath = Join-Path $driverRelease 'execution-inputs-baseline.json'
  $driverEntries = New-Object System.Collections.Generic.List[object]
  $driverEntries.Add([ordered]@{ role = 'fixture-model'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $driverFixtureRel; sourceRef = $driverFixtureRel; sourceCommit = $headCommit; sourceState = 'head-blob'; loading = 'python snapshot' }) | Out-Null
  $driverEntries.Add([ordered]@{ role = 'mock-reranker-snapshot'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $snapshotRel; sourceRef = $snapshotRel; sourceCommit = $headCommit; sourceState = 'head-blob'; loading = 'python snapshot' }) | Out-Null
  $driverEntries.Add([ordered]@{ role = 'balance-exploded-classpath'; kind = 'frozen-jar-extraction'; pathMode = 'jar-extraction-derived'; path = $driverBalanceJar; sourceRef = ('release=' + $driverReleaseId); sourceCommit = $headCommit; sourceState = 'frozen-jar'; loading = '-cp exploded'; digestMode = 'directory' }) | Out-Null
  $driverEntries.Add([ordered]@{ role = 'balance-jar-source'; kind = 'frozen-manifest'; path = $driverBalanceJar; sourceRef = ('release=' + $driverReleaseId); sourceCommit = $headCommit; sourceState = 'frozen-jar'; loading = 'extracted into exploded classpath' }) | Out-Null
  foreach ($index in 0..3) {
    $extPath = Join-Path $driverRelease ("ext-{0}.jar" -f $index)
    $driverEntries.Add([ordered]@{ role = ('ext-jar-' + $index); kind = 'frozen-manifest'; path = $extPath; sourceRef = ('release=' + $driverReleaseId); sourceCommit = $headCommit; sourceState = 'frozen-jar'; loading = 'classpath entry' }) | Out-Null
  }
  $driverEntries.Add([ordered]@{ role = 'java'; kind = 'toolchain'; path = $java; sourceRef = $java; version = $javaVersion; loading = 'java launcher' }) | Out-Null
  # python 故意不入基准：pre 应报 source-role-missing，而不是任何层启动失败
  $null = Write-P06ExecutionSourceBaseline -BaselinePath $driverBaselinePath -Repo $repo -Entries @($driverEntries.ToArray()) -ReleaseId $driverReleaseId -SourceCommit $headCommit -WorkDirectory (Join-Path $driverRelease 'baseline-work')
  $driverRoles = @($driverEntries | ForEach-Object { [string]$_.role })
  $driverManifest = [ordered]@{
    releaseId = $driverReleaseId
    sourceCommit = $headCommit
    toolchain = [ordered]@{ pwsh = $PSVersionTable.PSVersion.ToString(); java = $javaVersion; python = $pythonVersion }
    backendJar = [ordered]@{ path = (Join-Path $driverRelease 'backend.jar'); sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $driverRelease 'backend.jar')).Hash }
    balanceJar = [ordered]@{ path = $driverBalanceJar; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $driverBalanceJar).Hash }
    agentJar = [ordered]@{ path = (Join-Path $driverRelease 'agent.jar'); sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $driverRelease 'agent.jar')).Hash }
    extJars = @(foreach ($index in 0..3) {
      $path = Join-Path $driverRelease ("ext-{0}.jar" -f $index)
      [ordered]@{ path = $path; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $path).Hash }
    })
    tapClasses = @([ordered]@{ path = (Join-Path $driverRelease 'OtlpTraceTap.class'); sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $driverRelease 'OtlpTraceTap.class')).Hash })
    # 0a) 启动二进制绑定门排在 0b) source-binding pre 之前，因此合成 manifest 也必须登记
    # collectorExe 与 externalAux；否则本用例会先撞 startup-binary-unbound，失去"pre 先于任何层"的原判据。
    # collector/redis 用合成文件（只在 pre 之前做路径+sha 绑定，不会被启动）；
    # java/python 必须是真实工具链，因为 pre 之前要取它们的版本并写入来源条目。
    collectorExe = [ordered]@{ path = (Join-Path $driverRelease 'aux-collector.bin'); sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $driverRelease 'aux-collector.bin')).Hash }
    externalAux = @(
      [ordered]@{ name = 'redis-server'; path = (Join-Path $driverRelease 'aux-redis.bin'); sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $driverRelease 'aux-redis.bin')).Hash },
      [ordered]@{ name = 'java'; path = $java; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $java).Hash },
      [ordered]@{ name = 'python'; path = $python; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $python).Hash }
    )
    protobufJar = [ordered]@{ path = $proto; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $proto).Hash }
    otlpJar = [ordered]@{ path = $otlp; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $otlp).Hash }
    collectorConfig = [ordered]@{ path = $yaml; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $yaml).Hash }
    schemaSource = [ordered]@{ path = $schemaSource; sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $schemaSource).Hash }
    executionInputsBaseline = [ordered]@{ path = $driverBaselinePath; baselineSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $driverBaselinePath).Hash; releaseId = $driverReleaseId; roles = $driverRoles }
  }
  $driverManifestPath = Join-Path $driverRelease 'manifest.json'
  [System.IO.File]::WriteAllText($driverManifestPath, (ConvertTo-Json -InputObject $driverManifest -Depth 12), [System.Text.UTF8Encoding]::new($false))
  $driverRunId = $driverReleaseId
  $driverScript = Join-Path $repo 'test/observability/p06_c_round_driver.ps1'
  $driverStdout = (& (Get-Command pwsh).Source -NoProfile -File $driverScript -ReleaseId $driverReleaseId -RunId $driverRunId 2>&1 | Out-String)
  $driverExit = $LASTEXITCODE
  $driverRunDir = Join-Path $repo ('tmp/test/p06c-round/' + $driverRunId)
  $driverResultPath = Join-Path $driverRunDir 'round-result.json'
  $driverResult = if (Test-Path -LiteralPath $driverResultPath) { ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($driverResultPath)) } else { $null }
  $driverSourceBindPath = Join-Path $driverRunDir 'source-bind.json'
  $driverSourceBind = if (Test-Path -LiteralPath $driverSourceBindPath) { ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($driverSourceBindPath)) } else { $null }
  # 0a) 启动绑定门必须先在合成 manifest 上 PASS（门序：startup-binary-binding -> source-binding pre），
  # 否则下面"pre 先于任何层"的结论就不成立。
  $driverStartupBindPath = Join-Path $driverRunDir 'startup-bind.json'
  $driverStartupBind = if (Test-Path -LiteralPath $driverStartupBindPath) { ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($driverStartupBindPath)) } else { $null }
  $driverSourceProblem = if ($driverSourceBind -and @($driverSourceBind.problems).Count -gt 0) { [string]$driverSourceBind.problems[0].reason } else { '' }
  $ok16 = $driverExit -eq 1 `
    -and $driverResult -and $driverResult.verdict -eq 'RED' `
    -and $driverResult.blocked -eq 'source-preflight' `
    -and $driverResult.reason -eq 'source-role-missing' `
    -and $driverStartupBind -and $driverStartupBind.verdict -eq 'PASS' -and $driverStartupBind.reason -eq 'ok' `
    -and @($driverStartupBind.binaries).Count -eq 4 `
    -and @($driverStartupBind.binaries | Where-Object { -not $_.ok }).Count -eq 0 `
    -and [int]$driverResult.layersStarted -eq 0 `
    -and [int]$driverResult.requestsSent -eq 0 `
    -and $driverSourceBind -and $driverSourceBind.phase -eq 'pre' -and $driverSourceProblem -eq 'source-role-missing' `
    -and -not (Test-Path -LiteralPath (Join-Path $driverRunDir 'turn.json')) `
    -and -not (Test-Path -LiteralPath (Join-Path $driverRunDir 'readiness.json')) `
    -and -not (Test-Path -LiteralPath (Join-Path $driverRunDir 'process-evidence.json')) `
    -and -not (Test-Path -LiteralPath (Join-Path $driverRunDir 'db')) `
    -and -not (Test-Path -LiteralPath (Join-Path $driverRunDir 'redis')) `
    -and $driverStdout -match 'PREFLIGHT_BLOCKED=source-role-missing' `
    -and -not [regex]::IsMatch($driverStdout, '(?m)^STARTED ')
  Add-Case -Id 'P06-BIND-16' -Status $(if ($ok16) { 'PASS' } else { 'FAIL' }) -Detail ("exit={0} verdict={1}/{2} blocked={3} layers={4} requests={5} turn={6} readiness={7} db={8} startedLine={9} sourceBind={10}/{11} startupBind={12}/{13}" -f $driverExit, $driverResult.verdict, $driverResult.reason, $driverResult.blocked, $driverResult.layersStarted, $driverResult.requestsSent, (Test-Path -LiteralPath (Join-Path $driverRunDir 'turn.json')), (Test-Path -LiteralPath (Join-Path $driverRunDir 'readiness.json')), (Test-Path -LiteralPath (Join-Path $driverRunDir 'db')), [regex]::IsMatch($driverStdout, '(?m)^STARTED '), [string]$driverSourceProblem, $driverSourceBind.phase, [string]$driverStartupBind.verdict, [string]$driverStartupBind.reason)
} catch {
  $script:failed = $true
  Add-Case -Id 'HARNESS' -Status 'FAIL' -Detail $_.Exception.Message
} finally {
  $elapsed = [math]::Round(((Get-Date) - $started).TotalSeconds, 3)
  $caseRows = New-Object System.Collections.Generic.List[object]
  for ($index = 0; $index -lt $cases.Count; $index++) {
    $case = $cases[$index]
    $caseRows.Add([pscustomobject]@{ id = [string]$case.id; status = [string]$case.status; detail = [string]$case.detail }) | Out-Null
  }
  $summary = [pscustomobject]@{
    runDirectory = [string]$root
    elapsedSeconds = $elapsed
    failed = [bool]$failed
    blocked = [int]$blocked
    undecided = [int]$undecided
    cases = $caseRows.ToArray()
  }
  $json = ConvertTo-Json -InputObject $summary -Depth 6
  [System.IO.File]::WriteAllText((Join-Path $root 'direct-result.json'), $json, [System.Text.UTF8Encoding]::new($false))
  Write-Output "RUN_DIRECTORY=$root"
  Write-Output "ELAPSED_SECONDS=$elapsed"
}

if ($failed -or $blocked -gt 0 -or $undecided -gt 0) { exit 1 }
exit 0
