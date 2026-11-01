# 显式初始化 ingest token（设计 81 §3.3）
# 只在目标后端未运行时使用：已有监听或身份不明一律退出，不借缺文件重新生成一套。
#
# 用法：
#   pwsh -NoProfile -File scripts/observability/initialize-ingest-token.ps1 -BackendUri http://127.0.0.1:9090
#   pwsh -NoProfile -File scripts/observability/initialize-ingest-token.ps1 -CredentialMode Owned -OwnedRunRoot tmp/test/<runId>

[CmdletBinding()]
param(
    [string]$BackendUri,
    [ValidateSet('Shared', 'Owned')][string]$CredentialMode = 'Shared',
    [string]$OwnedRunRoot,
    [int]$LockTimeoutSeconds = 5
)

$ErrorActionPreference = 'Stop'

$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
. (Join-Path $PSScriptRoot 'Resolve-IngestToken.ps1')

function Fail([string]$Message) {
    Write-Host "[INGEST-INIT] $Message" -ForegroundColor Red
    exit 1
}

if ($CredentialMode -eq 'Shared') {
    if ([string]::IsNullOrWhiteSpace($BackendUri)) {
        Fail 'Shared 模式必须显式提供 -BackendUri'
    }
    try {
        $uri = [System.Uri]::new($BackendUri)
    } catch {
        Fail "BackendUri 不是合法 URI"
    }
    if ($uri.Scheme -notin @('http', 'https')) { Fail 'BackendUri 只允许 http/https' }
    if (-not $uri.IsLoopback) { Fail '本机 Demo 只允许回环地址' }
    if ($uri.UserInfo -or $uri.Query -or $uri.Fragment) { Fail 'BackendUri 不允许 userinfo/query/fragment' }

    # 只检查监听，不发送凭据
    $port = $uri.Port
    $listening = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue
    if ($listening) {
        Fail "目标端口 $port 已有监听（PID=$($listening[0].OwningProcess)）。请先确认实例身份；共享初始化只允许在后端未运行时执行。"
    }
}

if ($CredentialMode -eq 'Owned' -and [string]::IsNullOrWhiteSpace($OwnedRunRoot)) {
    Fail 'Owned 模式必须提供 -OwnedRunRoot'
}

try {
    $before = $null
    $path = Get-IngestTokenPath -RepoRoot $repoRoot -CredentialMode $CredentialMode -OwnedRunRoot $OwnedRunRoot
    if (Test-Path -LiteralPath $path) {
        $before = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
    }

    $token = $null
    $caught = $null
    try {
        $token = Initialize-IngestToken -RepoRoot $repoRoot -CredentialMode $CredentialMode -OwnedRunRoot $OwnedRunRoot -LockTimeoutSeconds $LockTimeoutSeconds
    } catch {
        $caught = $_
    }

    if ($null -ne $caught) {
        Fail "初始化失败：$($caught.Exception.Message)"
    }
    if ([string]::IsNullOrWhiteSpace($token)) {
        Fail '初始化返回空值（未接住返回值）'
    }

    $after = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
    # 结果行同时给 ASCII 标记：断言与机器解析只看它，避免控制台编码把中文写坏后误判
    if ($null -ne $before -and $before -eq $after) {
        Write-Host "[INGEST-INIT] result=reused len=$($token.Length) 复用已有权威文件（未改动）" -ForegroundColor Green
    } else {
        Write-Host "[INGEST-INIT] result=created len=$($token.Length) 已创建权威文件" -ForegroundColor Green
    }
    Write-Host "[INGEST-INIT] path=$path"
    exit 0
} catch {
    Fail "未预期错误：$($_.Exception.Message)"
}
