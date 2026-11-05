# P06 冻结入口负控用例集（正式入口，可重复执行）
#
# 只读：不改基准、不改 manifest、不启动任何服务、不占端口。
# 每条用例要求"系统确实拒绝"且不变量成立；-Case all（默认）跑全部用例，
# 全部符合预期则退出 0，任一不符退出 1。
param(
  [string]$Repo = '',
  [string]$ReleaseRoot = '',
  [string]$RunRoot = '',
  [Parameter(Mandatory)][string]$ReleaseId,
  [ValidateSet('all', 'duplicate-freeze', 'anchor-sha', 'anchor-release', 'anchor-roles', 'anchor-expected-release', 'role-duplicate', 'empty-baseline')][string]$Case = 'all'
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
$scratch = Join-Path $RunRoot ('negctl-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Path $scratch | Out-Null

function New-Variant([scriptblock]$Mutate) {
  $doc = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($manifestPath))
  & $Mutate $doc
  $path = Join-Path $scratch ('manifest-' + [guid]::NewGuid().ToString('n').Substring(0, 8) + '.json')
  [System.IO.File]::WriteAllText($path, (ConvertTo-Json -InputObject $doc -Depth 12), [System.Text.UTF8Encoding]::new($false))
  return $path
}

function Invoke-Bind([string]$ManifestForBind, [string]$RunDirectory, [object[]]$Entries, [string]$ExpectedReleaseId) {
  New-Item -ItemType Directory -Path $RunDirectory -Force | Out-Null
  return (Test-P06ExecutionSourceBinding -BaselinePath ([string](ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($ManifestForBind))).executionInputsBaseline.path) -Entries $Entries -RunDirectory $RunDirectory -Phase pre -ManifestPath $ManifestForBind -ExpectedReleaseId $ExpectedReleaseId)
}

function Use-DummyEntries { return @([ordered]@{ role = 'dummy'; kind = 'frozen-manifest'; path = 'x' }) }

function Test-DuplicateFreeze {
  $before = (Get-FileHash -Algorithm SHA256 -LiteralPath $baselinePath).Hash
  $message = ''
  try {
    $null = Write-P06ExecutionSourceBaseline -BaselinePath $baselinePath -Repo $Repo -Entries @([ordered]@{ role = 'x'; kind = 'frozen-manifest'; path = $baselinePath }) -ReleaseId $ReleaseId
  } catch { $message = $_.Exception.Message }
  $after = (Get-FileHash -Algorithm SHA256 -LiteralPath $baselinePath).Hash
  $ok = ($message -like '*source-baseline-duplicate*') -and ($before -eq $after)
  return [ordered]@{ name = 'duplicate-freeze'; ok = $ok; observed = ('msg=' + $message + ' bytesUnchanged=' + ($before -eq $after) + ' sha=' + $after) }
}

function Test-AnchorVariant([string]$Name, [scriptblock]$Mutate) {
  $variant = New-Variant $Mutate
  $run = Join-Path $scratch ('run-' + $Name)
  $result = Invoke-Bind -ManifestForBind $variant -RunDirectory $run -Entries (Use-DummyEntries) -ExpectedReleaseId $ReleaseId
  $ok = ($result.Verdict -eq 'RED') -and ($result.Reason -eq 'source-baseline-anchor-mismatch')
  return [ordered]@{ name = $Name; ok = $ok; observed = ([string]$result.Verdict + '/' + [string]$result.Reason + ' ' + [string]$result.Detail) }
}

function Test-ExpectedRelease {
  $run = Join-Path $scratch 'run-anchor-expected-release'
  $result = Invoke-Bind -ManifestForBind $manifestPath -RunDirectory $run -Entries (Use-DummyEntries) -ExpectedReleaseId ($ReleaseId + '-run-id-mismatch')
  $ok = ($result.Verdict -eq 'RED') -and ($result.Reason -eq 'source-baseline-anchor-mismatch')
  return [ordered]@{ name = 'anchor-expected-release'; ok = $ok; observed = ([string]$result.Verdict + '/' + [string]$result.Reason + ' ' + [string]$result.Detail) }
}

function Test-RoleDuplicate {
  $dupBaseline = Join-Path $scratch 'dup-role-baseline.json'
  $freezeMessage = ''
  try {
    $null = Write-P06ExecutionSourceBaseline -BaselinePath $dupBaseline -Repo $Repo -Entries @(
      [ordered]@{ role = 'java'; kind = 'toolchain'; path = (Get-Command java).Source; version = 'x' },
      [ordered]@{ role = 'java'; kind = 'toolchain'; path = (Get-Command java).Source; version = 'x' }
    ) -ReleaseId $ReleaseId
  } catch { $freezeMessage = $_.Exception.Message }
  $freezeOk = ($freezeMessage -like '*source-role-duplicate*') -and (-not (Test-Path -LiteralPath $dupBaseline))
  $run = Join-Path $scratch 'run-dup-role'
  $result = Invoke-Bind -ManifestForBind $manifestPath -RunDirectory $run -Entries @(
    [ordered]@{ role = 'ext-jar-0'; kind = 'frozen-manifest'; path = 'a' },
    [ordered]@{ role = 'ext-jar-0'; kind = 'frozen-manifest'; path = 'b' }
  ) -ExpectedReleaseId $ReleaseId
  $bindOk = ($result.Verdict -eq 'RED') -and ($result.Reason -eq 'source-role-duplicate')
  return [ordered]@{ name = 'role-duplicate'; ok = ($freezeOk -and $bindOk); observed = ('freeze=' + $freezeMessage + '; bind=' + [string]$result.Verdict + '/' + [string]$result.Reason) }
}

function Test-EmptyBaseline {
  $head = (& git -C $Repo rev-parse HEAD | Out-String).Trim()
  $empty = Join-Path $scratch 'empty-baseline.json'
  $doc = [ordered]@{ schema = 'p06-execution-inputs-baseline/v1'; frozenAt = (Get-Date).ToString('o'); repo = $Repo; repoHead = $head; releaseId = $ReleaseId; sourceCommit = $head; entries = @() }
  $doc['baselineSha256'] = Get-P06SourceBaselineDigest -Document $doc
  [System.IO.File]::WriteAllText($empty, (ConvertTo-Json -InputObject $doc -Depth 8), [System.Text.UTF8Encoding]::new($false))
  $variant = New-Variant { param($d) $d.executionInputsBaseline.path = $empty; $d.executionInputsBaseline.baselineSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $empty).Hash; $d.executionInputsBaseline.roles = @() }
  $run = Join-Path $scratch 'run-empty'
  $result = Invoke-Bind -ManifestForBind $variant -RunDirectory $run -Entries (Use-DummyEntries) -ExpectedReleaseId $ReleaseId
  $ok = ($result.Verdict -eq 'RED') -and ($result.Reason -eq 'source-baseline-empty')
  return [ordered]@{ name = 'empty-baseline'; ok = $ok; observed = ([string]$result.Verdict + '/' + [string]$result.Reason + ' ' + [string]$result.Detail) }
}

$cases = @(
  [ordered]@{ name = 'duplicate-freeze'; run = { Test-DuplicateFreeze } },
  [ordered]@{ name = 'anchor-sha'; run = { Test-AnchorVariant 'anchor-sha' { param($d) $d.executionInputsBaseline.baselineSha256 = ('0' * 64) } } },
  [ordered]@{ name = 'anchor-release'; run = { Test-AnchorVariant 'anchor-release' { param($d) $d.executionInputsBaseline.releaseId = ($ReleaseId + '-anchor-mismatch') } } },
  [ordered]@{ name = 'anchor-roles'; run = { Test-AnchorVariant 'anchor-roles' { param($d) $d.executionInputsBaseline.roles = @('fixture-model') } } },
  [ordered]@{ name = 'anchor-expected-release'; run = { Test-ExpectedRelease } },
  [ordered]@{ name = 'role-duplicate'; run = { Test-RoleDuplicate } },
  [ordered]@{ name = 'empty-baseline'; run = { Test-EmptyBaseline } }
)
$selected = $cases
if ($Case -ne 'all') { $selected = @($cases | Where-Object { $_.name -eq $Case }) }

$results = New-Object System.Collections.Generic.List[object]
foreach ($item in $selected) {
  $result = & $item.run
  $results.Add($result) | Out-Null
  $tag = 'FAIL'
  if ($result.ok) { $tag = 'PASS' }
  Write-Output ("{0} {1} {2}" -f $tag, $result.name, $result.observed)
}

$allOk = -not (@($results | Where-Object { -not $_.ok }).Count -gt 0)
$summary = [ordered]@{ releaseId = $ReleaseId; baselinePath = $baselinePath; allOk = $allOk; cases = @($results.ToArray()) }
[System.IO.File]::WriteAllText((Join-Path $scratch 'negctl-result.json'), (ConvertTo-Json -InputObject $summary -Depth 8), [System.Text.UTF8Encoding]::new($false))
Write-Output ('RESULT_JSON=' + (Join-Path $scratch 'negctl-result.json'))
Write-Output ('ALL_OK=' + $allOk)
if (-not $allOk) { exit 1 }
exit 0
