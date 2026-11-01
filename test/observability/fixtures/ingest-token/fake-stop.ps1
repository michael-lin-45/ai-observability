# 假 stop：只记录调用，绝不触碰真实服务。
# 记录写入 $env:INGEST_TEST_RECORD_DIR（不存在则失败，避免误记录到仓库里）。
param(
    [string]$Component = 'all',
    [int]$ExitCode = 0
)
$ErrorActionPreference = 'Stop'
$dir = $env:INGEST_TEST_RECORD_DIR
if ([string]::IsNullOrWhiteSpace($dir)) { Write-Error 'INGEST_TEST_RECORD_DIR 未设置'; exit 9 }
if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
$line = [pscustomobject]@{ call = 'stop'; component = $Component; at = (Get-Date).ToString('o'); pid = $PID }
Add-Content -LiteralPath (Join-Path $dir 'calls.jsonl') -Value ($line | ConvertTo-Json -Compress) -Encoding utf8
Add-Content -LiteralPath (Join-Path $dir 'stop.count') -Value '1' -Encoding ascii
exit $ExitCode
