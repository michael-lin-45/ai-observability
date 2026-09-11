<#
.SYNOPSIS
  清理 spans 表中的历史噪声 trace（无业务 span 的 trace，如 @Scheduled/OTLP 导出自 trace）。
  按 MIN(start_time) 从最老开始删除指定百分比，业务 trace 一律保留。
.DESCRIPTION
  必须在观测后端（9090）停止后运行：H2 文件库被后端独占锁定，在线状态拒绝执行。
  噪声判定口径与 SpanRepository.findBusinessTraceIdsSince 的 12 个 LIKE 完全一致：
  trace 内不含任何业务 span（L0/L1/L2/llm/router/graph 命名）即为噪声。
  语法：.\cleanup-noise-traces.ps1 [-Percent 80] [-DbPath <path>]
  通过 org.h2.tools.Shell 直连文件库执行（临时表圈定目标 → 单事务 DELETE → 输出前后对照）。
  注意：删除后 MVStore 文件体积不会自动收缩（空闲页复用），如需回收磁盘须另做 SHUTDOWN DEFRAG。
.PARAMETER Percent
  删除噪声 trace 的百分比（按最老优先），默认 80。
.EXAMPLE
  .\cleanup-noise-traces.ps1 -Percent 80
#>
param(
  [ValidateRange(1, 100)][int]$Percent = 80
)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$backendDir = Join-Path $here '..\backend'
$dbFile = Join-Path $backendDir 'data\observability.mv.db'
if (-not (Test-Path $dbFile)) { Write-Error "未找到 H2 库文件：$dbFile" }
$dbPath = (Resolve-Path (Join-Path $backendDir 'data')).Path + '\observability'

# ── 前置检查：后端必须已停止（文件库独占锁） ──
$listening = Get-NetTCPConnection -LocalPort 9090 -State Listen -ErrorAction SilentlyContinue
if ($listening) {
  Write-Error "端口 9090 仍有监听：请先 stop-observability-stack.ps1 -Component backend 再执行清理（H2 文件库被后端独占锁定）。"
}

$h2Jar = Get-ChildItem "$env:USERPROFILE\.m2\repository\com\h2database\h2\*\h2-*.jar" |
  Where-Object { $_.Name -notmatch 'sources|javadoc' } |
  Sort-Object { [version]($_.Directory.Name) } -Descending | Select-Object -First 1
if (-not $h2Jar) { Write-Error "未在 ~/.m2 找到 h2 jar"; }

# 与 findBusinessTraceIdsSince 同口径的业务 span 判定
$biz = "operation_name LIKE 'L0%' OR operation_name LIKE 'L1%' OR operation_name LIKE 'L2%' " +
       "OR operation_name LIKE 'llm:%' OR operation_name LIKE '%-LLM:%' OR operation_name LIKE '%-llm:%' " +
       "OR operation_name LIKE '%DomainRouter%' OR operation_name LIKE '%ContextRouter%' " +
       "OR operation_name LIKE '%SubGraphRouter%' OR operation_name LIKE '%ChatService%' " +
       "OR operation_name LIKE 'agent.graph.%' OR operation_name LIKE 'agent.router%'"

$sql = @"
SELECT COUNT(*) AS rows_before, (SELECT COUNT(DISTINCT trace_id) FROM spans) AS traces_before FROM spans;
CREATE LOCAL TEMPORARY TABLE TMP_NOISE_IDS (trace_id VARCHAR(64) PRIMARY KEY) NOT PERSISTENT;
INSERT INTO TMP_NOISE_IDS
SELECT trace_id FROM (
  SELECT trace_id,
         ROW_NUMBER() OVER (ORDER BY ms) AS rn,
         COUNT(*) OVER () AS cnt
  FROM (
    SELECT trace_id, MIN(start_time) AS ms, SUM(CASE WHEN $biz THEN 1 ELSE 0 END) AS biz
    FROM spans GROUP BY trace_id
  ) g
  WHERE biz = 0
) x
WHERE rn <= FLOOR(cnt * ($Percent / 100.0));
DELETE FROM spans WHERE trace_id IN (SELECT trace_id FROM TMP_NOISE_IDS);
SELECT (SELECT COUNT(*) FROM spans) AS rows_after,
       (SELECT COUNT(DISTINCT trace_id) FROM spans) AS traces_after,
       (SELECT COUNT(*) FROM (SELECT trace_id FROM spans GROUP BY trace_id HAVING SUM(CASE WHEN $biz THEN 1 ELSE 0 END) > 0) t) AS biz_traces_after;
DROP TABLE TMP_NOISE_IDS;
"@

Write-Host "DB: $dbPath"
Write-Host "Percent: $Percent （按最老优先删除噪声 trace）`n"
# 注意：-password "" 会被 PowerShell 丢弃空参数导致 -sql 错位；省略 -password 即空密码
& java -cp $h2Jar.FullName org.h2.tools.Shell `
  -url "jdbc:h2:file:$dbPath;MODE=MySQL;DATABASE_TO_LOWER=TRUE" `
  -user sa `
  -sql $sql
if ($LASTEXITCODE -ne 0) { Write-Error "H2 Shell 执行失败（exit $LASTEXITCODE）" }
Write-Host "`n完成。请重启后端并核对 biz_traces_after 与清理前一致（本次清理前为 411）。" -ForegroundColor Green
