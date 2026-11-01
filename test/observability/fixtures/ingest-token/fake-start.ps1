# 假 start：只记录调用与收到的关键环境/参数（记录长度与 hash，不记录正文）。
param(
    [string]$Profile = 'prom',
    [string]$Component = 'all',
    [int]$ExitCode = 0
)
$ErrorActionPreference = 'Stop'
$dir = $env:INGEST_TEST_RECORD_DIR
if ([string]::IsNullOrWhiteSpace($dir)) { Write-Error 'INGEST_TEST_RECORD_DIR 未设置'; exit 9 }
if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }

function Get-Fingerprint([string]$Value) {
    if ([string]::IsNullOrEmpty($Value)) { return $null }
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($Value)
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { $h = ([System.BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').ToLowerInvariant() } finally { $sha.Dispose() }
    return [pscustomobject]@{ len = $Value.Length; sha256 = $h }
}

$record = [pscustomobject]@{
    call      = 'start'
    component = $Component
    profile   = $Profile
    at        = (Get-Date).ToString('o')
    pid       = $PID
    env       = [pscustomobject]@{
        OBS_INGEST_TOKEN                          = Get-Fingerprint $env:OBS_INGEST_TOKEN
        OBS_E2E_INGEST_TOKEN                      = Get-Fingerprint $env:OBS_E2E_INGEST_TOKEN
        BANK_OBS_INGEST_TOKEN                     = Get-Fingerprint $env:BANK_OBS_INGEST_TOKEN
        OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN = Get-Fingerprint $env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN
    }
}
Add-Content -LiteralPath (Join-Path $dir 'calls.jsonl') -Value ($record | ConvertTo-Json -Compress -Depth 5) -Encoding utf8
Add-Content -LiteralPath (Join-Path $dir 'start.count') -Value '1' -Encoding ascii
exit $ExitCode
