# Read-only release verification; derived inputs live only in a fresh private run.
# A source pin resolves entry.sourceCommit:entry.sourceRef. False pins are never repaired.
param(
  [string]$Repo = '', [string]$ReleaseRoot = '', [string]$RunRoot = '',
  [Parameter(Mandatory)][string]$ReleaseId, [string]$ExpectBaselineSha256 = ''
)
$ErrorActionPreference = 'Stop'
if (-not $Repo) { $Repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot) }
if (-not $ReleaseRoot) { $ReleaseRoot = Join-Path $Repo 'tmp/test/releases' }
if (-not $RunRoot) { $RunRoot = Join-Path $Repo 'tmp/test/p06-offline' }
. (Join-Path $PSScriptRoot 'p06_evidence_bind.ps1')
$release = Join-Path $ReleaseRoot $ReleaseId
$manifestPath = Join-Path $release 'manifest.json'
$check = Join-Path $RunRoot ('verify-' + [guid]::NewGuid().ToString('n'))
New-Item -ItemType Directory -Path $check | Out-Null
$summary = [ordered]@{ releaseId = $ReleaseId; manifestPath = $manifestPath; checks = [System.Collections.Generic.List[object]]::new() }
function Add-Check([string]$Name, [bool]$Ok, [string]$Observed) {
  $summary.checks.Add([ordered]@{ name = $Name; ok = $Ok; observed = $Observed })
  Write-Output ('{0} {1} {2}' -f $(if ($Ok) { 'PASS' } else { 'FAIL' }), $Name, $Observed)
}
$digestBefore = Get-P06DirectoryDigest -Path $release
try {
  $manifest = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($manifestPath))
  $baselinePath = [string]$manifest.executionInputsBaseline.path
  $summary['baselinePath'] = $baselinePath
  $freeze = Test-P06FreezeManifest -ManifestPath $manifestPath
  Add-Check 'manifest-freeze-complete' ($freeze.Verdict -eq 'PASS') ($freeze.Reason + ' ' + $freeze.Detail)
  if ($freeze.Verdict -ne 'PASS') { throw 'manifest verification failed' }
  $sha = (Get-FileHash -Algorithm SHA256 -LiteralPath $baselinePath).Hash
  $ok = -not $ExpectBaselineSha256 -or $ExpectBaselineSha256 -eq $sha
  Add-Check 'baseline-bytes-match-anchor' $ok ('file=' + $sha)
  if (-not $ok) { throw 'caller baseline anchor mismatch' }
  $baseline = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($baselinePath))
  $run = Join-Path $check 'run-pre'
  New-Item -ItemType Directory -Path $run | Out-Null
  $entries = [System.Collections.Generic.List[object]]::new()
  $index = 0
  foreach ($entry in @($baseline.entries)) {
    $path = [string]$entry.path
    $sourcePath = $path
    if ($entry.pathMode -eq 'git-blob-derived') {
      $pin = Get-P06PinnedGitSource -Repo $Repo -Entry $entry
      Assert-P06GitSourceDigest -Entry $entry -Pinned $pin -Frozen
      $path = Join-Path $run ('snapshot-' + $index)
      [System.IO.File]::WriteAllBytes($path, $pin.bytes)
    } elseif ($entry.pathMode -eq 'jar-extraction-derived') {
      $path = Join-Path $run ('exploded-' + $index)
      [System.IO.Compression.ZipFile]::ExtractToDirectory($sourcePath, $path)
    }
    $actual = [ordered]@{ role = [string]$entry.role; kind = [string]$entry.kind; path = $path; sourcePath = $sourcePath }
    if ($entry.kind -eq 'toolchain' -and $entry.role -in @('java', 'python')) {
      $path = (Get-Command ([string]$entry.role)).Source
      $actual.path = $path
      $arg = if ($entry.role -eq 'java') { '-version' } else { '--version' }
      $actual['version'] = (((& $path $arg 2>&1 | Out-String).Trim() -split "`r?`n")[0])
      if ($LASTEXITCODE -ne 0) { throw ('toolchain version failed: ' + $entry.role) }
    }
    $entries.Add($actual)
    $index++
  }
  $bind = Test-P06ExecutionSourceBinding -BaselinePath $baselinePath -Entries @($entries.ToArray()) -RunDirectory $run -ManifestPath $manifestPath -ExpectedReleaseId $ReleaseId
  Add-Check 'source-binding-pre' ($bind.Verdict -eq 'PASS') ($bind.Reason + ' ' + $bind.Detail)
} catch {
  Add-Check 'verification-error' $false $_.Exception.Message
} finally {
  $digestAfter = Get-P06DirectoryDigest -Path $release
  Add-Check 'release-unmodified' ($digestBefore -eq $digestAfter) ('before=' + $digestBefore + ' after=' + $digestAfter)
  $summary['allOk'] = @($summary.checks | Where-Object { -not $_.ok }).Count -eq 0
  $result = Join-Path $check 'verify-result.json'
  [System.IO.File]::WriteAllText($result, (ConvertTo-Json -InputObject $summary -Depth 8), [System.Text.UTF8Encoding]::new($false))
  Write-Output ('RESULT_JSON=' + $result)
  Write-Output ('ALL_OK=' + $summary.allOk)
}
if (-not $summary.allOk) { exit 1 }
exit 0
