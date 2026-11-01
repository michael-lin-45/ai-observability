# 假后端：只用 TcpListener 回固定响应，避免 HttpListener 的 URL ACL 依赖。
# 仅用于离线合同测试；不接真库、不落业务事实、不记录 Authorization 正文。
#
# 用法：
#   pwsh -NoProfile -File fake-backend.ps1 -Port 29190 -Mode accept -RecordFile <path> -StateFile <path>
# 模式：accept / reject401 / forbidden403 / redirect302 / html200 / codenull / code1 /
#       parsed1 / missingdata / slow5000 / status500
param(
    [Parameter(Mandatory = $true)][int]$Port,
    [Parameter(Mandatory = $true)][string]$Mode,
    [Parameter(Mandatory = $true)][string]$RecordFile,
    [Parameter(Mandatory = $true)][string]$StateFile,
    # 给定时只有 Bearer 与该值完全一致才按 Mode 回；否则一律 401（模拟「后端只接受 A」）
    [string]$ExpectedToken = ''
)

$ErrorActionPreference = 'Stop'
$listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, $Port)
$listener.Start()
Set-Content -LiteralPath $StateFile -Value "listening" -Encoding ascii

function Get-Response([string]$Mode) {
    switch ($Mode) {
        'accept'      { return @{ Code = 200; Body = '{"code":0,"data":{"parsed":0,"quarantined":0}}'; Extra = '' } }
        'reject401'   { return @{ Code = 401; Body = '{"code":401,"message":"unauthorized"}'; Extra = '' } }
        'forbidden403'{ return @{ Code = 403; Body = '{"code":403,"message":"forbidden"}'; Extra = '' } }
        'status500'   { return @{ Code = 500; Body = '{"code":500,"message":"boom"}'; Extra = '' } }
        'redirect302' { return @{ Code = 302; Body = ''; Extra = "Location: http://127.0.0.1:$Port/logout`r`n" } }
        'html200'     { return @{ Code = 200; Body = '<html><body>login</body></html>'; Extra = "Content-Type: text/html`r`n" } }
        'codenull'    { return @{ Code = 200; Body = '{"code":null,"data":{"parsed":0,"quarantined":0}}'; Extra = '' } }
        'code1'       { return @{ Code = 200; Body = '{"code":1,"data":{"parsed":0,"quarantined":0}}'; Extra = '' } }
        'parsed1'     { return @{ Code = 200; Body = '{"code":0,"data":{"parsed":1,"quarantined":0}}'; Extra = '' } }
        'missingdata' { return @{ Code = 200; Body = '{"code":0}'; Extra = '' } }
        default       { return @{ Code = 200; Body = '{"code":0,"data":{"parsed":0,"quarantined":0}}'; Extra = '' } }
    }
}

$records = New-Object System.Collections.ArrayList

while (-not (Test-Path -LiteralPath "$StateFile.stop")) {
    try {
        $client = $listener.AcceptTcpClient()
    } catch {
        break
    }
    try {
        $stream = $client.GetStream()
        $stream.ReadTimeout = 5000
        $buffer = New-Object byte[] 8192
        $sb = New-Object System.Text.StringBuilder
        $read = 0
        while ($true) {
            $n = $stream.Read($buffer, 0, $buffer.Length)
            if ($n -le 0) { break }
            [void]$sb.Append([System.Text.Encoding]::ASCII.GetString($buffer, 0, $n))
            $text = $sb.ToString()
            if ($text.Contains("`r`n`r`n")) {
                # Content-Length
                $head = $text.Substring(0, $text.IndexOf("`r`n`r`n"))
                $len = 0
                foreach ($line in ($head -split "`r`n")) {
                    if ($line -match '^(?i)content-length:\s*(\d+)') { $len = [int]$matches[1] }
                }
                $bodyStart = $text.IndexOf("`r`n`r`n") + 4
                if ($text.Length - $bodyStart -ge $len) { break }
            }
            $read++
            if ($read -gt 64) { break }
        }
        $raw = $sb.ToString()
        $headText = if ($raw.Contains("`r`n`r`n")) { $raw.Substring(0, $raw.IndexOf("`r`n`r`n")) } else { $raw }
        $reqLine = ($headText -split "`r`n")[0]
        $hasAuth = $headText -match '(?im)^authorization:\s*bearer\s+\S+'
        $authLen = 0
        $authOk = $true
        if ($hasAuth) {
            $m = [regex]::Match($headText, '(?im)^authorization:\s*bearer\s+(\S+)')
            if ($m.Success) {
                $authLen = $m.Groups[1].Value.Length
                if ($ExpectedToken) { $authOk = ($m.Groups[1].Value -ceq $ExpectedToken) }
            }
        } else {
            if ($ExpectedToken) { $authOk = $false }
        }
        [void]$records.Add([pscustomobject]@{
            requestLine = $reqLine
            hasAuth     = $hasAuth
            authLen     = $authLen
            at          = (Get-Date).ToString('o')
        })
        ($records | ConvertTo-Json -Depth 4) | Set-Content -LiteralPath $RecordFile -Encoding utf8

        $resp = if ($authOk) { Get-Response -Mode $Mode } else { Get-Response -Mode 'reject401' }
        if ($Mode -eq 'slow5000') { Start-Sleep -Seconds 5; $resp = Get-Response -Mode 'accept' }
        $bodyBytes = [System.Text.Encoding]::UTF8.GetBytes([string]$resp.Body)
        $reason = switch ($resp.Code) { 200 { 'OK' } 302 { 'Found' } 401 { 'Unauthorized' } 403 { 'Forbidden' } 500 { 'Internal Server Error' } default { 'OK' } }
        $head = "HTTP/1.1 $($resp.Code) $reason`r`nContent-Type: application/json`r`nContent-Length: $($bodyBytes.Length)`r`nConnection: close`r`n$($resp.Extra)`r`n"
        $headBytes = [System.Text.Encoding]::ASCII.GetBytes($head)
        $stream.Write($headBytes, 0, $headBytes.Length)
        if ($bodyBytes.Length -gt 0) { $stream.Write($bodyBytes, 0, $bodyBytes.Length) }
        $stream.Flush()
    } catch {
        # 单连接异常不影响后续
    } finally {
        try { $client.Close() } catch { }
    }
}

$listener.Stop()
