# P06 / EVT-10 补证离线自检：不连库、不起服务、不占端口。
# 覆盖：投递前 SQL 基线的命名/落盘/create-only/5 份上限/结构校验；
#       oracle 冻结回执的 create-only/漂移/读序/输出占用，以及 verdicts 结构校验。
# 全部夹具写在本次 direct- 目录内，不作为 EVT-10 证据。

param([string]$OutputRoot = '')

$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
. (Join-Path $repo 'test/observability/p06_evt10_capture.ps1')

$parent = if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
  Join-Path $repo 'tmp/test/p06-evt10'
} else {
  $OutputRoot
}
if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
$root = Join-Path $parent ('direct-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null

$started = Get-Date
$failed = $false
$cases = New-Object System.Collections.Generic.List[object]

function Add-Case {
  param([string]$Id, [bool]$Ok, [string]$Detail)
  $status = if ($Ok) { 'PASS' } else { 'FAIL' }
  if (-not $Ok) { $script:failed = $true }
  $script:cases.Add([pscustomobject]@{ id = $Id; status = $status; detail = $Detail }) | Out-Null
  Write-Output ("{0} {1} {2}" -f $status, $Id, $Detail)
}

function Write-Utf8NoBom {
  param([string]$Path, [string]$Text)
  New-Item -ItemType Directory -Path (Split-Path -Parent $Path) -Force | Out-Null
  [System.IO.File]::WriteAllText($Path, $Text, [System.Text.UTF8Encoding]::new($false))
}

$header = ((Get-P06PreSqlColumns) | ForEach-Object { '"' + $_ + '"' }) -join ','

function New-FixtureSnapshot {
  param(
    [Parameter(Mandatory)][string]$RunDir,
    [Parameter(Mandatory)][string]$RunId,
    [string]$Phase = 'pre-delivery',
    [switch]$BadHeader,
    [switch]$BadSha,
    [switch]$BadRoundId,
    [switch]$SkipJson
  )
  $paths = Get-P06PreSqlSnapshotPaths -RunDir $RunDir -RunId $RunId
  $h = if ($BadHeader) { '"SPAN_ID","TRACE_ID","OPERATION_NAME"' } else { $script:header }
  Write-Utf8NoBom -Path $paths.csv -Text ($h + "`r`n")
  if ($SkipJson) { return $paths }
  $sha = (Get-FileHash -Algorithm SHA256 -LiteralPath $paths.csv).Hash
  if ($BadSha) { $sha = ('0' * 64) }
  $meta = [ordered]@{
    roundId = $(if ($BadRoundId) { 'other-round' } else { $RunId })
    phase = $Phase
    capturedAt = (Get-Date).ToUniversalTime().ToString('o')
    sqlText = 'SELECT SPAN_ID, TRACE_ID, PARENT_SPAN_ID, OPERATION_NAME, SERVICE_NAME, ATTRIBUTES FROM spans'
    columns = @((Get-P06PreSqlColumns))
    csvSha256 = $sha
    rowCount = 0
    spanIds = @()
    traceIds = @()
  }
  Write-Utf8NoBom -Path $paths.json -Text (ConvertTo-Json -InputObject $meta -Depth 6)
  return $paths
}

try {
  # ---------- A. 投递前 SQL 基线 ----------
  $runA = Join-Path $root 'run-a'
  $pathsA = Get-P06PreSqlSnapshotPaths -RunDir $runA -RunId 'p06d-d1-fixture'
  $okName = (Split-Path $pathsA.csv -Leaf) -eq 'p06d-d1-fixture-pre-spans.csv' `
    -and (Split-Path $pathsA.json -Leaf) -eq 'p06d-d1-fixture-pre-spans.json' `
    -and (Split-Path $pathsA.directory -Leaf) -eq 'pre-sql'
  Add-Case -Id 'EVT10-PRESQL-01' -Ok $okName -Detail ("csv={0} json={1} dir={2}" -f (Split-Path $pathsA.csv -Leaf), (Split-Path $pathsA.json -Leaf), (Split-Path $pathsA.directory -Leaf))

  $null = New-FixtureSnapshot -RunDir $runA -RunId 'p06d-d1-fixture'
  $a2 = Assert-P06PreSqlSnapshot -RunDir $runA -RunId 'p06d-d1-fixture'
  Add-Case -Id 'EVT10-PRESQL-02' -Ok ($a2.Verdict -eq 'PASS') -Detail ("verdict={0} reason={1} detail={2}" -f $a2.Verdict, $a2.Reason, $a2.Detail)

  $runA3 = Join-Path $root 'run-a3'
  $null = New-FixtureSnapshot -RunDir $runA3 -RunId 'p06d-d1-fixture' -BadHeader
  $a3 = Assert-P06PreSqlSnapshot -RunDir $runA3 -RunId 'p06d-d1-fixture'
  Add-Case -Id 'EVT10-PRESQL-03' -Ok ($a3.Verdict -eq 'RED' -and $a3.Detail -like '*csv-header-mismatch*') -Detail ("verdict={0} detail={1}" -f $a3.Verdict, $a3.Detail)

  $runA4 = Join-Path $root 'run-a4'
  $null = New-FixtureSnapshot -RunDir $runA4 -RunId 'p06d-d1-fixture' -BadSha
  $a4 = Assert-P06PreSqlSnapshot -RunDir $runA4 -RunId 'p06d-d1-fixture'
  Add-Case -Id 'EVT10-PRESQL-04' -Ok ($a4.Verdict -eq 'RED' -and $a4.Detail -like '*csv-sha-mismatch*') -Detail ("verdict={0} detail={1}" -f $a4.Verdict, $a4.Detail)

  $runA5 = Join-Path $root 'run-a5'
  $null = New-FixtureSnapshot -RunDir $runA5 -RunId 'p06d-d1-fixture' -Phase 'post-delivery'
  $a5 = Assert-P06PreSqlSnapshot -RunDir $runA5 -RunId 'p06d-d1-fixture'
  Add-Case -Id 'EVT10-PRESQL-05' -Ok ($a5.Verdict -eq 'RED' -and $a5.Detail -like '*phase-not-pre-delivery*') -Detail ("verdict={0} detail={1}" -f $a5.Verdict, $a5.Detail)

  $runA6 = Join-Path $root 'run-a6'
  $null = New-FixtureSnapshot -RunDir $runA6 -RunId 'p06d-d1-fixture' -BadRoundId
  $a6 = Assert-P06PreSqlSnapshot -RunDir $runA6 -RunId 'p06d-d1-fixture'
  Add-Case -Id 'EVT10-PRESQL-06' -Ok ($a6.Verdict -eq 'RED' -and $a6.Detail -like '*roundId-mismatch*') -Detail ("verdict={0} detail={1}" -f $a6.Verdict, $a6.Detail)

  $runA7 = Join-Path $root 'run-a7'
  $null = New-FixtureSnapshot -RunDir $runA7 -RunId 'p06d-d1-fixture' -SkipJson
  $a7 = Assert-P06PreSqlSnapshot -RunDir $runA7 -RunId 'p06d-d1-fixture'
  Add-Case -Id 'EVT10-PRESQL-07' -Ok ($a7.Verdict -eq 'RED' -and $a7.Reason -eq 'snapshot-incomplete') -Detail ("verdict={0} reason={1} detail={2}" -f $a7.Verdict, $a7.Reason, $a7.Detail)

  # create-only：已存在同轮快照时必须在调用 java 之前拒绝
  $runA8 = Join-Path $root 'run-a8'
  $pathsA8 = Get-P06PreSqlSnapshotPaths -RunDir $runA8 -RunId 'p06d-d1-fixture'
  Write-Utf8NoBom -Path $pathsA8.csv -Text ($header + "`r`n")
  $threwA8 = ''
  try {
    $null = Write-P06PreSqlSnapshot -RunDir $runA8 -RunId 'p06d-d1-fixture' -ManifestPath (Join-Path $root 'manifest.json') -JavaExe 'C:/nonexistent/java.exe' -H2JarPath 'C:/nonexistent/h2.jar' -DbUrl 'jdbc:h2:file:C:/nonexistent/db'
  } catch { $threwA8 = "$_" }
  Add-Case -Id 'EVT10-PRESQL-08' -Ok ($threwA8 -like '*refusing to overwrite snapshot*') -Detail ("throw={0}" -f $threwA8)

  # 5 份上限：同一组根目录第 6 轮必须在导出前被拒绝
  $runA9 = Join-Path $root 'run-a9'
  $groupA9 = Join-Path $root 'group-a9'
  $indexA9 = [ordered]@{ maxRounds = 5; rounds = @('d1', 'd2', 'd3', 'd4', 'd5') }
  Write-Utf8NoBom -Path (Join-Path $groupA9 'pre-sql-index.json') -Text (ConvertTo-Json -InputObject $indexA9 -Depth 4)
  $threwA9 = ''
  try {
    $null = Write-P06PreSqlSnapshot -RunDir $runA9 -RunId 'd6' -ManifestPath (Join-Path $root 'manifest.json') -JavaExe 'C:/nonexistent/java.exe' -H2JarPath 'C:/nonexistent/h2.jar' -DbUrl 'jdbc:h2:file:C:/nonexistent/db' -GroupRoot $groupA9
  } catch { $threwA9 = "$_" }
  Add-Case -Id 'EVT10-PRESQL-09' -Ok ($threwA9 -like '*round cap reached*') -Detail ("throw={0}" -f $threwA9)

  # ---------- B. oracle verdicts ----------
  $specB = Join-Path $root 'spec-b.json'
  $manifestB = Join-Path $root 'manifest-b.json'
  $platformB = Join-Path $root 'platform-b.json'
  $sourceB = Join-Path $root 'source-b.json'
  Write-Utf8NoBom -Path $specB -Text (ConvertTo-Json -InputObject ([ordered]@{ schema_version = 2; trace_id = 'fixture'; unit = 'fixture'; phases = @(); expected_executions = @(); external_parent_ids = @() }) -Depth 6)
  Write-Utf8NoBom -Path $manifestB -Text (ConvertTo-Json -InputObject ([ordered]@{ releaseId = 'fixture-release'; frozenAt = (Get-Date).ToUniversalTime().ToString('o') }) -Depth 5)
  Write-Utf8NoBom -Path $platformB -Text '[]'
  Write-Utf8NoBom -Path $sourceB -Text '[]'

  $stubPath = Join-Path $root 'stub-oracle.py'
  $stubCode = @'
import hashlib, json, sys
args = dict(zip(sys.argv[1::2], sys.argv[2::2]))
inputs = {}
for name in ('spec', 'platform', 'source'):
    with open(args['--' + name], 'rb') as stream:
        inputs[name] = {'sha256': hashlib.sha256(stream.read()).hexdigest()}
result = {
    'scope': 'row_level_comparison_only',
    'verdict': 'ROW_COMPARISON_PASS',
    'inputs': inputs,
    'comparison': {
        'scope': 'row_level_comparison_only',
        'spans': 1,
        'services': ['fixture'],
        'instrumentation_scopes': ['openjiuwen.tracer.otel'],
        'phases': {'fixture': 1},
        'source_platform_delta': {'missing': 0, 'extra': 0, 'changed': 0},
    },
}
with open(args['--output'], 'x', encoding='utf-8') as stream:
    json.dump(result, stream, ensure_ascii=False, indent=2)
print('ROW_COMPARISON_PASS')
'@
  Write-Utf8NoBom -Path $stubPath -Text $stubCode
  $python = 'C:\Python312\python.exe'
  if (-not (Test-Path -LiteralPath $python)) { $python = (Get-Command python -ErrorAction Stop).Source }

  $receiptB = Join-Path $root 'freeze-b.json'
  $b1 = New-P06OracleFreezeReceipt -SpecPath $specB -ManifestPath $manifestB -ReceiptPath $receiptB
  $docB = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($receiptB))
  $okB1 = $b1.Verdict -eq 'PASS' -and [string]$docB.phase -eq 'frozen-before-platform-read' -and ([string]$docB.specSha256).Length -eq 64 -and ([string]$docB.manifestSha256).Length -eq 64
  Add-Case -Id 'EVT10-ORACLE-01' -Ok $okB1 -Detail ("verdict={0} phase={1} specSha={2} manifestSha={3}" -f $b1.Verdict, $docB.phase, ([string]$docB.specSha256).Substring(0, 8), ([string]$docB.manifestSha256).Substring(0, 8))

  $threwB2 = ''
  try { $null = New-P06OracleFreezeReceipt -SpecPath $specB -ManifestPath $manifestB -ReceiptPath $receiptB } catch { $threwB2 = "$_" }
  Add-Case -Id 'EVT10-ORACLE-02' -Ok ($threwB2 -like '*refusing to overwrite freeze receipt*') -Detail ("throw={0}" -f $threwB2)

  $outB3 = Join-Path $root 'verdicts-b3.json'
  $b3 = Invoke-P06Evt10Oracle -ReceiptPath $receiptB -PlatformPath $platformB -SourcePath $sourceB -OutputPath $outB3 -PythonExe $python -HarnessPath $stubPath
  $b3assert = Assert-P06OracleVerdicts -Path $outB3
  Add-Case -Id 'EVT10-ORACLE-03' -Ok ($b3.Verdict -eq 'PASS' -and $b3assert.Verdict -eq 'PASS' -and (Test-Path -LiteralPath $outB3)) -Detail ("verdict={0} exit={1} assert={2}/{3}" -f $b3.Verdict, $b3.ExitCode, $b3assert.Verdict, $b3assert.Detail)

  # 冻结后改动 spec：必须判 RED，且不得启动 harness 产生 verdicts
  $specB4 = Join-Path $root 'spec-b4.json'
  $manifestB4 = Join-Path $root 'manifest-b4.json'
  $platformB4 = Join-Path $root 'platform-b4.json'
  Write-Utf8NoBom -Path $specB4 -Text (ConvertTo-Json -InputObject ([ordered]@{ schema_version = 2; trace_id = 'fixture-4' }) -Depth 5)
  Write-Utf8NoBom -Path $manifestB4 -Text (ConvertTo-Json -InputObject ([ordered]@{ releaseId = 'fixture-release-4' }) -Depth 5)
  Write-Utf8NoBom -Path $platformB4 -Text '[]'
  $receiptB4 = Join-Path $root 'freeze-b4.json'
  $null = New-P06OracleFreezeReceipt -SpecPath $specB4 -ManifestPath $manifestB4 -ReceiptPath $receiptB4
  $specB4Raw = [System.IO.File]::ReadAllBytes($specB4)
  Write-Utf8NoBom -Path $specB4 -Text (([System.Text.Encoding]::UTF8.GetString($specB4Raw)) + ' ')
  $outB4 = Join-Path $root 'verdicts-b4.json'
  $b4 = Invoke-P06Evt10Oracle -ReceiptPath $receiptB4 -PlatformPath $platformB4 -SourcePath $sourceB -OutputPath $outB4 -PythonExe $python -HarnessPath $stubPath
  Add-Case -Id 'EVT10-ORACLE-04' -Ok ($b4.Verdict -eq 'RED' -and $b4.Detail -like '*spec-drift-after-freeze*' -and -not (Test-Path -LiteralPath $outB4)) -Detail ("verdict={0} reason={1} detail={2}" -f $b4.Verdict, $b4.Reason, $b4.Detail)

  # 平台结果早于冻结时刻：说明是在冻结之前读的，必须拒绝
  $platformB5 = Join-Path $root 'platform-b5.json'
  Write-Utf8NoBom -Path $platformB5 -Text '[]'
  $receiptB5 = Join-Path $root 'freeze-b5.json'
  $null = New-P06OracleFreezeReceipt -SpecPath $specB -ManifestPath $manifestB -ReceiptPath $receiptB5
  (Get-Item -LiteralPath $platformB5).LastWriteTimeUtc = (Get-Date).AddYears(-2)
  $outB5 = Join-Path $root 'verdicts-b5.json'
  $b5 = Invoke-P06Evt10Oracle -ReceiptPath $receiptB5 -PlatformPath $platformB5 -SourcePath $sourceB -OutputPath $outB5 -PythonExe $python -HarnessPath $stubPath
  Add-Case -Id 'EVT10-ORACLE-05' -Ok ($b5.Verdict -eq 'RED' -and $b5.Detail -like '*platform-read-before-freeze*') -Detail ("verdict={0} reason={1} detail={2}" -f $b5.Verdict, $b5.Reason, $b5.Detail)

  # 输出路径被占：拒绝覆盖既有 verdicts
  $outB6 = Join-Path $root 'verdicts-b6.json'
  Write-Utf8NoBom -Path $outB6 -Text '{"verdict":"ROW_COMPARISON_PASS"}'
  $b6 = Invoke-P06Evt10Oracle -ReceiptPath $receiptB -PlatformPath $platformB -SourcePath $sourceB -OutputPath $outB6 -PythonExe $python -HarnessPath $stubPath
  Add-Case -Id 'EVT10-ORACLE-06' -Ok ($b6.Verdict -eq 'RED' -and $b6.Detail -like '*output-exists*') -Detail ("verdict={0} detail={1}" -f $b6.Verdict, $b6.Detail)

  # verdicts 结构负控：空 spans 的 PASS 必须判红；REJECTED 必须带 failure_type
  $bad1 = Join-Path $root 'verdicts-b7-empty.json'
  Write-Utf8NoBom -Path $bad1 -Text (ConvertTo-Json -InputObject ([ordered]@{
      scope = 'row_level_comparison_only'; verdict = 'ROW_COMPARISON_PASS'
      inputs = [ordered]@{ spec = @{ sha256 = 'x' }; platform = @{ sha256 = 'y' }; source = @{ sha256 = 'z' } }
      comparison = [ordered]@{ scope = 'row_level_comparison_only'; spans = 0; source_platform_delta = [ordered]@{ missing = 0; extra = 0; changed = 0 } }
    }) -Depth 6)
  $bad2 = Join-Path $root 'verdicts-b7-rejected.json'
  Write-Utf8NoBom -Path $bad2 -Text (ConvertTo-Json -InputObject ([ordered]@{ scope = 'row_level_comparison_only'; verdict = 'REJECTED'; inputs = @{}; failure_type = 'OracleFailure'; reason = 'fixture rejected' }) -Depth 5)
  $bad3 = Join-Path $root 'verdicts-b7-unknown.json'
  Write-Utf8NoBom -Path $bad3 -Text (ConvertTo-Json -InputObject ([ordered]@{ scope = 'row_level_comparison_only'; verdict = 'PASS'; inputs = @{} }) -Depth 5)
  $v1 = Assert-P06OracleVerdicts -Path $bad1
  $v2 = Assert-P06OracleVerdicts -Path $bad2
  $v3 = Assert-P06OracleVerdicts -Path $bad3
  Add-Case -Id 'EVT10-ORACLE-07' -Ok ($v1.Verdict -eq 'RED' -and $v1.Detail -like '*comparison-spans-empty*' -and $v2.Verdict -eq 'PASS' -and $v3.Verdict -eq 'RED' -and $v3.Detail -like '*verdict-unknown*') -Detail ("empty={0}/{1} rejected={2}/{3} unknown={4}/{5}" -f $v1.Verdict, $v1.Detail, $v2.Verdict, $v2.Reason, $v3.Verdict, $v3.Detail)

} catch {
  $failed = $true
  Add-Case -Id 'HARNESS' -Ok $false -Detail "$_"
} finally {
  $elapsed = [math]::Round(((Get-Date) - $started).TotalSeconds, 3)
  $summary = [ordered]@{
    runDirectory = [string]$root
    mode = 'dry-run'
    startedNothing = $true
    touchedDatabase = $false
    elapsedSeconds = $elapsed
    failed = [bool]$failed
    cases = @($cases.ToArray())
  }
  Write-Utf8NoBom -Path (Join-Path $root 'dryrun-result.json') -Text (ConvertTo-Json -InputObject $summary -Depth 6)
  Write-Output ('TOTAL={0} FAIL={1}' -f $cases.Count, @($cases | Where-Object { $_.status -ne 'PASS' }).Count)
  Write-Output "RUN_DIRECTORY=$root"
}

if ($failed) { exit 1 }
exit 0
