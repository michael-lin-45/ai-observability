# U18 用：独占持有初始化锁 N 毫秒，模拟「另一个初始化者长时间持锁」。
param(
    [Parameter(Mandatory = $true)][string]$LockPath,
    [Parameter(Mandatory = $true)][string]$StateFile,
    [int]$HoldMs = 7000
)
$ErrorActionPreference = 'Stop'
$stream = [System.IO.File]::Open($LockPath, [System.IO.FileMode]::OpenOrCreate, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
Set-Content -LiteralPath $StateFile -Value 'held' -Encoding ascii
try {
    Start-Sleep -Milliseconds $HoldMs
} finally {
    $stream.Dispose()
}
Set-Content -LiteralPath $StateFile -Value 'released' -Encoding ascii
