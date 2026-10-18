#Requires -Version 7.0
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
. (Join-Path $root 'scripts/observability/jiuwen-bank-artifacts.ps1')
$temp = Join-Path ([IO.Path]::GetTempPath()) ('jiuwen-artifacts-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $temp | Out-Null
$passed = 0
function Check([bool]$ok, [string]$message) { if (-not $ok) { throw $message }; $script:passed++ }
function MustReject([scriptblock]$action, [string]$message) {
  $rejected = $false
  try { & $action | Out-Null } catch { $rejected = $true }
  Check $rejected $message
}
try {
  $source = Join-Path $temp 'source.jar'; $target = Join-Path $temp 'embedded.jar'
  [IO.File]::WriteAllText($source, 'new1'); [IO.File]::WriteAllText($target, 'old1')
  Check (Sync-JiuwenEmbeddedArtifact $source $target) 'Same length but different content must be replaced'
  Check ((Get-FileHash $source).Hash -eq (Get-FileHash $target).Hash) 'Copied bytes must match'
  Check (-not (Sync-JiuwenEmbeddedArtifact $source $target)) 'Identical content must not be replaced'
  $carrier = Join-Path $temp 'carrier'; $upstream = Join-Path $carrier 'upstream'
  $bank = Join-Path $upstream 'bank-intent-acceptance-demo'
  New-Item -ItemType Directory -Path $bank | Out-Null
  $mock = Join-Path $bank 'mock_reranker.py'; [IO.File]::WriteAllText($mock, '# canary only')
  $sha = (Get-FileHash $mock).Hash
  $rev = 'a' * 40
  [IO.File]::WriteAllText((Join-Path $carrier 'VENDOR.md'), "| agent-solution | common | $rev |")
  $report = Join-Path $temp 'snapshot-report.json'
  @{carrier='mobile-bank-jiuwen-java';commit=$rev;files=1;scanExitCode=0} | ConvertTo-Json | Set-Content $report
  $manifest = Join-Path $temp 'upstream-sha256.txt'
  [IO.File]::WriteAllText($manifest, "$sha  bank-intent-acceptance-demo/mock_reranker.py`n")
  $dest = Join-Path $temp 'mock.snapshot.py'
  $proof = Copy-JiuwenVendorMock $report $carrier $dest
  Check ($proof.commit -eq $rev -and (Get-FileHash $dest).Hash -eq $sha) 'Verified vendor mock must be copied'
  [IO.File]::WriteAllText($mock, '# changed bytes')
  MustReject { Copy-JiuwenVendorMock $report $carrier $dest } 'Source drift must reject'
  [IO.File]::WriteAllText($mock, '# canary only')
  [IO.File]::WriteAllText($manifest, "$sha  ../escape.py`n")
  MustReject { Copy-JiuwenVendorMock $report $carrier $dest } 'Escaping manifest must reject'
  [IO.File]::WriteAllText($manifest, "$sha  bank-intent-acceptance-demo/mock_reranker.py`n")
  [IO.File]::WriteAllText((Join-Path $upstream 'unlisted.txt'), 'unexpected')
  MustReject { Copy-JiuwenVendorMock $report $carrier $dest } 'Extra source file must reject'
  Remove-Item -LiteralPath (Join-Path $upstream 'unlisted.txt')
  $buildDir = Join-Path $bank 'target'; New-Item -ItemType Directory -Path $buildDir | Out-Null
  [IO.File]::WriteAllText((Join-Path $buildDir 'generated.jar'), 'build only')
  $builtProof = Copy-JiuwenVendorMock $report $carrier $dest
  Check ($builtProof.files -eq 1) 'Maven output must not be counted as vendor source'
  [IO.File]::WriteAllText((Join-Path $carrier 'VENDOR.md'), '| different revision |')
  MustReject { Copy-JiuwenVendorMock $report $carrier $dest } 'Vendor revision mismatch must reject'
  $tokens=$null; $errors=$null
  $ast = [Management.Automation.Language.Parser]::ParseFile((Join-Path $root 'scripts/observability/run-jiuwen-java-carrier-bank.ps1'), [ref]$tokens, [ref]$errors)
  Check ($errors.Count -eq 0) 'Runner must parse'
  $calls = @($ast.FindAll({param($node) $node -is [Management.Automation.Language.CommandAst] -and $node.GetCommandName() -eq 'Start-Logged' -and $node.Extent.Text.Contains("'mock-reranker'")}, $true))
  Check ($calls.Count -eq 1 -and $calls[0].CommandElements[3].Extent.Text -eq '$outDir') 'Mock working directory must be run-owned, not upstream'
  $fakeRepo = Join-Path $temp 'repo'
  $jarDir = Join-Path $fakeRepo 'tmp/test/owned/balance-agent-runtime/target'
  New-Item -ItemType Directory -Path $jarDir -Force | Out-Null
  Push-Location $fakeRepo
  try { $resolvedRepository = Resolve-JiuwenMavenRepository 'tmp/test/owned' }
  finally { Pop-Location }
  Check ([IO.Path]::IsPathRooted($resolvedRepository)) 'Maven repository must stay absolute after the child changes working directory'
  Check ($resolvedRepository -eq (Join-Path $fakeRepo 'tmp/test/owned')) 'Relative Maven repository must resolve against the caller working directory'
  MustReject { Resolve-JiuwenMavenRepository (Join-Path $temp 'missing-repository') } 'Missing Maven repository must reject'
  MustReject { Resolve-JiuwenMavenRepository $source } 'A file cannot be a Maven repository'
  $remoteTargets = Get-JiuwenBankRemoteEnvironment 400
  Check ($remoteTargets['BALANCE_AGENT_URL'] -eq 'http://127.0.0.1:18601') 'Offset entry must delegate to the same offset balance service'
  Check ($remoteTargets['CREDIT_AGENT_URL'] -eq 'http://127.0.0.1:18607' -and $remoteTargets['DEBIT_AGENT_URL'] -eq 'http://127.0.0.1:18606') 'Both native ambiguity candidates must share the selected port offset'
  Check ($remoteTargets.Count -eq 7) 'All discovered bank leaves must have explicit delegation targets'
  $builtJar = Join-Path $jarDir 'bank-balance-agent-runtime-0.1.2.jar'
  [IO.File]::WriteAllText($builtJar, 'pinned owned artifact')
  $row = @{file='tmp/test/owned/balance-agent-runtime/target/bank-balance-agent-runtime-0.1.2.jar'; bytes=(Get-Item $builtJar).Length; sha256=(Get-FileHash $builtJar).Hash}
  $buildProof = @{bankJars=@($row)}
  Check ((Get-JiuwenBankBuiltJar $fakeRepo $buildProof 'balance-agent-runtime' 'bank-balance-agent-runtime-0.1.2.jar') -eq $builtJar) 'Owned built artifact must resolve'
  [IO.File]::WriteAllText($builtJar, 'different artifact')
  MustReject { Get-JiuwenBankBuiltJar $fakeRepo $buildProof 'balance-agent-runtime' 'bank-balance-agent-runtime-0.1.2.jar' } 'Built artifact drift must reject'
  [IO.File]::WriteAllText($builtJar, 'pinned owned artifact')
  $buildProof.bankJars=@($row,$row)
  MustReject { Get-JiuwenBankBuiltJar $fakeRepo $buildProof 'balance-agent-runtime' 'bank-balance-agent-runtime-0.1.2.jar' } 'Ambiguous built artifact must reject'
  $buildProof.bankJars=@(@{file='../balance-agent-runtime/target/bank-balance-agent-runtime-0.1.2.jar'; bytes=1; sha256='a'*64})
  MustReject { Get-JiuwenBankBuiltJar $fakeRepo $buildProof 'balance-agent-runtime' 'bank-balance-agent-runtime-0.1.2.jar' } 'Built artifact outside owned tmp must reject'
  "PASS $passed artifact and runner contracts"
} finally {
  # Only this explicitly created, unique temp directory is removed.
  if ($temp.StartsWith([IO.Path]::GetTempPath(), [StringComparison]::OrdinalIgnoreCase) -and (Split-Path $temp -Leaf).StartsWith('jiuwen-artifacts-')) {
    Remove-Item -LiteralPath $temp -Recurse -Force
  }
}
