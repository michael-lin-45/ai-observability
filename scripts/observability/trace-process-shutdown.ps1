function Stop-TraceProcessOwned {
    param(
        [Diagnostics.Process]$Process,
        [int[]]$Ports,
        [int]$ShutdownPort,
        [hashtable]$Headers = @{},
        [int]$GracefulWaitMs = 45000
    )
    $result = [ordered]@{
        pid=$null; request_method=$null; request_media_type=$null; http_status=$null
        exit_code=$null; action='NOT_STARTED'; exited=$true; listeners_after=@(); error_type=$null
    }
    if ($null -ne $Process) {
        $result.pid = $Process.Id
        $result.started_at = $Process.StartTime.ToUniversalTime().ToString('O')
        $result.action = 'ALREADY_EXITED'
        if (-not $Process.HasExited) {
            $result.action = 'GRACEFUL_FAILED'
            $listener = Get-NetTCPConnection -LocalPort $ShutdownPort -State Listen -ErrorAction SilentlyContinue |
                Where-Object OwningProcess -eq $Process.Id
            if ($listener) {
                $result.request_method = 'POST'
                $result.request_media_type = 'application/json'
                try {
                    $request = @{
                        Method='Post'; NoProxy=$true; TimeoutSec=20; Headers=$Headers
                        ContentType=$result.request_media_type; Body='{}'; SkipHttpErrorCheck=$true
                    }
                    $response = Invoke-WebRequest "http://127.0.0.1:$ShutdownPort/actuator/shutdown" @request
                    $result.http_status = [int]$response.StatusCode
                    if ($result.http_status -eq 200 -and $Process.WaitForExit($GracefulWaitMs) -and $Process.ExitCode -eq 0) {
                        $result.action = 'GRACEFUL'
                    }
                } catch {
                    $result.error_type = $_.Exception.GetType().Name
                }
            } else {
                $result.error_type = 'MANAGEMENT_LISTENER_NOT_OWNED'
            }
            if (-not $Process.HasExited) {
                try {
                    $Process.Kill()
                    $result.action = if ($Process.WaitForExit(15000)) { 'FORCED' } else { 'FORCE_TIMEOUT' }
                } catch {
                    $result.action = 'FORCE_FAILED'
                    $result.error_type = $_.Exception.GetType().Name
                }
            }
        }
        $result.exited = $Process.HasExited
        if ($result.exited) { $result.exit_code = $Process.ExitCode }
    }
    if ($Ports.Count) {
        $result.listeners_after = @(Get-NetTCPConnection -LocalPort $Ports -State Listen -ErrorAction SilentlyContinue |
            ForEach-Object { @{port=$_.LocalPort; pid=$_.OwningProcess} })
    }
    $result
}

function Complete-TraceProcessLedger {
    param([string]$Resources, [string]$RunId, [string]$ShutdownFile, [bool]$Clean)
    $directory = Split-Path -Parent $Resources
    $lock = [IO.File]::Open((Join-Path $directory 'admission.lock'), [IO.FileMode]::Open, [IO.FileAccess]::Write, [IO.FileShare]::None)
    $temporary = Join-Path $directory ('resources-final-' + [guid]::NewGuid().ToString('N') + '.tmp')
    try {
        $ledger = Get-Content -LiteralPath $Resources -Raw | ConvertFrom-Json -AsHashtable -DateKind String
        if ($ledger.run_id -ne $RunId -or $ledger.Contains('closed_at')) { throw 'Ledger identity or terminal state mismatch.' }
        $receipt = Get-Content -LiteralPath $ShutdownFile -Raw | ConvertFrom-Json -AsHashtable -DateKind String
        if ($receipt.run_id -ne $RunId -or [bool]$receipt.shutdown_clean -ne $Clean) {
            throw 'Shutdown receipt does not match the resource ledger.'
        }
        $occupied = (Get-ChildItem -LiteralPath $directory -File -Recurse | Measure-Object Length -Sum).Sum
        $ledger.current_directory_bytes = [long]$occupied
        $ledger.peak_directory_bytes = [Math]::Max([long]$ledger.peak_directory_bytes, [long]$occupied)
        $ledger.free_disk_bytes = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($directory)).AvailableFreeSpace
        $ledger.last_measured_at = [DateTimeOffset]::UtcNow.ToString('O')
        $ledger.measurement_status = 'MEASURED'
        $ledger.closed_at = $receipt.measured_at
        $ledger.shutdown_clean = $Clean
        $ledger.shutdown_receipt_sha256 = (Get-FileHash -LiteralPath $ShutdownFile -Algorithm SHA256).Hash.ToLowerInvariant()
        $bytes = [Text.Encoding]::UTF8.GetBytes(($ledger | ConvertTo-Json -Depth 18))
        $writer = [IO.File]::Open($temporary, [IO.FileMode]::CreateNew)
        try { $writer.Write($bytes); $writer.Flush($true) } finally { $writer.Dispose() }
        [IO.File]::Replace($temporary, $Resources, [NullString]::Value)
    } finally {
        if ([IO.File]::Exists($temporary)) { [IO.File]::Delete($temporary) }
        $lock.Dispose()
    }
}
