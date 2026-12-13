#Requires -Version 7.0
<#
.SYNOPSIS
    本机开发全栈安全停止（配套 scripts/dev/start-all.ps1）。

.DESCRIPTION
    安全边界：
      - 仅停止 tmp/dev-run/pids/ 中记录、且当前仍监听对应端口的进程；
      - 端口被其他非清单进程占用时一律跳过并提示，绝不 kill 未知进程；
      - 使用 taskkill /T 按进程树停止。

.PARAMETER List
    只列出各单元端口占用与归属状态，不停止任何进程。

.PARAMETER Only
    只处理指定单元，逗号分隔，例如 `-Only jiuwen,obs-ui`。

.EXAMPLE
    pwsh -File scripts/dev/stop-all.ps1 -List
    pwsh -File scripts/dev/stop-all.ps1 -Only ui-spring,ui-jiuwen
    pwsh -File scripts/dev/stop-all.ps1
#>
param(
    [switch]$List,
    [string]$Only = ''
)

$ErrorActionPreference = 'Stop'

$Root   = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$RunDir = if ($env:RUN_DIR) { $env:RUN_DIR } else { Join-Path $Root 'tmp\dev-run' }
$PidDir = Join-Path $RunDir 'pids'

$ObsPort      = if ($env:OBS_PORT)        { [int]$env:OBS_PORT }        else { 9090 }
$OtelPort     = if ($env:OTEL_HTTP_PORT)  { [int]$env:OTEL_HTTP_PORT }  else { 4318 }
$ObsUiPort    = if ($env:OBS_UI_PORT)     { [int]$env:OBS_UI_PORT }     else { 8765 }
$AppPort      = if ($env:APP_PORT)        { [int]$env:APP_PORT }        else { 8080 }
$RagPort      = if ($env:SHARED_RAG_PORT) { [int]$env:SHARED_RAG_PORT } else { 18085 }
$JiuwenPort   = if ($env:JIUWEN_PORT)     { [int]$env:JIUWEN_PORT }     else { 18090 }
$UiSpringPort = if ($env:UI_SPRING_PORT)  { [int]$env:UI_SPRING_PORT }  else { 5173 }
$UiJiuwenPort = if ($env:UI_JIUWEN_PORT)  { [int]$env:UI_JIUWEN_PORT }  else { 5187 }
# 与 start-all.ps1 的 prometheus 单元对齐（recording rules 求值器）。
$PromPort     = if ($env:PROM_PORT)       { [int]$env:PROM_PORT }       else { 9091 }

$Units = @('obs-backend','otelcol','prometheus','spring-ai','shared-rag','jiuwen','obs-ui','ui-spring','ui-jiuwen')
$PortOf = @{
    'obs-backend' = $ObsPort;  'otelcol'   = $OtelPort;  'spring-ai'  = $AppPort
    'shared-rag'  = $RagPort;  'jiuwen'    = $JiuwenPort
    'obs-ui'      = $ObsUiPort; 'ui-spring' = $UiSpringPort; 'ui-jiuwen' = $UiJiuwenPort
    'prometheus'  = $PromPort
}

function Get-ListeningPid([int]$Port) {
    $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $conn) { return $null }
    return [int]$conn.OwningProcess
}

function Read-RecordedPid([string]$Unit) {
    $pidFile = Join-Path $PidDir "$Unit.pid"
    if (-not (Test-Path $pidFile)) { return $null }
    $raw = (Get-Content -Path $pidFile -Raw -ErrorAction SilentlyContinue)
    if ($null -eq $raw) { return $null }
    $trimmed = $raw.Trim()
    $parsed = 0
    if ([int]::TryParse($trimmed, [ref]$parsed)) { return $parsed }
    return $null
}

$targets = if ($Only) { $Only.Split(',') | ForEach-Object { $_.Trim() } } else { $Units }

if ($List) {
    $fmt = '{0,-13} {1,-7} {2,-8} {3}'
    Write-Host ($fmt -f 'UNIT','PORT','PID','来源')
    foreach ($u in $targets) {
        if (-not $PortOf.ContainsKey($u)) { Write-Warning "未知单元：$u"; continue }
        $p    = $PortOf[$u]
        $live = Get-ListeningPid $p
        $rec  = Read-RecordedPid $u
        $src  = if ($null -eq $live) { '空闲' }
                elseif ($null -ne $rec -and $live -eq $rec) { '清单内（可停）' }
                else { "非清单进程（跳过；记录=$($rec ?? '无')）" }
        Write-Host ($fmt -f $u, $p, ($live ?? '-'), $src)
    }
    exit 0
}

Write-Host ("[{0}] 停止清单内服务：{1}" -f (Get-Date -Format 'HH:mm:ss'), ($targets -join ', '))
$stopped = @()
$skipped = @()

foreach ($u in $targets) {
    if (-not $PortOf.ContainsKey($u)) { Write-Warning "未知单元：$u"; continue }
    $p       = $PortOf[$u]
    $live    = Get-ListeningPid $p
    $rec     = Read-RecordedPid $u
    $pidFile = Join-Path $PidDir "$u.pid"

    if ($null -eq $live) {
        Write-Host ("[{0}] {1}: 端口 {2} 已空闲" -f (Get-Date -Format 'HH:mm:ss'), $u, $p)
        if (Test-Path $pidFile) { Remove-Item $pidFile -Force -ErrorAction SilentlyContinue }
        continue
    }
    if ($null -eq $rec -or $live -ne $rec) {
        Write-Host ("[{0}] {1}: 端口 {2} 的 PID {3} 不在本次清单（记录={4}），跳过不动" -f (Get-Date -Format 'HH:mm:ss'), $u, $p, $live, ($rec ?? '无'))
        $skipped += $u
        continue
    }

    & taskkill.exe /PID "$live" /T *> $null
    for ($i = 0; $i -lt 10; $i++) {
        Start-Sleep -Seconds 1
        if ($null -eq (Get-ListeningPid $p)) { break }
    }
    if ($null -ne (Get-ListeningPid $p)) {
        Write-Host ("[{0}] {1}: 优雅停止超时，强制终止 PID {2}" -f (Get-Date -Format 'HH:mm:ss'), $u, $live)
        & taskkill.exe /PID "$live" /T /F *> $null
        Start-Sleep -Seconds 1
    }
    if ($null -eq (Get-ListeningPid $p)) {
        Write-Host ("[{0}] {1}: 已停止（端口 {2} 释放）" -f (Get-Date -Format 'HH:mm:ss'), $u, $p)
        $stopped += $u
        if (Test-Path $pidFile) { Remove-Item $pidFile -Force -ErrorAction SilentlyContinue }
    } else {
        Write-Host ("[{0}] {1}: 仍占用端口 {2}，需人工确认" -f (Get-Date -Format 'HH:mm:ss'), $u, $p)
        $skipped += $u
    }
}

Write-Host ""
Write-Host ("[{0}] 已停：{1}" -f (Get-Date -Format 'HH:mm:ss'), $(if ($stopped.Count -gt 0) { $stopped -join ', ' } else { '无' }))
if ($skipped.Count -gt 0) {
    Write-Host ("[{0}] 跳过/未停：{1}（非本脚本记录PID或未释放）" -f (Get-Date -Format 'HH:mm:ss'), ($skipped -join ', '))
}
exit 0
