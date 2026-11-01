# U16 用：真实子进程初始化（含屏障等待与竞争延迟）。
# 只写 stdout 的长度与返回值指纹，不打印令牌正文。
param(
    [Parameter(Mandatory = $true)][string]$RepoRoot,
    [Parameter(Mandatory = $true)][string]$BarrierFile,
    [int]$PreDelayMs = 0,
    [Parameter(Mandatory = $true)][string]$ResultFile,
    [int]$LockTimeoutSeconds = 10
)

$ErrorActionPreference = 'Stop'
. (Join-Path $RepoRoot 'scripts/observability/Resolve-IngestToken.ps1')

# 屏障：轮询直到外部创建屏障文件（两个子进程同时起跑）
$deadline = (Get-Date).AddSeconds(30)
while (-not (Test-Path -LiteralPath $BarrierFile)) {
    if ((Get-Date) -gt $deadline) { Write-Output 'BARRIER_TIMEOUT'; exit 3 }
    Start-Sleep -Milliseconds 20
}
if ($PreDelayMs -gt 0) { Start-Sleep -Milliseconds $PreDelayMs }

$result = [pscustomobject]@{ ok = $false; len = 0; sha256 = $null; code = $null; elapsedMs = 0 }
$sw = [System.Diagnostics.Stopwatch]::StartNew()
try {
    $token = Initialize-IngestToken -RepoRoot $RepoRoot -LockTimeoutSeconds $LockTimeoutSeconds
    $sw.Stop()
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($token)
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { $h = ([System.BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').ToLowerInvariant() } finally { $sha.Dispose() }
    $result = [pscustomobject]@{ ok = $true; len = $token.Length; sha256 = $h; code = $null; elapsedMs = [int]$sw.ElapsedMilliseconds }
} catch {
    $sw.Stop()
    $result = [pscustomobject]@{ ok = $false; len = 0; sha256 = $null; code = $_.Exception.Message; elapsedMs = [int]$sw.ElapsedMilliseconds }
}
($result | ConvertTo-Json -Compress) | Set-Content -LiteralPath $ResultFile -Encoding utf8
Write-Output "CHILD_DONE ok=$($result.ok) code=$($result.code) elapsedMs=$($result.elapsedMs)"
exit 0
