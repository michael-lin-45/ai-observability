# Offline source-pin regression. Synthetic Git/ZIP inputs only; never starts a service.
param([Parameter(Mandatory)][string]$OutputRoot)
$ErrorActionPreference = 'Stop'
. $PROFILE 6>$null
. (Join-Path $PSScriptRoot 'p06_evidence_bind.ps1')
if (Test-Path -LiteralPath $OutputRoot) { throw 'test output must be fresh' }
New-Item -ItemType Directory -Path $OutputRoot | Out-Null
$started = [datetime]::UtcNow.ToString('o')
$results = [System.Collections.Generic.List[object]]::new()
function Check([string]$Name, [scriptblock]$Body) {
  try { & $Body; $results.Add(@{ name = $Name; ok = $true }); Write-Output ('PASS ' + $Name) }
  catch { $results.Add(@{ name = $Name; ok = $false; error = $_.Exception.Message }); Write-Output ('FAIL ' + $Name + ': ' + $_.Exception.Message) }
}
function Assert([bool]$Ok, [string]$Detail) { if (-not $Ok) { throw $Detail } }
function Json-Write($Value, [string]$Path) { [IO.File]::WriteAllText($Path, (ConvertTo-Json -InputObject $Value -Depth 20)) }
function Clone($Value) { return (ConvertFrom-Json -AsHashtable -InputObject (ConvertTo-Json -InputObject $Value -Depth 20)) }
$repo = Join-Path $OutputRoot 'repo'
New-Item -ItemType Directory -Path $repo | Out-Null
function Invoke-FixtureGit([string[]]$Arguments) {
  $value = & git.exe -C $repo @Arguments 2>&1
  if ($LASTEXITCODE -ne 0) { throw ('git failed: ' + ($value -join ' ')) }
  return (($value | Out-String).Trim())
}
$null = Invoke-FixtureGit @('init', '--quiet')
$null = Invoke-FixtureGit @('config', 'user.name', 'offline-fixture')
$null = Invoke-FixtureGit @('config', 'user.email', 'offline-fixture@example.invalid')
$null = Invoke-FixtureGit @('config', 'core.autocrlf', 'false')
$fixture = 'demo/mobile-bank-jiuwen-java/adapter/testing/deterministic_model.py'
$reranker = 'demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/mock_reranker.py'
$adapterReranker = 'demo/mobile-bank-jiuwen-java/adapter/testing/mock_reranker.py'
$tapRef = 'test/observability/OtlpTraceTap.java'
foreach ($ref in @($fixture, $reranker, $tapRef)) { New-Item -ItemType Directory -Path (Split-Path -Parent (Join-Path $repo $ref)) -Force | Out-Null }
[byte[]]$old = [Text.Encoding]::UTF8.GetBytes("# 第一版`r`nprint('old')`r`n")
[byte[]]$new = [Text.Encoding]::UTF8.GetBytes("# 第二版`nprint('new')`n")
[IO.File]::WriteAllBytes((Join-Path $repo $fixture), $old)
[IO.File]::WriteAllBytes((Join-Path $repo $reranker), $old)
[IO.File]::WriteAllText((Join-Path $repo $tapRef), 'public class OtlpTraceTap { public static final String VERSION = "old"; }')
[IO.File]::WriteAllBytes((Join-Path $repo 'raw.bin'), [byte[]]@(0, 255, 128, 13, 10, 1))
[IO.File]::WriteAllBytes((Join-Path $repo 'empty.bin'), [byte[]]@())
$null = Invoke-FixtureGit @('add', '.'); $null = Invoke-FixtureGit @('commit', '--quiet', '-m', 'old fixture')
$oldCommit = Invoke-FixtureGit @('rev-parse', 'HEAD')
[IO.File]::WriteAllBytes((Join-Path $repo $fixture), $new)
[IO.File]::WriteAllBytes((Join-Path $repo $reranker), $new)
[byte[]]$adapterBytes = [Text.Encoding]::UTF8.GetBytes("# adapter fixture`n")
[IO.File]::WriteAllBytes((Join-Path $repo $adapterReranker), $adapterBytes)
[IO.File]::WriteAllText((Join-Path $repo $tapRef), 'public class OtlpTraceTap { public static final String VERSION = "new"; }')
$null = Invoke-FixtureGit @('add', '.'); $null = Invoke-FixtureGit @('commit', '--quiet', '-m', 'new fixture')
$newCommit = Invoke-FixtureGit @('rev-parse', 'HEAD')
$oldSha = Get-P06BytesSha256 -Bytes $old
$newSha = Get-P06BytesSha256 -Bytes $new
function New-Zip([string]$Path, [hashtable]$Contents) {
  $zip = [IO.Compression.ZipFile]::Open($Path, [IO.Compression.ZipArchiveMode]::Create)
  try { foreach ($key in $Contents.Keys) { $stream = $zip.CreateEntry($key).Open(); try { [byte[]]$b = $Contents[$key]; $stream.Write($b, 0, $b.Length) } finally { $stream.Dispose() } } }
  finally { $zip.Dispose() }
}
$zip = Join-Path $OutputRoot 'balance.jar'
$smallJar = Join-Path $OutputRoot 'small.jar'
New-Zip $smallJar @{ 'fixture.txt' = [byte[]]@(1, 2, 3) }
$extNames = @('one.jar', 'two.jar', 'three.jar', 'four.jar')
$zipData = @{ 'BOOT-INF/classes/fixture.txt' = [byte[]]@(4, 5, 6) }
foreach ($name in $extNames) { $zipData['BOOT-INF/lib/' + $name] = [IO.File]::ReadAllBytes($smallJar) }
New-Zip $zip $zipData
$backend = Join-Path $OutputRoot 'backend.jar'
New-Zip $backend @{ 'BOOT-INF/lib/h2-fixture.jar' = [IO.File]::ReadAllBytes($smallJar) }
$java = (Get-Command java).Source; $python = (Get-Command python).Source
$entries = @(
  @{ role = 'fixture-model'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $fixture; sourceRef = $fixture; sourceCommit = $oldCommit; sourceState = 'commit-blob' },
  @{ role = 'mock-reranker-snapshot'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $reranker; sourceRef = $reranker; sourceCommit = $oldCommit; sourceState = 'commit-blob' },
  @{ role = 'balance-exploded-classpath'; kind = 'frozen-jar-extraction'; pathMode = 'jar-extraction-derived'; path = $zip; sourceRef = 'release=synthetic'; sourceCommit = $oldCommit; sourceState = 'frozen-jar'; digestMode = 'directory' },
  @{ role = 'java'; kind = 'toolchain'; path = $java; sourceRef = $java; version = (((& $java -version 2>&1 | Out-String).Trim() -split "`r?`n")[0]) },
  @{ role = 'python'; kind = 'toolchain'; path = $python; sourceRef = $python; version = ((& $python --version | Out-String).Trim()) }
)
$baselinePath = Join-Path $OutputRoot 'baseline.json'
$baseline = Write-P06ExecutionSourceBaseline -BaselinePath $baselinePath -Repo $repo -Entries $entries -ReleaseId 'synthetic' -SourceCommit $oldCommit -WorkDirectory (Join-Path $OutputRoot 'baseline-work')
Check 'historical-commit-not-head' {
  Assert ($baseline.entries[0].expectedSha256 -eq $oldSha -and $oldSha -ne $newSha) 'froze HEAD instead of declared commit'
  Assert ($baseline.repoHead -eq $newCommit) 'fixture did not exercise different HEAD'
  Assert ($baseline.entries[0].blobSha256 -eq (Invoke-FixtureGit @('rev-parse', ($oldCommit + ':' + $fixture)))) 'blob identity wrong'
}
Check 'binary-bytes-exact' {
  $pin = Get-P06PinnedGitSource -Repo $repo -Entry @{ sourceCommit = $oldCommit; sourceRef = 'raw.bin' }
  Assert ($pin.sha256 -eq (Get-FileHash -LiteralPath (Join-Path $repo 'raw.bin')).Hash.ToLower()) 'binary bytes normalized'
}
Check 'empty-blob-exact' {
  $pin = Get-P06PinnedGitSource -Repo $repo -Entry @{ sourceCommit = $oldCommit; sourceRef = 'empty.bin' }
  Assert ($pin.bytes.Length -eq 0) 'empty blob changed'
}
$snapshot = Join-Path $OutputRoot 'snapshot.py'; [IO.File]::WriteAllBytes($snapshot, $old)
$snapshot2 = Join-Path $OutputRoot 'snapshot2.py'; [IO.File]::WriteAllBytes($snapshot2, $old)
$exploded = Join-Path $OutputRoot 'exploded'; [IO.Compression.ZipFile]::ExtractToDirectory($zip, $exploded)
$actual = @(
  @{ role = 'fixture-model'; kind = 'git-blob-snapshot'; path = $snapshot; sourcePath = $fixture },
  @{ role = 'mock-reranker-snapshot'; kind = 'git-blob-snapshot'; path = $snapshot2; sourcePath = $reranker },
  @{ role = 'balance-exploded-classpath'; kind = 'frozen-jar-extraction'; path = $exploded; sourcePath = $zip },
  @{ role = 'java'; kind = 'toolchain'; path = $java; version = $entries[3].version },
  @{ role = 'python'; kind = 'toolchain'; path = $python; version = $entries[4].version }
)
function Bind([string]$Path = $baselinePath, [string]$Phase = 'pre', $Pre = $null) {
  $run = Join-Path $OutputRoot ('bind-' + [guid]::NewGuid().ToString('n')); New-Item -ItemType Directory -Path $run | Out-Null
  return (Test-P06ExecutionSourceBinding -BaselinePath $Path -Entries $actual -RunDirectory $run -Phase $Phase -PreActual $Pre)
}
Check 'pre-post-and-artifact-kinds' {
  $pre = Bind; Assert ($pre.Verdict -eq 'PASS') ($pre | ConvertTo-Json -Depth 8)
  $post = Bind -Phase post -Pre $pre.Hashes; Assert ($post.Verdict -eq 'PASS') 'unchanged post failed'
}
Check 'mutated-snapshot-post-red' {
  [IO.File]::WriteAllBytes($snapshot, $new)
  try { $r = Bind -Phase post; Assert ($r.Verdict -eq 'RED' -and $r.Reason -eq 'source-input-mutated') 'mutated post accepted' }
  finally { [IO.File]::WriteAllBytes($snapshot, $old) }
}
Check 'self-consistent-old-false-pin-red' {
  $fake = Clone $baseline
  $fake.entries[0].expectedSha256 = $newSha; $fake.entries[0].sourceSha256 = $newSha
  $fake.entries[0].blobSha256 = Invoke-FixtureGit @('rev-parse', ($newCommit + ':' + $fixture))
  $fake.baselineSha256 = Get-P06SourceBaselineDigest -Document $fake
  $path = Join-Path $OutputRoot 'false-pin.json'; Json-Write $fake $path
  [IO.File]::WriteAllBytes($snapshot, $new)
  try { $r = Bind -Path $path; Assert ($r.Verdict -eq 'RED' -and $r.Reason -eq 'source-pin-unverified') 'self-consistent false pin accepted' }
  finally { [IO.File]::WriteAllBytes($snapshot, $old) }
}
$badPins = @(
  @{ name = 'missing-commit'; commit = ('0' * 40); ref = $fixture },
  @{ name = 'short-commit'; commit = $oldCommit.Substring(0, 7); ref = $fixture },
  @{ name = 'revision-expression'; commit = 'HEAD'; ref = $fixture },
  @{ name = 'missing-ref'; commit = $oldCommit; ref = 'absent.py' },
  @{ name = 'tree-not-blob'; commit = $oldCommit; ref = 'demo' },
  @{ name = 'traversal-ref'; commit = $oldCommit; ref = '../raw.bin' },
  @{ name = 'absolute-ref'; commit = $oldCommit; ref = 'C:/raw.bin' }
)
foreach ($bad in $badPins) {
  Check ($bad.name + '-red') {
    $failed = $false
    try { $null = Get-P06PinnedGitSource -Repo $repo -Entry @{ sourceCommit = $bad.commit; sourceRef = $bad.ref } } catch { $failed = $true }
    Assert $failed 'invalid pin accepted'
  }
}
function Freeze-Reject($ChangedEntries) {
  $path = Join-Path $OutputRoot ('rejected-' + [guid]::NewGuid().ToString('n') + '.json')
  $failed = $false
  try { $null = Write-P06ExecutionSourceBaseline -BaselinePath $path -Repo $repo -Entries $ChangedEntries } catch { $failed = $true }
  Assert ($failed -and -not (Test-Path -LiteralPath $path)) 'bad input wrote a baseline'
}
Check 'wrong-supplied-digest-no-freeze' {
  $bad = Clone $entries; $bad[0].expectedSha256 = $newSha; Freeze-Reject $bad
}
Check 'wrong-supplied-blob-object-no-freeze' {
  $bad = Clone $entries; $bad[0].blobSha256 = ('0' * 40); Freeze-Reject $bad
}
Check 'different-derived-ref-no-freeze' {
  $bad = Clone $entries; $bad[0].sourceRef = 'raw.bin'; Freeze-Reject $bad
}
$literal = Join-Path $OutputRoot 'literal.py'
Check 'worktree-vs-declared-commit-no-freeze' {
  [IO.File]::WriteAllBytes($literal, $new)
  $bad = Clone $entries; $bad[0].kind = 'worktree-script'; $bad[0].pathMode = 'literal'; $bad[0].path = $literal
  Freeze-Reject $bad
}
Check 'matching-literal-code-freeze' {
  [IO.File]::WriteAllBytes($literal, $old)
  $good = Clone $entries; $good[0].kind = 'worktree-script'; $good[0].pathMode = 'literal'; $good[0].path = $literal
  $path = Join-Path $OutputRoot 'literal-good.json'
  $b = Write-P06ExecutionSourceBaseline -BaselinePath $path -Repo $repo -Entries $good -WorkDirectory (Join-Path $OutputRoot 'literal-work')
  Assert ($b.entries[0].sourceSha256 -eq $oldSha) 'literal was not pinned'
}
Check 'head-advance-does-not-rewrite-pin' {
  [IO.File]::WriteAllText((Join-Path $repo 'later.txt'), 'later')
  $null = Invoke-FixtureGit @('add', '.'); $null = Invoke-FixtureGit @('commit', '--quiet', '-m', 'advance HEAD')
  Assert ((Bind).Verdict -eq 'PASS') 'HEAD advance changed binding'
}
$releases = Join-Path $OutputRoot 'releases'
$runs = Join-Path $OutputRoot 'offline-runs'
$evidence = Join-Path $OutputRoot 'evidence'
$yaml = Join-Path $OutputRoot 'collector.yaml'; [IO.File]::WriteAllText($yaml, '# not executable synthetic fixture')
$collector = Join-Path $OutputRoot 'collector.exe'; [IO.File]::WriteAllBytes($collector, [byte[]]@(0, 1, 2, 3))
$buildArgs = @{ Repo = $repo; SourceCommit = $oldCommit; ReleaseRoot = $releases; RunRoot = $runs; EvidenceRoot = $evidence; ReleaseId = 'synthetic-cli'; BackendJarSource = $backend; BalanceJarSource = $zip; AgentJarSource = $zip; ProtobufJarSource = $smallJar; OtlpJarSource = $smallJar; CollectorConfigSource = $yaml; CollectorExeSource = $collector; TapSource = $tapRef; H2Entry = 'BOOT-INF/lib/h2-fixture.jar'; ExtJarNames = $extNames; RedisPath = $collector }
Check 'real-build-entry-and-pinned-javac-source' {
  & (Join-Path $PSScriptRoot 'build_release.ps1') @buildArgs *> (Join-Path $OutputRoot 'build.log')
  $release = Join-Path $releases 'synthetic-cli'
  Assert (Test-Path -LiteralPath (Join-Path $release 'tapclasses/OtlpTraceTap.class')) 'no actual javac output'
  $bytes = [IO.File]::ReadAllBytes((Join-Path $release 'OtlpTraceTap.java'))
  Assert ((Get-P06BytesSha256 $bytes) -eq (Get-P06PinnedGitSource -Repo $repo -Entry @{ sourceCommit = $oldCommit; sourceRef = $tapRef }).sha256) 'javac source from HEAD'
  $oldReranker = (ConvertFrom-Json -AsHashtable ([IO.File]::ReadAllText((Join-Path $release 'execution-inputs-baseline.json')))).entries |
    Where-Object { $_.role -eq 'mock-reranker-snapshot' }
  Assert ($oldReranker.sourceRef -eq $reranker -and $oldReranker.expectedSha256 -eq $oldSha) 'historical release picked the later adapter'
}
Check 'new-release-pins-adapter-reranker-in-declared-commit' {
  $adapterArgs = $buildArgs.Clone()
  $adapterArgs.SourceCommit = $newCommit
  $adapterArgs.ReleaseId = 'synthetic-adapter'
  & (Join-Path $PSScriptRoot 'build_release.ps1') @adapterArgs *> (Join-Path $OutputRoot 'build-adapter.log')
  $release = Join-Path $releases $adapterArgs.ReleaseId
  $newReranker = (ConvertFrom-Json -AsHashtable ([IO.File]::ReadAllText((Join-Path $release 'execution-inputs-baseline.json')))).entries |
    Where-Object { $_.role -eq 'mock-reranker-snapshot' }
  Assert ($newReranker.sourceRef -eq $adapterReranker -and $newReranker.expectedSha256 -eq (Get-P06BytesSha256 $adapterBytes)) 'new release used the vendor bytes'
  & pwsh.exe -File (Join-Path $PSScriptRoot 'verify_offline.ps1') -Repo $repo -ReleaseRoot $releases -RunRoot $runs -ReleaseId $adapterArgs.ReleaseId *> (Join-Path $OutputRoot 'verify-adapter.log')
  Assert ($LASTEXITCODE -eq 0) ([IO.File]::ReadAllText((Join-Path $OutputRoot 'verify-adapter.log')))
}
Check 'real-offline-verify-entry' {
  & pwsh.exe -File (Join-Path $PSScriptRoot 'verify_offline.ps1') -Repo $repo -ReleaseRoot $releases -RunRoot $runs -ReleaseId synthetic-cli *> (Join-Path $OutputRoot 'verify.log')
  Assert ($LASTEXITCODE -eq 0) ([IO.File]::ReadAllText((Join-Path $OutputRoot 'verify.log')))
}
Check 'original-seven-negative-controls' {
  & pwsh.exe -File (Join-Path $PSScriptRoot 'negctl.ps1') -Repo $repo -ReleaseRoot $releases -RunRoot $runs -ReleaseId synthetic-cli *> (Join-Path $OutputRoot 'negctl.log')
  Assert ($LASTEXITCODE -eq 0) ([IO.File]::ReadAllText((Join-Path $OutputRoot 'negctl.log')))
}
Check 'offline-verify-false-pin-even-with-new-anchor-red' {
  $release = Join-Path $releases 'synthetic-cli'
  $manifestPath = Join-Path $release 'manifest.json'; $frozenPath = Join-Path $release 'execution-inputs-baseline.json'
  $manifestBytes = [IO.File]::ReadAllBytes($manifestPath); $baselineBytes = [IO.File]::ReadAllBytes($frozenPath)
  try {
    $fake = ConvertFrom-Json -AsHashtable ([Text.Encoding]::UTF8.GetString($baselineBytes))
    $fake.entries[0].expectedSha256 = $newSha; $fake.entries[0].sourceSha256 = $newSha
    $fake.entries[0].blobSha256 = Invoke-FixtureGit @('rev-parse', ($newCommit + ':' + $fixture))
    $fake.baselineSha256 = Get-P06SourceBaselineDigest -Document $fake; Json-Write $fake $frozenPath
    $manifest = ConvertFrom-Json -AsHashtable ([Text.Encoding]::UTF8.GetString($manifestBytes))
    $manifest.executionInputsBaseline.baselineSha256 = (Get-FileHash -LiteralPath $frozenPath).Hash
    $manifest.executionInputsBaseline.selfSha256 = $fake.baselineSha256; Json-Write $manifest $manifestPath
    $before = Get-P06DirectoryDigest $release
    & pwsh.exe -File (Join-Path $PSScriptRoot 'verify_offline.ps1') -Repo $repo -ReleaseRoot $releases -RunRoot $runs -ReleaseId synthetic-cli *> (Join-Path $OutputRoot 'false-pin-cli.log')
    Assert ($LASTEXITCODE -eq 1 -and ([IO.File]::ReadAllText((Join-Path $OutputRoot 'false-pin-cli.log')) -match 'source-pin-mismatch')) 'false pin was not rejected by source check'
    Assert ($before -eq (Get-P06DirectoryDigest $release)) 'verifier rewrote false pin'
  } finally { [IO.File]::WriteAllBytes($manifestPath, $manifestBytes); [IO.File]::WriteAllBytes($frozenPath, $baselineBytes) }
}
Check 'duplicate-release-create-only' {
  $release = Join-Path $releases 'synthetic-cli'; $before = Get-P06DirectoryDigest $release
  $failed = $false
  try { & (Join-Path $PSScriptRoot 'build_release.ps1') @buildArgs *> (Join-Path $OutputRoot 'duplicate.log') } catch { $failed = $true }
  Assert ($failed -and $before -eq (Get-P06DirectoryDigest $release)) 'duplicate release mutated'
}
Check 'collector-tamper-not-hidden-by-baseline' {
  $path = Join-Path $releases 'synthetic-cli/otelcol-contrib.exe'; $bytes = [IO.File]::ReadAllBytes($path)
  [IO.File]::WriteAllBytes($path, [byte[]]@(7, 8, 9))
  try {
    & pwsh.exe -File (Join-Path $PSScriptRoot 'verify_offline.ps1') -Repo $repo -ReleaseRoot $releases -RunRoot $runs -ReleaseId synthetic-cli *> (Join-Path $OutputRoot 'collector-red.log')
    Assert ($LASTEXITCODE -eq 1) 'mutated collector accepted'
    Assert (([IO.File]::ReadAllText((Join-Path $OutputRoot 'collector-red.log'))) -match 'otelcol-contrib.exe') 'collector was not the rejection source'
  } finally { [IO.File]::WriteAllBytes($path, $bytes) }
}
Check 'tap-source-commit-mismatch-red' {
  $path = Join-Path $releases 'synthetic-cli/manifest.json'; $bytes = [IO.File]::ReadAllBytes($path)
  try {
    $doc = ConvertFrom-Json -AsHashtable ([Text.Encoding]::UTF8.GetString($bytes)); $doc.schemaSourceGit.sourceCommit = $newCommit; Json-Write $doc $path
    & pwsh.exe -File (Join-Path $PSScriptRoot 'verify_offline.ps1') -Repo $repo -ReleaseRoot $releases -RunRoot $runs -ReleaseId synthetic-cli *> (Join-Path $OutputRoot 'tap-pin-red.log')
    Assert ($LASTEXITCODE -eq 1 -and ([IO.File]::ReadAllText((Join-Path $OutputRoot 'tap-pin-red.log')) -match 'tap source pin mismatch')) 'wrong tap commit accepted'
  } finally { [IO.File]::WriteAllBytes($path, $bytes) }
}
Json-Write @{ startedAt = $started; endedAt = [datetime]::UtcNow.ToString('o'); repo = $repo; oldCommit = $oldCommit; laterCommit = (Invoke-FixtureGit @('rev-parse', 'HEAD')); cases = @($results.ToArray()); allOk = (@($results | Where-Object { -not $_.ok }).Count -eq 0) } (Join-Path $OutputRoot 'test-result.json')
if (@($results | Where-Object { -not $_.ok }).Count) { exit 1 }
exit 0
