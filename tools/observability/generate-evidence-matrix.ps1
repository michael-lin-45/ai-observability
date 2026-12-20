[CmdletBinding()]
param(
    [string]$ApiBaseUrl = 'http://127.0.0.1:9090',
    [switch]$SkipLive,
    [string]$OutputDir = ''
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$scriptRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoRoot = Split-Path -Parent (Split-Path -Parent $scriptRoot)
$tsvPath = Join-Path $scriptRoot 'metric-implementation-evidence.tsv'
$catalogPath = Join-Path $repoRoot 'observability\backend\src\main\resources\observability\metric-catalog-v1.yaml'
if ([string]::IsNullOrWhiteSpace($OutputDir)) {
    $OutputDir = Join-Path $repoRoot 'docs\tests\observability'
}

function Assert-Contract {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) { throw $Message }
}

# ── 目录 YAML（只提取矩阵需要的字段，避免引入 YAML 模块依赖）──
$catalogText = Get-Content -LiteralPath $catalogPath -Raw
$catalogVersion = [regex]::Match($catalogText, '(?m)^catalog_version:\s*"([^"]+)"').Groups[1].Value
$sourceSha = [regex]::Match($catalogText, '(?m)^source_sha256:\s*"([^"]+)"').Groups[1].Value
$metricCountMatch = [regex]::Match($catalogText, '(?m)^metric_count:\s*(\d+)\s*$')
Assert-Contract ($catalogVersion -ne '') 'Catalog is missing catalog_version.'
Assert-Contract ($sourceSha -ne '') 'Catalog is missing source_sha256.'
Assert-Contract $metricCountMatch.Success 'Catalog is missing metric_count.'
$expectedMetricCount = [int]$metricCountMatch.Groups[1].Value

$catalog = @{}
$blockPattern = [regex]::new('(?ms)^  - id: "([A-Z]{3}-\d{3})"\r?\n(.*?)(?=^  - id: "|\z)')
foreach ($match in $blockPattern.Matches($catalogText)) {
    $body = $match.Groups[2].Value
    $catalog[$match.Groups[1].Value] = @{
        DisplayName = [regex]::Match($body, '(?m)^    display_name:\s*"(.*)"\s*$').Groups[1].Value
        Status = [regex]::Match($body, '(?m)^    status:\s*"(.*)"\s*$').Groups[1].Value
        DataPlane = [regex]::Match($body, '(?m)^    data_plane:\s*"(.*)"\s*$').Groups[1].Value
    }
}
Assert-Contract ($catalog.Count -eq $expectedMetricCount) `
    "Catalog must contain $expectedMetricCount metrics; found $($catalog.Count)."

# ── 证据清单 TSV（行数必须与目录声明一致，状态唯一事实源）──
$evidence = @(Import-Csv -LiteralPath $tsvPath -Delimiter "`t")
Assert-Contract ($evidence.Count -eq $expectedMetricCount) `
    "Evidence TSV must contain $expectedMetricCount rows; found $($evidence.Count)."

# ── live 1h 数据状态（可选，默认要求 backend 在线）──
$liveStatus = @{}
$generatedAt = Get-Date
if (-not $SkipLive) {
    $ids = @($evidence | ForEach-Object { $_.metric_id })
    $to = [DateTimeOffset]::UtcNow
    $request = @{
        metricIds = $ids
        from = $to.AddHours(-1).ToString('o')
        to = $to.ToString('o')
        step = '5m'
    } | ConvertTo-Json -Depth 4
    $batch = Invoke-RestMethod `
        -Method Post `
        -Uri "$($ApiBaseUrl.TrimEnd('/'))/api/v1/metrics/query/batch" `
        -ContentType 'application/json' `
        -Body $request `
        -TimeoutSec 60
    Assert-Contract ($batch.code -eq 0) 'Live batch query returned a nonzero code.'
    foreach ($property in $batch.data.PSObject.Properties) {
        $liveStatus[$property.Name] = $property.Value.status
    }
    Assert-Contract ($liveStatus.Count -eq $expectedMetricCount) `
        "Live batch query must return $expectedMetricCount results; found $($liveStatus.Count)."
}

# ── 合并行：目录状态与证据状态必须一致，live 状态单独成列 ──
$rows = foreach ($entry in $evidence) {
    $metric = $catalog[$entry.metric_id]
    Assert-Contract ($null -ne $metric) "Metric $($entry.metric_id) is missing from the catalog."
    Assert-Contract ($metric.Status -eq $entry.implementation_status) `
        "Status mismatch for $($entry.metric_id): catalog=$($metric.Status) evidence=$($entry.implementation_status)."
    [pscustomobject]@{
        Id = $entry.metric_id
        Name = $metric.DisplayName
        Status = $entry.implementation_status
        EvidenceType = $entry.evidence_type
        DataPlane = $metric.DataPlane
        Producer = $entry.producer_ref
        Query = $entry.query_ref
        SourceSignal = $entry.source_signal
        Tests = $entry.test_ref
        Dependency = $entry.dependency_owner
        MissingContract = $entry.missing_contract
        Live1h = if ($SkipLive) { 'NOT_RUN' } else { $liveStatus[$entry.metric_id] }
    }
}

$counts = $rows | Group-Object Status | Sort-Object Name
$liveCounts = $rows | Group-Object Live1h | Sort-Object Name

# ── CSV ──
$csvPath = Join-Path $OutputDir 'AI业务可观测0830V10指标实现证据矩阵-20260902.csv'
$rows |
    Select-Object Id, Name, Status, EvidenceType, DataPlane, Producer, Query, SourceSignal, Tests, Dependency, MissingContract, Live1h |
    Export-Csv -LiteralPath $csvPath -NoTypeInformation -Encoding utf8BOM

# ── Markdown ──
function Format-Cell {
    param([string]$Value)
    if ([string]::IsNullOrWhiteSpace($Value)) { return '—' }
    return $Value -replace '\|', '\|'
}

$md = [System.Text.StringBuilder]::new()
[void]$md.AppendLine('# AI 业务可观测 0830V10 指标实现证据矩阵')
[void]$md.AppendLine()
[void]$md.AppendLine('- 生成时间：' + $generatedAt.ToString('yyyy-MM-dd HH:mm:ss') + '（北京时间）')
[void]$md.AppendLine('- 数据来源：`tools/observability/metric-implementation-evidence.tsv`（' + $expectedMetricCount + ' 行实现证据清单，状态唯一事实源）、运行时目录 `' + $catalogPath.Substring($repoRoot.Length + 1) + '`（catalog ' + $catalogVersion + '，source SHA-256 ' + $sourceSha + '）' + $(if ($SkipLive) { '；live 状态未采集（-SkipLive）' } else { '、live 批量查询 ' + $ApiBaseUrl + '（1h 窗口）' }))
[void]$md.AppendLine('- 生成方式：`tools/observability/generate-evidence-matrix.ps1`；目录状态与证据清单状态逐项一致性校验通过（不一致即失败）')
[void]$md.AppendLine('- 列说明：「目录状态」为冻结的实现状态；「live 1h 状态」为重启后 1h 窗口的数据状态，AVAILABLE 指标显示 NO_DATA 表示窗口内无生产者活动（真实 QWEN/三端 E2E 未跑），不是缺陷；「缺失合同」直接取自证据清单')
[void]$md.AppendLine()
[void]$md.AppendLine('## 1. 状态分布')
[void]$md.AppendLine()
[void]$md.AppendLine('| 状态 | 数量 |')
[void]$md.AppendLine('|---|---:|')
foreach ($group in $counts) {
    [void]$md.AppendLine('| ' + $group.Name + ' | ' + $group.Count + ' |')
}
[void]$md.AppendLine('| 合计 | ' + $rows.Count + ' |')
[void]$md.AppendLine()
if (-not $SkipLive) {
    [void]$md.AppendLine('live 1h 数据状态分布：' + (($liveCounts | ForEach-Object { '{0}={1}' -f $_.Name, $_.Count }) -join '、') + '。')
    [void]$md.AppendLine()
}
[void]$md.AppendLine('## 2. 三套分布对照（REP-006）')
[void]$md.AppendLine()
[void]$md.AppendLine('| 分布 | 时间 | 含义 |')
[void]$md.AppendLine('|---|---|---|')
[void]$md.AppendLine('| 历史快照 | 2026-09-01 | 旧目录（2026-08-25.1，84 项演进版）运行时 1h/6h/24h 批量结果：NO_DATA 60、NOT_IMPLEMENTED 2、WAITING_EVALUATION 22、WAITING_EXTERNAL 11，含已证实的误分类 |')
[void]$md.AppendLine('| 冻结分布 | 2026-09-02 | 95 行证据清单驱动的目录状态：AVAILABLE 22、WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14（本矩阵唯一事实源） |')
[void]$md.AppendLine('| live 复核 | 2026-09-02 19:45 起 | 以冻结目录重启 backend 后的运行态：目录 API 与 1h/6h/24h 批量分布均与冻结值一致，无 NOT_IMPLEMENTED |')
[void]$md.AppendLine()
[void]$md.AppendLine('## 3. ' + $expectedMetricCount + ' 行明细')
[void]$md.AppendLine()
[void]$md.AppendLine('| ID | 指标 | 目录状态 | 数据平面 | 生产者/投影路径 | 查询链路 | source 信号 | 测试证据 | 外部依赖 | 缺失合同 | live 1h 状态 |')
[void]$md.AppendLine('|---|---|---|---|---|---|---|---|---|---|---|')
foreach ($row in $rows) {
    $cells = @(
        (Format-Cell $row.Id),
        (Format-Cell $row.Name),
        (Format-Cell $row.Status),
        (Format-Cell $row.DataPlane),
        (Format-Cell $row.Producer),
        (Format-Cell $row.Query),
        (Format-Cell $row.SourceSignal),
        (Format-Cell $row.Tests),
        (Format-Cell $row.Dependency),
        (Format-Cell $row.MissingContract),
        (Format-Cell $row.Live1h)
    )
    [void]$md.AppendLine('| ' + ($cells -join ' | ') + ' |')
}

$mdPath = Join-Path $OutputDir 'AI业务可观测0830V10指标实现证据矩阵-20260902.md'
[System.IO.File]::WriteAllText($mdPath, $md.ToString(), [System.Text.UTF8Encoding]::new($false))

Write-Output ('EVIDENCE_MATRIX_OK rows={0} csv={1} md={2}' -f $rows.Count, $csvPath, $mdPath)
