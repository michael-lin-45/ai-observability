# P06 候选 release 只读校验（正式入口，可重跑）
#
# 只读：不写基准、不改 manifest、不启动任何服务、不占端口。
# 校验项：manifest 冻结完整性（含 executionInputsBaseline 锚）→ 锚字节与基准一致
# → 本轮实际执行输入逐项与冻结基准比对（pre）。
# 另外用 release 目录聚合 digest 前后对比，证明本次运行没有向 release 写入任何字节。
param(
  [string]$Repo = '',
  [string]$ReleaseRoot = '',
  [string]$RunRoot = '',
  [Parameter(Mandatory)][string]$ReleaseId,
  [string]$ExpectBaselineSha256 = ''
)
$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($Repo)) { $Repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot) }
if ([string]::IsNullOrWhiteSpace($ReleaseRoot)) { $ReleaseRoot = Join-Path $Repo 'tmp/test/releases' }
if ([string]::IsNullOrWhiteSpace($RunRoot)) { $RunRoot = Join-Path $Repo 'tmp/test/p06-offline' }
. (Join-Path $Repo 'test/observability/p06_evidence_bind.ps1')

$release = Join-Path $ReleaseRoot $ReleaseId
$manifestPath = Join-Path $release 'manifest.json'
$manifest = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($manifestPath))
$baselinePath = [string]$manifest.executionInputsBaseline.path
$baselineDoc = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($baselinePath))
$check = Join-Path $RunRoot ('verify-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Path $check | Out-Null
$summary = [ordered]@{ releaseId = $ReleaseId; manifestPath = $manifestPath; baselinePath = $baselinePath; checks = New-Object System.Collections.Generic.List[object] }

function Add-Check([string]$Name, [bool]$Ok, [string]$Observed) {
  $summary.checks.Add([ordered]@{ name = $Name; ok = $Ok; observed = $Observed }) | Out-Null
  $tag = 'FAIL'
  if ($Ok) { $tag = 'PASS' }
  Write-Output ("{0} {1} {2}" -f $tag, $Name, $Observed)
}

function Get-FrozenBlobBytes([string]$Role) {
  # Frozen commit/blob, never HEAD: an already-frozen candidate must replay the same bytes
  # after HEAD moves. A missing role, missing commit/ref or digest mismatch fails here.
  $entry = @($baselineDoc.entries) | Where-Object { [string]$_.role -eq $Role } | Select-Object -First 1
  if (-not $entry) { throw ('baseline role missing: ' + $Role) }
  if ([string]::IsNullOrWhiteSpace([string]$entry.sourceCommit) -or [string]::IsNullOrWhiteSpace([string]$entry.sourceRef)) {
    throw ('baseline role ' + $Role + ' has no frozen commit/ref')
  }
  $spec = ([string]$entry.sourceCommit) + ':' + [string]$entry.sourceRef
  $bytes = Get-P06GitBlobBytes -Repo $Repo -Spec $spec
  $sha = Get-P06BytesSha256 -Bytes $bytes
  $expected = [string]$entry.sourceSha256
  if ([string]::IsNullOrWhiteSpace($expected)) { $expected = [string]$entry.expectedSha256 }
  if ([string]::IsNullOrWhiteSpace($expected)) { throw ('baseline role ' + $Role + ' has no pinned digest') }
  if ($sha -ne $expected.ToLower()) { throw ('frozen blob mismatch for ' + $Role + ': expected=' + $expected + ' actual=' + $sha + ' spec=' + $spec) }
  return $bytes
}

function Get-ActualEntries([string]$RunDirectory) {
  $fixtureRel = ([string](@($baselineDoc.entries) | Where-Object { [string]$_.role -eq 'fixture-model' } | Select-Object -First 1).sourceRef)
  $rerankerRel = ([string](@($baselineDoc.entries) | Where-Object { [string]$_.role -eq 'mock-reranker-snapshot' } | Select-Object -First 1).sourceRef)
  $fixtureTarget = Join-Path $RunDirectory 'fixtures/deterministic_model.py'
  New-Item -ItemType Directory -Path (Split-Path -Parent $fixtureTarget) -Force | Out-Null
  [System.IO.File]::WriteAllBytes($fixtureTarget, (Get-FrozenBlobBytes 'fixture-model'))
  $rerankerTarget = Join-Path $RunDirectory 'mock_reranker.snapshot.py'
  [System.IO.File]::WriteAllBytes($rerankerTarget, (Get-FrozenBlobBytes 'mock-reranker-snapshot'))
  $explodedBalance = Join-Path (Join-Path $RunDirectory 'exploded') 'balance'
  if (-not (Test-Path -LiteralPath $explodedBalance)) {
    [System.IO.Compression.ZipFile]::ExtractToDirectory([string]$manifest.balanceJar.path, $explodedBalance)
  }
  $entries = New-Object System.Collections.Generic.List[object]
  $entries.Add([ordered]@{ role = 'fixture-model'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $fixtureTarget; sourcePath = $fixtureRel }) | Out-Null
  $entries.Add([ordered]@{ role = 'mock-reranker-snapshot'; kind = 'git-blob-snapshot'; pathMode = 'git-blob-derived'; path = $rerankerTarget; sourcePath = $rerankerRel }) | Out-Null
  $entries.Add([ordered]@{ role = 'balance-exploded-classpath'; kind = 'frozen-jar-extraction'; pathMode = 'jar-extraction-derived'; path = $explodedBalance; sourcePath = [string]$manifest.balanceJar.path }) | Out-Null
  $entries.Add([ordered]@{ role = 'balance-jar-source'; kind = 'frozen-manifest'; path = [string]$manifest.balanceJar.path }) | Out-Null
  $index = 0
  foreach ($ext in @($manifest.extJars)) {
    $entries.Add([ordered]@{ role = ('ext-jar-' + $index); kind = 'frozen-manifest'; path = [string]$ext.path }) | Out-Null
    $index++
  }
  $entries.Add([ordered]@{ role = 'java'; kind = 'toolchain'; path = (Get-Command java).Source; version = [string]$manifest.toolchain.java }) | Out-Null
  $entries.Add([ordered]@{ role = 'python'; kind = 'toolchain'; path = (Get-Command python).Source; version = [string]$manifest.toolchain.python }) | Out-Null
  return @($entries.ToArray())
}

$digestBefore = Get-P06DirectoryDigest -Path $release

# 1) manifest 冻结完整性（含锚字段）
$freeze = Test-P06FreezeManifest -ManifestPath $manifestPath
Add-Check 'manifest-freeze-complete' ($freeze.Verdict -eq 'PASS') ([string]$freeze.Verdict + '/' + [string]$freeze.Reason + ' ' + [string]$freeze.Detail)

# 2) 锚与基准文件字节一致；可选按调用方给的期望值复核
$baselineFileSha = (Get-FileHash -Algorithm SHA256 -LiteralPath $baselinePath).Hash
$expected = [string]$manifest.executionInputsBaseline.baselineSha256
$anchorOk = ($expected -eq $baselineFileSha)
if (-not [string]::IsNullOrWhiteSpace($ExpectBaselineSha256)) { $anchorOk = $anchorOk -and ($ExpectBaselineSha256 -eq $baselineFileSha) }
Add-Check 'baseline-bytes-match-anchor' $anchorOk ("anchor=" + $expected + " file=" + $baselineFileSha)

# 3) 本轮实际执行输入逐项与冻结基准比对（pre）
$run = Join-Path $check 'run-pre'
New-Item -ItemType Directory -Path $run -Force | Out-Null
$entries = Get-ActualEntries -RunDirectory $run
$bind = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries $entries -RunDirectory $run -Phase pre -ManifestPath $manifestPath -ExpectedReleaseId $ReleaseId
Add-Check 'source-binding-pre' ($bind.Verdict -eq 'PASS') ([string]$bind.Verdict + '/' + [string]$bind.Reason + ' ' + [string]$bind.Detail)

# 4) 只读证明：release 目录聚合 digest 未变
$digestAfter = Get-P06DirectoryDigest -Path $release
Add-Check 'release-unmodified' ($digestBefore -eq $digestAfter) ("digest=" + $digestAfter)

$summary['allOk'] = -not (@($summary.checks | Where-Object { -not $_.ok }).Count -gt 0)
[System.IO.File]::WriteAllText((Join-Path $check 'verify-result.json'), (ConvertTo-Json -InputObject $summary -Depth 8), [System.Text.UTF8Encoding]::new($false))
Write-Output ('RESULT_JSON=' + (Join-Path $check 'verify-result.json'))
Write-Output ('ALL_OK=' + $summary['allOk'])
if (-not $summary['allOk']) { exit 1 }
exit 0
