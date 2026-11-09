#Requires -Version 7.5
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$BackendJar,
    [Parameter(Mandatory)][string]$H2Jar
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'trace-process-shutdown.ps1')
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$java = (Get-Command java.exe).Source
$backend = (Resolve-Path -LiteralPath $BackendJar).Path
$h2 = (Resolve-Path -LiteralPath $H2Jar).Path
$root = Join-Path $repo ('tmp/test/d02-lifecycle-test-only-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $root | Out-Null

function Port {
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
    $listener.Start()
    try { $listener.LocalEndpoint.Port } finally { $listener.Stop() }
}

foreach ($expected in @('GRACEFUL','FORCED')) {
    $runId = 'test-only-' + $expected.ToLowerInvariant()
    $directory = Join-Path $root $runId
    New-Item -ItemType Directory -Path $directory | Out-Null
    $db = (Join-Path $directory 'observability').Replace('\','/')
    $url = "jdbc:h2:file:$db;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
    $resources = Join-Path $directory 'resources.json'
    $shutdown = Join-Path $directory 'shutdown.json'
    $stdout = Join-Path $directory 'backend.stdout.log'
    New-Item -ItemType File -Path (Join-Path $directory 'admission.lock') | Out-Null
    @{run_id=$runId;accepted_trace_count=1;accepted_process_span_count=2;shutdown_clean=$false} |
        ConvertTo-Json | Set-Content -LiteralPath $resources
    $app = Port
    do { $ops = Port } while ($ops -eq $app)
    $password = 'Ops-Aa!' + [guid]::NewGuid().ToString('N')
    $ingest = [guid]::NewGuid().ToString('N')
    $envVars = @{
        OBS_ACTUATOR_USERNAME='test-ops';OBS_ACTUATOR_PASSWORD=$password;OBS_INGEST_TOKEN=$ingest
        OBS_BOOTSTRAP_ADMIN_USERNAME='test-admin';OBS_BOOTSTRAP_ADMIN_PASSWORD=('Admin-Aa!'+[guid]::NewGuid().ToString('N'))
        SPRING_PROFILES_ACTIVE=$null;SPRING_APPLICATION_JSON=$null;JAVA_TOOL_OPTIONS=$null;JDK_JAVA_OPTIONS=$null;_JAVA_OPTIONS=$null
    }
    $argsList = @(
        '-jar',$backend,'--server.address=127.0.0.1',"--server.port=$app","--management.server.port=$ops",
        '--management.server.address=127.0.0.1','--management.endpoints.web.exposure.include=health,shutdown',
        '--management.endpoint.shutdown.access=unrestricted',"--spring.datasource.url=$url",
        '--spring.data.redis.host=127.0.0.1','--spring.data.redis.port=1','--spring.data.redis.timeout=50ms',
        '--spring.data.redis.connect-timeout=50ms','--observability.trace-process.enabled=false',
        '--observability.demo.seed-business-events=false'
    )
    $start = @{
        FilePath=$java;ArgumentList=($argsList | ForEach-Object { '"' + $_ + '"' })
        Environment=$envVars;WorkingDirectory=$directory;WindowStyle='Hidden';PassThru=$true
        RedirectStandardOutput=$stdout;RedirectStandardError=(Join-Path $directory 'backend.stderr.log')
    }
    $p = Start-Process @start
    try {
        @{pid=$p.Id;argv=$argsList;java=$java;working_directory=$directory;ports=@($app,$ops)} |
            ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'backend.launch.json')
        $limit = [DateTimeOffset]::UtcNow.AddSeconds(180)
        $ready = $false
        do {
            if ($p.HasExited) { throw 'TEST_ONLY backend exited during startup.' }
            $owned = Get-NetTCPConnection -LocalPort @($app,$ops) -State Listen -ErrorAction SilentlyContinue |
                Where-Object OwningProcess -eq $p.Id
            if (@($owned).Count -eq 2) {
                rg -q --fixed-strings -- 'trusted demo producer registered' $stdout
                if ($LASTEXITCODE -eq 0) { $ready=$true; break }
            }
            Start-Sleep -Milliseconds 500
        } while ([DateTimeOffset]::UtcNow -lt $limit)
        if (-not $ready) { throw 'TEST_ONLY readiness timed out.' }
        $trace = [guid]::NewGuid().ToString('N')
        $span = [guid]::NewGuid().ToString('N').Substring(0,16)
        $nowNs = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() * 1000000
        $wire = @{resourceSpans=@(@{
            resource=@{attributes=@(@{key='service.name';value=@{stringValue='mobile-ai-bank-agent'}})}
            scopeSpans=@(@{scope=@{name='test-only-lifecycle';version='1'};spans=@(@{
                traceId=$trace;spanId=$span;name='TEST_ONLY shutdown canary';kind=1
                startTimeUnixNano=[string]$nowNs;endTimeUnixNano=[string]($nowNs+1000000)
            })})
        })} | ConvertTo-Json -Depth 14 -Compress
        $ingested = Invoke-WebRequest "http://127.0.0.1:$app/v1/traces" -NoProxy -Method Post -ContentType 'application/json' -Headers @{Authorization="Bearer $ingest"} -Body $wire
        if ($ingested.StatusCode -ne 200 -or ($ingested.Content | ConvertFrom-Json).data.parsed -ne 1) { throw 'TEST_ONLY canary not stored.' }
        $credential = if ($expected -eq 'GRACEFUL') { $password } else { 'deliberate-test-only-denial' }
        $basic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("test-ops:$credential"))
        $stopped = Stop-TraceProcessOwned -Process $p -Ports @($app,$ops) -ShutdownPort $ops -Headers @{Authorization="Basic $basic"}
        $clean = ($stopped.action -eq 'GRACEFUL' -and $stopped.listeners_after.Count -eq 0)
        @{
            kind='TEST_ONLY';run_id=$runId;shutdown_clean=$clean;backend=$stopped
            measured_at=[DateTimeOffset]::UtcNow.ToString('O');trace_id=$trace;ingest_http=[int]$ingested.StatusCode
            backend_sha256=(Get-FileHash -LiteralPath $backend).Hash.ToLowerInvariant()
            h2_sha256=(Get-FileHash -LiteralPath $h2).Hash.ToLowerInvariant()
            shutdown_helper_sha256=(Get-FileHash -LiteralPath (Join-Path $PSScriptRoot 'trace-process-shutdown.ps1')).Hash.ToLowerInvariant()
        } | ConvertTo-Json -Depth 9 | Set-Content -LiteralPath $shutdown
        Complete-TraceProcessLedger -Resources $resources -RunId $runId -ShutdownFile $shutdown -Clean $clean
        $http = if ($expected -eq 'GRACEFUL') { 200 } else { 401 }
        if ($stopped.action -ne $expected -or -not $stopped.exited -or $stopped.listeners_after.Count -or
            $stopped.http_status -ne $http -or $stopped.request_media_type -ne 'application/json' -or
            ($clean -and $stopped.exit_code -ne 0) -or (-not $clean -and ($null -eq $stopped.exit_code -or $stopped.exit_code -eq 0))) {
            throw "TEST_ONLY $expected closeout did not satisfy its assertions."
        }
        rg -q --fixed-strings -- 'Graceful shutdown complete' $stdout
        if (($LASTEXITCODE -eq 0) -ne $clean) { throw "Unexpected shutdown log state for $expected." }
        $closedLedger = Get-Content -LiteralPath $resources -Raw | ConvertFrom-Json
        if (-not $closedLedger.closed_at -or $closedLedger.shutdown_clean -ne $clean -or
            $closedLedger.accepted_trace_count -ne 1 -or $closedLedger.accepted_process_span_count -ne 2 -or
            $closedLedger.shutdown_receipt_sha256 -ne (Get-FileHash -LiteralPath $shutdown).Hash.ToLowerInvariant()) {
            throw "TEST_ONLY $expected terminal ledger mismatch."
        }
        $sql = "select count(*) as MATCHED from spans where trace_id='$trace' and span_id='$span';"
        $cold = & $java -cp $h2 org.h2.tools.Shell -url "$url;IFEXISTS=TRUE;ACCESS_MODE_DATA=r" -user sa -password '' -sql $sql
        $cold | Set-Content -LiteralPath (Join-Path $directory 'cold-read.txt')
        if ($LASTEXITCODE -ne 0 -or ($cold -join [Environment]::NewLine) -notmatch '(?m)^1\s*$') {
            throw "TEST_ONLY $expected cold read did not find the canary."
        }
        "$expected HTTP=$http exit=$($stopped.exit_code) cold_read=1 listeners=0 ledger_clean=$clean"
    } finally {
        if (-not $p.HasExited) { $p.Kill(); $p.WaitForExit() }
    }
}
Write-Output "TEST_ONLY evidence $root"
