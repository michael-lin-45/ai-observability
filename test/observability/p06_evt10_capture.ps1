# P06 / EVT-10 补证采集库：投递前 SQL 基线 + oracle verdicts。
# 本文件只定义函数，由 driver 或自检脚本点引入；此处不启停任何进程、不占端口。
# 判据来源：docs/plans/Jiuwen-Java高码16案连续执行总控-1020.md:260、下发提示词-1022.md:73。

function Get-P06PreSqlColumns {
  # 与 p06_c_round_driver.ps1 停栈后 persist 导出保持同一列集，便于投前/投后同列可比。
  @('SPAN_ID', 'TRACE_ID', 'PARENT_SPAN_ID', 'OPERATION_NAME', 'SERVICE_NAME', 'ATTRIBUTES')
}

function Get-P06PreSqlSnapshotPaths {
  param(
    [Parameter(Mandatory)][string]$RunDir,
    [Parameter(Mandatory)][string]$RunId
  )
  if ([string]::IsNullOrWhiteSpace($RunId)) { throw 'pre-sql: run id required' }
  $dir = Join-Path $RunDir 'pre-sql'
  [ordered]@{
    directory = $dir
    csv = (Join-Path $dir ($RunId + '-pre-spans.csv'))
    json = (Join-Path $dir ($RunId + '-pre-spans.json'))
  }
}

function Write-P06PreSqlSnapshot {
  param(
    [Parameter(Mandatory)][string]$RunDir,
    [Parameter(Mandatory)][string]$RunId,
    [Parameter(Mandatory)][string]$ManifestPath,
    [Parameter(Mandatory)][string]$JavaExe,
    [Parameter(Mandatory)][string]$H2JarPath,
    [Parameter(Mandatory)][string]$DbUrl,
    # 可选：同一组五轮共用的根目录，用于强制「每轮一份、最多 5 份」。
    [string]$GroupRoot = '',
    # 可选：批次隔离键（如 p06-evt10-evt10-1107d）。提供时 index 文件名带该键，
    # 使「5 份上限」只约束同一批次；不提供时沿用旧文件名 pre-sql-index.json。
    [string]$GroupKey = '',
    [int]$MaxRounds = 5
  )
  $paths = Get-P06PreSqlSnapshotPaths -RunDir $RunDir -RunId $RunId
  foreach ($p in @($paths.csv, $paths.json)) {
    if (Test-Path -LiteralPath $p) { throw ('pre-sql: refusing to overwrite snapshot: ' + $p) }
  }
  $indexPath = ''
  $known = @()
  if (-not [string]::IsNullOrWhiteSpace($GroupRoot)) {
    $indexName = 'pre-sql-index.json'
    if (-not [string]::IsNullOrWhiteSpace($GroupKey)) {
      $indexName = 'pre-sql-index-' + ($GroupKey -replace '[^A-Za-z0-9._-]', '_') + '.json'
    }
    $indexPath = Join-Path $GroupRoot $indexName
    if (Test-Path -LiteralPath $indexPath) {
      $index = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($indexPath))
      $known = @($index.rounds | ForEach-Object { [string]$_ })
    }
    if ($known -notcontains $RunId -and $known.Count -ge $MaxRounds) {
      throw ('pre-sql: round cap reached (' + $known.Count + '/' + $MaxRounds + '): ' + $RunId)
    }
  }

  New-Item -ItemType Directory -Path $paths.directory -Force | Out-Null
  $sql = "CALL CSVWRITE('" + ($paths.csv.Replace('\', '/')) + "', 'SELECT " +
    ((Get-P06PreSqlColumns) -join ', ') + " FROM spans', 'UTF-8')"
  & $JavaExe -cp $H2JarPath org.h2.tools.Shell -url $DbUrl -user sa -password '' -sql $sql | Out-Null
  $exportExit = $LASTEXITCODE
  if ($exportExit -ne 0 -or -not (Test-Path -LiteralPath $paths.csv)) {
    throw ('pre-sql: export failed exit=' + $exportExit)
  }

  $rows = @(Import-Csv -LiteralPath $paths.csv)
  $manifestSha = (Get-FileHash -Algorithm SHA256 -LiteralPath $ManifestPath).Hash
  $meta = [ordered]@{
    roundId = $RunId
    phase = 'pre-delivery'
    triggerGate = 'source-binding-pre-pass+schema-init'
    capturedAt = (Get-Date).ToUniversalTime().ToString('o')
    runDir = $RunDir
    manifestPath = $ManifestPath
    manifestSha256 = $manifestSha
    dbUrl = $DbUrl
    sqlText = $sql
    columns = @((Get-P06PreSqlColumns))
    csvPath = $paths.csv
    csvSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $paths.csv).Hash
    rowCount = $rows.Count
    spanIds = @($rows | ForEach-Object { [string]$_.SPAN_ID })
    traceIds = @($rows | ForEach-Object { [string]$_.TRACE_ID } | Sort-Object -Unique)
  }
  [System.IO.File]::WriteAllText($paths.json, (ConvertTo-Json -InputObject $meta -Depth 6), [System.Text.UTF8Encoding]::new($false))
  if ($indexPath) {
    $rounds = @($known + $RunId | Sort-Object -Unique)
    $indexDoc = [ordered]@{ maxRounds = $MaxRounds; rounds = $rounds }
    [System.IO.File]::WriteAllText($indexPath, (ConvertTo-Json -InputObject $indexDoc -Depth 4), [System.Text.UTF8Encoding]::new($false))
  }
  [ordered]@{
    Verdict = 'PASS'
    Reason = 'ok'
    Csv = $paths.csv
    Json = $paths.json
    RowCount = [int]$rows.Count
    CsvSha256 = $meta.csvSha256
  }
}

function Assert-P06PreSqlSnapshot {
  param(
    [Parameter(Mandatory)][string]$RunDir,
    [Parameter(Mandatory)][string]$RunId
  )
  $paths = Get-P06PreSqlSnapshotPaths -RunDir $RunDir -RunId $RunId
  $problems = New-Object System.Collections.Generic.List[string]
  if (-not (Test-Path -LiteralPath $paths.csv)) { $problems.Add('csv-missing') }
  if (-not (Test-Path -LiteralPath $paths.json)) { $problems.Add('json-missing') }
  if ($problems.Count -gt 0) {
    return [ordered]@{ Verdict = 'RED'; Reason = 'snapshot-incomplete'; Detail = (@($problems) -join ';') }
  }

  $meta = $null
  try { $meta = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($paths.json)) } catch { $problems.Add('json-invalid') }
  if ($meta) {
    foreach ($key in @('roundId', 'phase', 'capturedAt', 'sqlText', 'columns', 'csvSha256', 'rowCount', 'spanIds', 'traceIds')) {
      if (-not ($meta.PSObject.Properties.Name -contains $key)) { $problems.Add('meta-missing:' + $key) }
    }
    if ($meta.PSObject.Properties.Name -contains 'phase' -and [string]$meta.phase -ne 'pre-delivery') { $problems.Add('phase-not-pre-delivery') }
    if ($meta.PSObject.Properties.Name -contains 'roundId' -and [string]$meta.roundId -ne $RunId) { $problems.Add('roundId-mismatch') }
    if ($meta.PSObject.Properties.Name -contains 'csvSha256') {
      $actual = (Get-FileHash -Algorithm SHA256 -LiteralPath $paths.csv).Hash
      if ($actual -ne [string]$meta.csvSha256) { $problems.Add('csv-sha-mismatch') }
    }
    if ($meta.PSObject.Properties.Name -contains 'rowCount') {
      $rows = @(Import-Csv -LiteralPath $paths.csv)
      if ([int]$rows.Count -ne [int]$meta.rowCount) { $problems.Add('row-count-mismatch') }
    }
  }
  $firstLine = [string](Get-Content -LiteralPath $paths.csv -TotalCount 1)
  $headerCols = @($firstLine -split ',' | ForEach-Object { $_.Trim().Trim('"') })
  if (($headerCols -join ',') -ne ((Get-P06PreSqlColumns) -join ',')) { $problems.Add('csv-header-mismatch') }

  [ordered]@{
    Verdict = if ($problems.Count -eq 0) { 'PASS' } else { 'RED' }
    Reason = if ($problems.Count -eq 0) { 'ok' } else { 'pre-sql-structure' }
    Detail = (@($problems) -join ';')
  }
}

function New-P06OracleFreezeReceipt {
  param(
    [Parameter(Mandatory)][string]$SpecPath,
    [Parameter(Mandatory)][string]$ManifestPath,
    [Parameter(Mandatory)][string]$ReceiptPath
  )
  if (Test-Path -LiteralPath $ReceiptPath) { throw ('oracle: refusing to overwrite freeze receipt: ' + $ReceiptPath) }
  foreach ($p in @($SpecPath, $ManifestPath)) {
    if (-not (Test-Path -LiteralPath $p)) { throw ('oracle: freeze input missing: ' + $p) }
  }
  New-Item -ItemType Directory -Path (Split-Path -Parent $ReceiptPath) -Force | Out-Null
  $receipt = [ordered]@{
    phase = 'frozen-before-platform-read'
    frozenAt = (Get-Date).ToUniversalTime().ToString('o')
    specPath = $SpecPath
    specSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $SpecPath).Hash
    manifestPath = $ManifestPath
    manifestSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $ManifestPath).Hash
  }
  [System.IO.File]::WriteAllText($ReceiptPath, (ConvertTo-Json -InputObject $receipt -Depth 5), [System.Text.UTF8Encoding]::new($false))
  [ordered]@{ Verdict = 'PASS'; Reason = 'ok'; ReceiptPath = $ReceiptPath; SpecPath = $SpecPath; ManifestPath = $ManifestPath }
}

function Assert-P06OracleVerdicts {
  param([Parameter(Mandatory)][string]$Path)
  $problems = New-Object System.Collections.Generic.List[string]
  if (-not (Test-Path -LiteralPath $Path)) {
    return [ordered]@{ Verdict = 'RED'; Reason = 'verdicts-missing'; Detail = $Path }
  }
  $doc = $null
  try { $doc = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($Path)) } catch { $problems.Add('verdicts-invalid') }
  if ($doc) {
    foreach ($key in @('scope', 'verdict', 'inputs')) {
      if (-not ($doc.PSObject.Properties.Name -contains $key)) { $problems.Add('verdicts-missing-key:' + $key) }
    }
    $verdict = [string]$doc.verdict
    if ($verdict -notin @('ROW_COMPARISON_PASS', 'REJECTED')) { $problems.Add('verdict-unknown:' + $verdict) }
    if ($verdict -eq 'ROW_COMPARISON_PASS') {
      foreach ($name in @('spec', 'platform', 'source')) {
        if (-not ($doc.inputs.PSObject.Properties.Name -contains $name)) { $problems.Add('inputs-missing:' + $name) }
        elseif (-not ($doc.inputs.$name.PSObject.Properties.Name -contains 'sha256')) { $problems.Add('inputs-sha-missing:' + $name) }
      }
      if ([string]$doc.scope -ne 'row_level_comparison_only') { $problems.Add('scope-not-row-level') }
      if (-not ($doc.PSObject.Properties.Name -contains 'comparison')) { $problems.Add('comparison-missing') }
      else {
        if ($doc.comparison.PSObject.Properties.Name -contains 'spans' -and [int]$doc.comparison.spans -le 0) { $problems.Add('comparison-spans-empty') }
        $delta = $doc.comparison.source_platform_delta
        if ($delta) {
          foreach ($name in @('missing', 'extra', 'changed')) {
            if ([int]$delta.$name -ne 0) { $problems.Add('delta-nonzero:' + $name) }
          }
        } else { $problems.Add('delta-missing') }
      }
    } elseif ($verdict -eq 'REJECTED') {
      if (-not ($doc.PSObject.Properties.Name -contains 'failure_type')) { $problems.Add('rejected-without-failure-type') }
    }
  }
  [ordered]@{
    Verdict = if ($problems.Count -eq 0) { 'PASS' } else { 'RED' }
    Reason = if ($problems.Count -eq 0) { 'ok' } else { 'verdicts-structure' }
    Detail = (@($problems) -join ';')
  }
}

function Invoke-P06Evt10Oracle {
  param(
    [Parameter(Mandatory)][string]$ReceiptPath,
    [Parameter(Mandatory)][string]$PlatformPath,
    [Parameter(Mandatory)][string]$SourcePath,
    [Parameter(Mandatory)][string]$OutputPath,
    [Parameter(Mandatory)][string]$PythonExe,
    [Parameter(Mandatory)][string]$HarnessPath
  )
  $problems = New-Object System.Collections.Generic.List[string]
  if (-not (Test-Path -LiteralPath $ReceiptPath)) {
    return [ordered]@{ Verdict = 'RED'; Reason = 'freeze-receipt-missing'; Detail = $ReceiptPath; Output = '' }
  }
  $receipt = ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($ReceiptPath))
  if (-not (Test-Path -LiteralPath ([string]$receipt.specPath))) { $problems.Add('spec-missing') }
  elseif ((Get-FileHash -Algorithm SHA256 -LiteralPath ([string]$receipt.specPath)).Hash -ne [string]$receipt.specSha256) { $problems.Add('spec-drift-after-freeze') }
  if (-not (Test-Path -LiteralPath ([string]$receipt.manifestPath))) { $problems.Add('manifest-missing') }
  elseif ((Get-FileHash -Algorithm SHA256 -LiteralPath ([string]$receipt.manifestPath)).Hash -ne [string]$receipt.manifestSha256) { $problems.Add('manifest-drift-after-freeze') }
  if (-not (Test-Path -LiteralPath $PlatformPath)) { $problems.Add('platform-missing') }
  else {
    $frozenAt = [datetime]::Parse([string]$receipt.frozenAt, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::RoundtripKind).ToUniversalTime()
    if ((Get-Item -LiteralPath $PlatformPath).LastWriteTimeUtc -lt $frozenAt) { $problems.Add('platform-read-before-freeze') }
  }
  if (-not (Test-Path -LiteralPath $SourcePath)) { $problems.Add('source-missing') }
  if (-not (Test-Path -LiteralPath $HarnessPath)) { $problems.Add('harness-missing') }
  if (Test-Path -LiteralPath $OutputPath) { $problems.Add('output-exists') }
  if ($problems.Count -gt 0) {
    return [ordered]@{ Verdict = 'RED'; Reason = 'oracle-precondition'; Detail = (@($problems) -join ';'); Output = '' }
  }

  $stdout = (& $PythonExe $HarnessPath --spec ([string]$receipt.specPath) --platform $PlatformPath --source $SourcePath --output $OutputPath 2>&1 | Out-String)
  $exitCode = $LASTEXITCODE
  $verdicts = Assert-P06OracleVerdicts -Path $OutputPath
  $ok = $exitCode -eq 0 -and $verdicts.Verdict -eq 'PASS'
  [ordered]@{
    Verdict = if ($ok) { 'PASS' } else { 'RED' }
    Reason = if ($ok) { 'ok' } elseif ($exitCode -ne 0) { 'harness-exit-nonzero' } else { [string]$verdicts.Reason }
    Detail = (@($verdicts.Detail) + 'exit=' + $exitCode) -join ';'
    ExitCode = [int]$exitCode
    Output = $OutputPath
    Stdout = $stdout.Trim()
  }
}
