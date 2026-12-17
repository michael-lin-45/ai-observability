# 共享摄入令牌：公共读取、值校验、只读快照与并发初始化。
# 设计依据：docs/specs/observability/design/81-共享摄入令牌统一与启动前校验-开发详细设计-1022.md §3
#
# 安全约定：
#   * 本模块任何函数都不得输出令牌正文；错误信息只含错误码与安全路径/来源。
#   * 令牌只经环境变量注入子进程，不进命令行、不进日志、不序列化。
#   * 共享路径固定为 <RepoRoot>/observability/backend/data/obs-ingest-token.txt；
#     Owned 固定为 <OwnedRunRoot>/credentials/ingest-token.txt，且必须位于 tmp/test/ 下。

$ErrorActionPreference = 'Stop'

$script:IngestTokenMaxBytes = 4096
$script:IngestTokenMinLen = 32
$script:IngestTokenMaxLen = 512

function New-IngestTokenError {
    param([string]$Code, [string]$SafePath)
    $msg = "$Code"
    if ($SafePath) { $msg = "$Code ($SafePath)" }
    return [System.InvalidOperationException]::new($msg)
}

function Test-IngestReparsePoint {
    <#
    单点检查：目录/文件是否为重解析点（junction/symlink）。不存在返回 $false。
    用 -Force 读取属性，避免隐藏项被跳过。
    #>
    param([Parameter(Mandatory = $true)][string]$Path, [switch]$IsFile)
    $exists = if ($IsFile) { [System.IO.File]::Exists($Path) } else { [System.IO.Directory]::Exists($Path) }
    if (-not $exists) { return $false }
    try {
        $item = Get-Item -LiteralPath $Path -Force -ErrorAction Stop
        if ($null -eq $item) { return $false }
        if (($item.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -ne 0) { return $true }
        return $false
    } catch [System.IO.FileNotFoundException] {
        return $false
    } catch [System.IO.DirectoryNotFoundException] {
        return $false
    }
}

function Test-IngestHardLinkAlias {
    # 硬链接是「同一份内容的另一个名字」：没有 reparse 属性，必须单独识别，否则共享凭据可被 Owned 别名读取。
    param([Parameter(Mandatory = $true)][string]$Path)
    if (-not [System.IO.File]::Exists($Path)) { return $false }
    try {
        $item = Get-Item -LiteralPath $Path -Force -ErrorAction Stop
        return ($item.LinkType -eq 'HardLink')
    } catch {
        return $false
    }
}

function Assert-IngestNoReparseChain {
    <#
    从 Path 自身逐级向上检查到 StopAt（含），任一「已存在」层级是重解析点即拒绝。
    目录尚不存在时，仍检查其所有已存在祖先——这正是「祖先 junction + 子目录未创建」的逃逸路径。
    #>
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][string]$StopAt,
        [string]$Why = 'path'
    )
    $full = [System.IO.Path]::GetFullPath($Path).TrimEnd('\', '/')
    $stop = [System.IO.Path]::GetFullPath($StopAt).TrimEnd('\', '/')
    $cur = $full
    while ($true) {
        if (Test-IngestReparsePoint -Path $cur) {
            throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' "$Why 不得经过 reparse point")
        }
        if ([string]::Equals($cur, $stop, [System.StringComparison]::OrdinalIgnoreCase)) { break }
        $parent = [System.IO.Path]::GetDirectoryName($cur)
        if ([string]::IsNullOrEmpty($parent) -or [string]::Equals($parent, $cur, [System.StringComparison]::OrdinalIgnoreCase)) { break }
        # 已越过 StopAt（不在其下）时停止，避免沿盘符一路扫上去
        $sep = [System.IO.Path]::DirectorySeparatorChar
        if (-not ($cur.StartsWith($stop + $sep, [System.StringComparison]::OrdinalIgnoreCase) -or
                  [string]::Equals($cur, $stop, [System.StringComparison]::OrdinalIgnoreCase))) { break }
        $cur = $parent
    }
}

function Get-IngestTokenPath {
    param(
        [Parameter(Mandatory = $true)][string]$RepoRoot,
        [ValidateSet('Shared', 'Owned')][string]$CredentialMode = 'Shared',
        [string]$OwnedRunRoot
    )
    $repoFull = [System.IO.Path]::GetFullPath($RepoRoot).TrimEnd('\', '/')
    if ($CredentialMode -eq 'Owned') {
        if ([string]::IsNullOrWhiteSpace($OwnedRunRoot)) {
            throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' 'Owned 模式必须提供 OwnedRunRoot')
        }
        $full = [System.IO.Path]::GetFullPath($OwnedRunRoot).TrimEnd('\', '/')
        $tmpRoot = [System.IO.Path]::GetFullPath((Join-Path $repoFull 'tmp\test')).TrimEnd('\', '/')

        # 必须是 tmp/test 本身或其子目录：不能是 tmp/test-adjacent 这类前缀相同但无关的目录
        $sep = [System.IO.Path]::DirectorySeparatorChar
        $inTmp = [string]::Equals($full, $tmpRoot, [System.StringComparison]::OrdinalIgnoreCase) -or
                 $full.StartsWith($tmpRoot + $sep, [System.StringComparison]::OrdinalIgnoreCase)
        if (-not $inTmp) {
            throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' 'OwnedRunRoot 必须是 tmp/test 或其子目录')
        }
        if ($full -eq $tmpRoot) {
            throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' 'OwnedRunRoot 不能直接等于 tmp/test')
        }

        # 运行根本身及其所有已存在祖先（含 tmp/test 之上到仓库根）都不得是重解析点；
        # 目录不存在时同样检查已存在的祖先。
        Assert-IngestNoReparseChain -Path $full -StopAt $repoFull -Why 'OwnedRunRoot'

        $credDir = Join-Path $full 'credentials'
        Assert-IngestNoReparseChain -Path $credDir -StopAt $repoFull -Why 'Owned credentials 目录'

        $credPath = Join-Path $credDir 'ingest-token.txt'
        if (Test-IngestReparsePoint -Path $credPath -IsFile) {
            throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' 'Owned 令牌文件不得是重解析点')
        }
        if (Test-IngestHardLinkAlias -Path $credPath) {
            throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' 'Owned 令牌文件不得是共享凭据的硬链接别名')
        }
        return $credPath
    }

    $backend = 'observability/backend'
    if (-not (Test-Path -LiteralPath (Join-Path $repoFull $backend) -PathType Container) -and
        (Test-Path -LiteralPath (Join-Path $repoFull 'backend/pom.xml') -PathType Leaf)) {
        $backend = 'backend'
    }
    $sharedPath = Join-Path $repoFull "$backend/data/obs-ingest-token.txt"
    # Shared 也拒绝被换成链接：来源必须就是仓库内那一份文件实体。
    Assert-IngestNoReparseChain -Path (Split-Path -Parent $sharedPath) -StopAt $repoFull -Why 'Shared 数据目录'
    if (Test-IngestReparsePoint -Path $sharedPath -IsFile) {
        throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' 'Shared 令牌文件不得是重解析点')
    }
    if (Test-IngestHardLinkAlias -Path $sharedPath) {
        throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' 'Shared 令牌文件不得是硬链接别名')
    }
    return $sharedPath
}

function Assert-IngestTokenValue {
    <#
    归一化并校验令牌值。Source 只用于错误分类，不输出令牌值。
    规则（§3.1）：长度 32~512、全部可见 ASCII、不含内部空白/CR/LF/NUL/控制字符。
    不校验前缀、十六进制或固定长度。
    #>
    param(
        [Parameter(Mandatory = $true)][AllowEmptyString()][string]$Value,
        [string]$Source = 'unknown'
    )

    if ($null -eq $Value) { throw (New-IngestTokenError 'INGEST_TOKEN_EMPTY' $Source) }

    $v = $Value.Trim()
    if ($v.Length -eq 0) { throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' $Source) }

    if ($v.Length -lt $script:IngestTokenMinLen -or $v.Length -gt $script:IngestTokenMaxLen) {
        throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' "$Source length=$($v.Length)")
    }

    foreach ($ch in $v.ToCharArray()) {
        $code = [int][char]$ch
        # 可见 ASCII：0x21('!') ~ 0x7E('~')；空格与任何控制字符都不允许
        if ($code -lt 0x21 -or $code -gt 0x7E) {
            throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' "$Source has-non-visible-char")
        }
    }

    return $v
}

function Read-IngestTokenFile {
    # 严格 UTF-8，可接受一个文件头 BOM；先判空内容，再归一，再校验。
    param([Parameter(Mandatory = $true)][string]$Path)

    if (-not [System.IO.File]::Exists($Path)) {
        throw (New-IngestTokenError 'INGEST_TOKEN_MISSING' $Path)
    }

    $info = [System.IO.FileInfo]::new($Path)
    if ($info.Length -gt $script:IngestTokenMaxBytes) {
        throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' "$Path too-large=$($info.Length)")
    }
    if ($info.Length -eq 0) {
        throw (New-IngestTokenError 'INGEST_TOKEN_EMPTY' $Path)
    }

    try {
        $bytes = [System.IO.File]::ReadAllBytes($Path)
    } catch {
        throw (New-IngestTokenError 'INGEST_TOKEN_IO' $Path)
    }

    $offset = 0
    if ($bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF) {
        $offset = 3
    }

    try {
        $strict = [System.Text.UTF8Encoding]::new($false, $true)
        $text = $strict.GetString($bytes, $offset, $bytes.Length - $offset)
    } catch {
        throw (New-IngestTokenError 'INGEST_TOKEN_ENCODING' $Path)
    }

    if ([string]::IsNullOrWhiteSpace($text)) {
        throw (New-IngestTokenError 'INGEST_TOKEN_EMPTY' $Path)
    }

    return Assert-IngestTokenValue -Value $text -Source $Path
}

function Resolve-IngestToken {
    <#
    读取共享/自有令牌。保持既有调用兼容：只返回字符串，调用方必须赋值。
    AllowMissing 仅在文件确实不存在时返回 $null；零字节/纯空白/编码损坏/无权限/内容无效都失败。
    继承的 $env:OBS_INGEST_TOKEN 与文件不一致时只告警（不报值），并以文件为准。
    #>
    param(
        [Parameter(Mandatory = $true)][string]$RepoRoot,
        [switch]$AllowMissing,
        [ValidateSet('Shared', 'Owned')][string]$CredentialMode = 'Shared',
        [string]$OwnedRunRoot
    )

    $path = Get-IngestTokenPath -RepoRoot $RepoRoot -CredentialMode $CredentialMode -OwnedRunRoot $OwnedRunRoot

    if (-not [System.IO.File]::Exists($path)) {
        if ($AllowMissing) { return $null }
        throw (New-IngestTokenError 'INGEST_TOKEN_MISSING' $path)
    }

    $token = Read-IngestTokenFile -Path $path

    $inherited = $env:OBS_INGEST_TOKEN
    if (-not [string]::IsNullOrWhiteSpace($inherited)) {
        # 大小写敏感比较；告警只报变量名与来源，不报值
        if (-not [string]::Equals($inherited.Trim(), $token, [System.StringComparison]::Ordinal)) {
            Write-Warning "[INGEST-TOKEN] 继承的 OBS_INGEST_TOKEN 与权威来源不一致，本次以文件为准（来源=$CredentialMode，长度=$($token.Length)）"
        }
    }

    return $token
}

function Open-IngestTokenSnapshot {
    <#
    只读快照：返回 Value/Path/FileSha256/Stream。
    文件以只读、允许其他读者、禁止写入/删除的方式打开；调用方在启动交接完成后 Close。
    对象绝不能整体序列化或输出。
    #>
    param(
        [Parameter(Mandatory = $true)][string]$RepoRoot,
        [ValidateSet('Shared', 'Owned')][string]$CredentialMode = 'Shared',
        [string]$OwnedRunRoot
    )

    $path = Get-IngestTokenPath -RepoRoot $RepoRoot -CredentialMode $CredentialMode -OwnedRunRoot $OwnedRunRoot

    if (-not [System.IO.File]::Exists($path)) {
        throw (New-IngestTokenError 'INGEST_TOKEN_MISSING' $path)
    }

    try {
        $stream = [System.IO.File]::Open(
            $path,
            [System.IO.FileMode]::Open,
            [System.IO.FileAccess]::Read,
            [System.IO.FileShare]::Read
        )
    } catch {
        throw (New-IngestTokenError 'INGEST_TOKEN_IO' $path)
    }

    try {
        # 与普通读取同一条上限规则：快照不得绕过 4096 字节约束
        if ($stream.Length -gt $script:IngestTokenMaxBytes) {
            throw (New-IngestTokenError 'INGEST_TOKEN_INVALID' "$path too-large=$($stream.Length)")
        }
        if ($stream.Length -eq 0) {
            throw (New-IngestTokenError 'INGEST_TOKEN_EMPTY' $path)
        }

        $bytes = New-Object byte[] ($stream.Length)
        [void]$stream.Read($bytes, 0, $bytes.Length)

        $sha = [System.Security.Cryptography.SHA256]::Create()
        try { $hash = ([System.BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').ToLowerInvariant() }
        finally { $sha.Dispose() }

        if ($bytes.Length -eq 0) { throw (New-IngestTokenError 'INGEST_TOKEN_EMPTY' $path) }

        $offset = 0
        if ($bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF) { $offset = 3 }
        try {
            $strict = [System.Text.UTF8Encoding]::new($false, $true)
            $text = $strict.GetString($bytes, $offset, $bytes.Length - $offset)
        } catch {
            throw (New-IngestTokenError 'INGEST_TOKEN_ENCODING' $path)
        }
        if ([string]::IsNullOrWhiteSpace($text)) { throw (New-IngestTokenError 'INGEST_TOKEN_EMPTY' $path) }

        $value = Assert-IngestTokenValue -Value $text -Source $path
    } catch {
        $stream.Dispose()
        throw
    }

    $stream.Position = 0
    return [pscustomobject]@{
        Value          = $value
        Path           = $path
        FileSha256     = $hash
        Stream         = $stream
        CredentialMode = $CredentialMode
    }
}

function Close-IngestTokenSnapshot {
    param([Parameter(Mandatory = $true)]$Snapshot)
    if ($null -ne $Snapshot -and $null -ne $Snapshot.Stream) {
        try { $Snapshot.Stream.Dispose() } catch { }
    }
}

function Initialize-IngestToken {
    <#
    显式初始化：仅当目标不存在时创建；已存在有效文件返回原值（字节/hash/mtime 不变）；
    已存在空或无效文件直接失败，绝不借初始化重置。
    用同目录 .ingest-token.init.lock 的独占句柄协调，最多等 LockTimeoutSeconds，每 50ms 重试。
    #>
    param(
        [Parameter(Mandatory = $true)][string]$RepoRoot,
        [ValidateSet('Shared', 'Owned')][string]$CredentialMode = 'Shared',
        [string]$OwnedRunRoot,
        [int]$LockTimeoutSeconds = 5
    )

    $path = Get-IngestTokenPath -RepoRoot $RepoRoot -CredentialMode $CredentialMode -OwnedRunRoot $OwnedRunRoot
    $dir = Split-Path -Parent $path
    if (-not [System.IO.Directory]::Exists($dir)) {
        try {
            [void][System.IO.Directory]::CreateDirectory($dir)
        } catch {
            # 目录无法创建（被普通文件占位/权限/磁盘）一律 IO，不冒充锁竞争或超时
            throw (New-IngestTokenError 'INGEST_TOKEN_IO' $dir)
        }
    }

    $lockPath = Join-Path $dir '.ingest-token.init.lock'
    $deadline = (Get-Date).AddSeconds($LockTimeoutSeconds)
    $lockStream = $null

    while ($true) {
        try {
            $lockStream = [System.IO.File]::Open($lockPath, [System.IO.FileMode]::OpenOrCreate, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
            break
        } catch [System.IO.IOException] {
            # 只对可识别的锁竞争重试：sharing / lock violation。
            # 磁盘满、路径过长等其他 IOException 一律按 IO 失败，不伪装成超时。
            $hr = $_.Exception.HResult
            $isContention = ($hr -eq -2147024864) -or ($hr -eq -2147024863)   # 0x80070020 / 0x80070021
            if (-not $isContention) {
                throw (New-IngestTokenError 'INGEST_TOKEN_IO' "$lockPath hr=$hr")
            }
            if ((Get-Date) -ge $deadline) {
                throw (New-IngestTokenError 'INGEST_TOKEN_LOCK_TIMEOUT' $lockPath)
            }
            Start-Sleep -Milliseconds 50
        } catch {
            throw (New-IngestTokenError 'INGEST_TOKEN_IO' $lockPath)
        }
    }

    try {
        # 获锁后重新检查目标
        if ([System.IO.File]::Exists($path)) {
            return (Read-IngestTokenFile -Path $path)
        }

        # 系统加密随机源生成 32 字节 -> 64 位十六进制（仅新初始化的输出形态，不是读取端格式合同）
        $raw = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($raw) } finally { $rng.Dispose() }
        $newToken = ([System.BitConverter]::ToString($raw) -replace '-', '').ToLowerInvariant()

        # 同目录唯一临时文件：写完整、flush、关闭，再不覆盖地发布
        $tmpName = ".ingest-token.$([guid]::NewGuid().ToString('N')).tmp"
        $tmpPath = Join-Path $dir $tmpName
        $tmpStream = $null
        try {
            $tmpStream = [System.IO.File]::Open($tmpPath, [System.IO.FileMode]::CreateNew, [System.IO.FileAccess]::Write, [System.IO.FileShare]::None)
            $bytes = [System.Text.Encoding]::ASCII.GetBytes($newToken)
            $tmpStream.Write($bytes, 0, $bytes.Length)
            $tmpStream.Flush($true)
            $tmpStream.Dispose()
            $tmpStream = $null

            # 不覆盖地发布：目标若被非协作写入者抢先创建，重新校验而非覆盖
            try {
                [System.IO.File]::Move($tmpPath, $path)
            } catch [System.IO.IOException] {
                if ([System.IO.File]::Exists($path)) {
                    return (Read-IngestTokenFile -Path $path)
                }
                throw (New-IngestTokenError 'INGEST_TOKEN_IO' $path)
            }
        } finally {
            if ($null -ne $tmpStream) { try { $tmpStream.Dispose() } catch { } }
            if ([System.IO.File]::Exists($tmpPath)) { try { [System.IO.File]::Delete($tmpPath) } catch { } }
        }

        return $newToken
    } finally {
        if ($null -ne $lockStream) { try { $lockStream.Dispose() } catch { } }
    }
}
