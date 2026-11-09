#Requires -Version 7.5
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$BackendJar,
    [Parameter(Mandatory)][string]$BankJar,
    [switch]$Run
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'trace-process-shutdown.ps1')
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$decision = 'D02-PROCESS-DEMO-1108'
$expires = [DateTimeOffset]::Parse('2026-11-13T10:00:00Z')
$root = Join-Path $repo 'tmp/test/trace-process-v1'
$binding = Join-Path $root "$decision.json"
$drive = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($repo))
if ([DateTimeOffset]::UtcNow -ge $expires -or (Test-Path -LiteralPath $binding) -or $drive.AvailableFreeSpace -lt 2GB + 2MB) {
    throw 'D02 date, single-run binding, or disk preflight rejected.'
}
$artifacts = @{
    backend = (Resolve-Path -LiteralPath $BackendJar).Path
    bank = (Resolve-Path -LiteralPath $BankJar).Path
    agent = (Resolve-Path -LiteralPath (Join-Path $repo 'observability/opentelemetry-javaagent.jar')).Path
}
function Hash($Path) { (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant() }
$hashes = @{}
foreach ($key in $artifacts.Keys) {
    if (-not $artifacts[$key].StartsWith("$repo\", [StringComparison]::OrdinalIgnoreCase)) { throw 'Foreign artifact path.' }
    $hashes[$key] = Hash $artifacts[$key]
}
$roles = @('DOMAIN','CONTEXT','INTENT','PARAM_EXTRACT','CHAT','WEALTH_INTERPRET','WEALTH_PURCHASE','ORCH_PLANNER','ORCH','DECOMPOSE','RAG_EMBEDDING')
$baseEnv = @{
    JAVA_TOOL_OPTIONS=$null; JDK_JAVA_OPTIONS=$null; _JAVA_OPTIONS=$null
    SPRING_APPLICATION_JSON=$null; SPRING_PROFILES_ACTIVE=$null
    SPRING_CONFIG_ADDITIONAL_LOCATION=$null; SPRING_CONFIG_IMPORT=$null
    SPRING_CONFIG_LOCATION=$null
}
foreach ($item in [Environment]::GetEnvironmentVariables().Keys) {
    if ($item.StartsWith('OTEL_')) { $baseEnv[$item] = $null }
}
$bankEnv = $baseEnv.Clone()
# Import only model credentials. Never import arbitrary local bank endpoints or data configuration.
$role = ''
foreach ($line in [IO.File]::ReadLines((Join-Path $repo 'config/application-local.yml'))) {
    if ($line -match '^  ([a-z][a-z-]*):\s*(?:#.*)?$') {
        $role = $Matches[1].Replace('-','_').ToUpperInvariant()
    } elseif ($role -in $roles -and $line -match '^    api-key:\s*(.+?)\s*(?:\s+#.*)?$') {
        $credential = $Matches[1].Trim().Trim('"', "'")
        if ($credential -and $credential -notmatch '^\$\{') { $bankEnv[$role + '_API_KEY'] = $credential }
    }
}
foreach ($role in $roles) {
    if (-not $bankEnv.ContainsKey($role + '_API_KEY')) { throw "Local model credential is unavailable for $role." }
    $bankEnv[$role + '_BASE_URL'] = 'https://token.sensenova.cn'
}
if (-not $Run) {
    [pscustomobject]@{ status='PREFLIGHT_ONLY'; decision_id=$decision; artifact_sha256=$hashes }
    return
}

function New-Json($Path, $Object) {
    $bytes = [Text.Encoding]::UTF8.GetBytes(($Object | ConvertTo-Json -Depth 18))
    $stream = [IO.File]::Open($Path, [IO.FileMode]::CreateNew)
    try { $stream.Write($bytes); $stream.Flush($true) } finally { $stream.Dispose() }
}
function Port {
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
    $listener.Start()
    try { $listener.LocalEndpoint.Port } finally { $listener.Stop() }
}
function Start-Java($Name, $Arguments, $Environment) {
    $config = @{
        FilePath=(Get-Command java.exe).Source
        ArgumentList=($Arguments | ForEach-Object { '"' + $_ + '"' })
        Environment=$Environment; WorkingDirectory=$runDir; WindowStyle='Hidden'; PassThru=$true
        RedirectStandardOutput=(Join-Path $evidence "$Name.stdout.log")
        RedirectStandardError=(Join-Path $evidence "$Name.stderr.log")
    }
    $process = Start-Process @config
    try {
        New-Json (Join-Path $evidence "$Name.launch.json") @{
            run_id=$runId; pid=$process.Id; process_started_at=$process.StartTime.ToUniversalTime().ToString('O')
            executable=$config.FilePath; argv=$Arguments; working_directory=$runDir
            environment_keys=@($Environment.Keys | Sort-Object)
            runner_sha256=(Hash $PSCommandPath)
            shutdown_helper_sha256=(Hash (Join-Path $PSScriptRoot 'trace-process-shutdown.ps1'))
        }
    } catch {
        if (-not $process.HasExited) { $process.Kill(); $process.WaitForExit() }
        throw
    }
    $process
}
function Wait-Ready($Process, $Port, $Name, $Text) {
    $until = [DateTimeOffset]::UtcNow.AddSeconds(75)
    do {
        if ($Process.HasExited) { throw "$Name exited before readiness." }
        $owns = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue |
            Where-Object OwningProcess -eq $Process.Id
        if ($owns) {
            rg -q --fixed-strings -- $Text (Join-Path $evidence "$Name.stdout.log")
            if ($LASTEXITCODE -eq 0) { return }
        }
        Start-Sleep -Milliseconds 500
    } while ([DateTimeOffset]::UtcNow -lt $until)
    throw "$Name readiness timed out."
}
function Login($Password) {
    $csrf = Invoke-RestMethod "$obs/api/v1/auth/csrf" -SessionVariable web -NoProxy -TimeoutSec 10
    $login = @{
        WebSession=$web; Method='Post'; NoProxy=$true; TimeoutSec=10
        Headers=@{'X-XSRF-TOKEN'=$csrf.data.token}; Body=@{username='d02-observer';password=$Password}
    }
    Invoke-WebRequest "$obs/api/v1/auth/login" @login | Out-Null
    $web
}

$runId = 'd02-' + [DateTimeOffset]::UtcNow.ToString('yyyyMMddTHHmmssZ') + '-' + [guid]::NewGuid().ToString('N').Substring(0,8)
[IO.Directory]::CreateDirectory($root) | Out-Null
$runDir = Join-Path $root $runId
New-Item -ItemType Directory -Path $runDir | Out-Null
$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$acl = Get-Acl -LiteralPath $runDir
$acl.SetAccessRuleProtection($true,$false)
$acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($identity.User,'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
Set-Acl -LiteralPath $runDir -AclObject $acl
$evidence = Join-Path $runDir 'evidence'
New-Item -ItemType Directory -Path $evidence | Out-Null
New-Item -ItemType Directory -Path (Join-Path $runDir 'data') | Out-Null
New-Item -ItemType File -Path (Join-Path $runDir 'admission.lock') | Out-Null
Copy-Item -LiteralPath (Join-Path $repo 'skills') -Destination $runDir -Recurse
$bankPort = Port
do { $obsPort = Port } while ($obsPort -eq $bankPort)
do { $opsPort = Port } while ($opsPort -in @($obsPort,$bankPort))
do { $bankOpsPort = Port } while ($bankOpsPort -in @($opsPort,$obsPort,$bankPort))
$obs = "http://127.0.0.1:$obsPort"
$bank = "http://127.0.0.1:$bankPort"
$token = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$password = 'D02-I!' + [guid]::NewGuid().ToString('N')
$nextPassword = 'D02-U!' + [guid]::NewGuid().ToString('N')
$opsPassword = 'D02-O!' + [guid]::NewGuid().ToString('N')
$cases = @(
    @{name='wealth-recommend';prompt='我是稳健型投资者，希望持有一年，请根据我的风险偏好给我推荐两款理财产品。'},
    @{name='wealth-interpret';prompt='请帮我解读一下固定收益类理财产品的风险和流动性。'}
)
$manifestCases = foreach ($case in $cases) {
    $case.trace_id = [guid]::NewGuid().ToString('N')
    $case.body = @{message=$case.prompt;userId='d02-synthetic-user';turnId="d02-$($case.name)"} | ConvertTo-Json -Compress
    $digest = [Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($case.body))
    @{name=$case.name; trace_id=$case.trace_id; account_source='SYNTHETIC_FIXTURE'; input_sha256=[Convert]::ToHexString($digest).ToLowerInvariant()}
}
$manifest = Join-Path $runDir 'data-manifest.json'
New-Json $manifest @{
    run_id=$runId; data_classification='SYNTHETIC_ONLY'; transport='LOOPBACK_ISOLATED'; cases=@($manifestCases)
    bank_source='MockBankingService'; supplier='token.sensenova.cn'; artifacts=$artifacts; artifact_sha256=$hashes
}
$manifestSha = Hash $manifest
$bankEnv['WEALTH_RECOMMEND_API_KEY'] = $bankEnv['WEALTH_INTERPRET_API_KEY']
$bankEnv['WEALTH_RECOMMEND_BASE_URL'] = 'https://token.sensenova.cn'
$bankEnv['MODEL_WEALTH_RECOMMEND_THINKING'] = 'true'
$bankEnv['MODEL_WEALTH_RECOMMEND_REASONING_PROVIDER'] = 'sensenova'
$bankEnv['MODEL_WEALTH_RECOMMEND_SUMMARY_IMPLEMENTATION_REF'] = $hashes.bank
$bankEnv['OTEL_SERVICE_NAME'] = 'mobile-ai-bank-agent'
$bankEnv['OTEL_TRACES_EXPORTER'] = 'otlp'
$bankEnv['OTEL_METRICS_EXPORTER'] = 'none'
$bankEnv['OTEL_LOGS_EXPORTER'] = 'none'
$bankEnv['OTEL_TRACES_SAMPLER'] = 'always_on'
$bankEnv['OTEL_PROPAGATORS'] = 'tracecontext'
$bankEnv['OTEL_EXPORTER_OTLP_TRACES_PROTOCOL'] = 'http/protobuf'
$bankEnv['OTEL_EXPORTER_OTLP_TRACES_ENDPOINT'] = "$obs/v1/traces"
$bankEnv['OTEL_EXPORTER_OTLP_TRACES_HEADERS'] = "Authorization=Bearer%20$token"
$bankEnv['OTEL_BSP_SCHEDULE_DELAY'] = '200'
$bankEnv['OBS_INGEST_TOKEN'] = $token
$profile = @{
    schema_version='1'
    sources=@(@{
        system_key='mbank-demo'; producer='mobile-ai-bank-agent'; service_name='mobile-ai-bank-agent'
        scope_name='saa-wealth-recommend'; scope_version='1'; framework='SAA'
        source_channels=@('SPRING_MODEL','SPRING_TOOL','SPRING_RULE')
        source_kinds=@('MODEL_STAGE','TOOL_EXECUTION','RULE_RESULT'); implementation_ref=$hashes.bank
        readable_summary=@{source='CAPTURE_SUMMARY'; redaction_version='saa-recommend-topics-v1'}
    })
} | ConvertTo-Json -Compress -Depth 9
$obsEnv = $baseEnv.Clone()
$obsEnv['OBS_BOOTSTRAP_ADMIN_USERNAME'] = 'd02-observer'
$obsEnv['OBS_BOOTSTRAP_ADMIN_PASSWORD'] = $password
$obsEnv['OBS_INGEST_TOKEN'] = $token
$obsEnv['OBS_ACTUATOR_USERNAME'] = 'd02-ops'
$obsEnv['OBS_ACTUATOR_PASSWORD'] = $opsPassword
$obsEnv['SPRING_APPLICATION_JSON'] = @{observability=@{'trace-process'=@{'profile-v1'=$profile}}} | ConvertTo-Json -Compress -Depth 8

$bankProcess = $null
$obsProcess = $null
$results = [Collections.Generic.List[object]]::new()
try {
    $bankProcess = Start-Java 'bank' @(
        '-Dfile.encoding=UTF-8', "-javaagent:$($artifacts.agent)", '-jar', $artifacts.bank,
        '--spring.config.location=classpath:/application.yml', '--server.address=127.0.0.1', "--server.port=$bankPort",
        "--management.server.port=$bankOpsPort", '--management.server.address=127.0.0.1',
        '--management.endpoints.web.exposure.include=shutdown', '--management.endpoint.shutdown.access=unrestricted',
        '--memory.storage.hot=IN_MEMORY', '--memory.storage.cold=SQLITE', '--spring.data.redis.host=127.0.0.1',
        '--spring.data.redis.port=1', '--rag.enabled=false', '--banking.customer.name=D02Synthetic',
        '--banking.customer.customer-id=D02Synthetic', '--transfer.api.url=http://127.0.0.1:1/disabled',
        "--observability.session.backend-url=$obs", '--observability.payload.enabled=false',
        '--observability.trace.wealth-recommend-process-facts=true',
        '--observability.trace.include-prompt=false', '--observability.trace.include-completion=false'
    ) $bankEnv
    Wait-Ready $bankProcess $bankPort 'bank' 'Started '

    $started = [DateTimeOffset]::UtcNow
    if ($started -ge $expires) { throw 'D02 expired before binding.' }
    $deadline = $started.AddHours(24)
    if ($deadline -gt $expires) { $deadline = $expires }
    $db = (Join-Path $runDir 'observability').Replace('\','/')
    $owner = (Get-Acl -LiteralPath $runDir).Owner
    $assets = @{
        technical_steward='Codex in this chat';runtime_identity='windows:' + $identity.User.Value
        storage_identity=$owner;db_path="$db.mv.db";source_artifact_paths=$evidence.Replace('\','/')
    }
    $baseline = (Get-ChildItem -LiteralPath $runDir -Recurse -File | Measure-Object Length -Sum).Sum
    if ($baseline -gt 256MB -or (Test-Path -LiteralPath "$db.mv.db")) { throw 'Isolated database baseline failed.' }
    $accepted = Join-Path $runDir 'acceptance.json'
    New-Json $accepted @{
        decision_id=$decision;decision='ACCEPTED_CONDITIONAL';activation_status='READY';run_id_binding=$runId
        started_at=$started.ToString('O');decided_at='2026-11-08T06:16:50Z';review_due=$expires.ToString('O')
        acceptance_expires_at=$expires.ToString('O');data_manifest_sha=$manifestSha
        risk_ids=@('R-PROC-01','R-PROC-03','R-PROC-04')
        excluded=@('R-PROC-02','REAL_CUSTOMER_DATA','REAL_ACCOUNTS','LONG_RUNNING','SHARED_DATABASE')
        acceptor_identity=@{kind='AI_AGENT';name='Codex';thread_id='01a1af82-d302-7d13-9904-2f4ddc7249c7'}
        evidence_ref='D02 design section 9.9 and user conditions in this chat. Technical acceptance only.'
        scope=@{max_runs=1;max_duration_hours=24;data_classification='SYNTHETIC_ONLY';database='NEW_ISOLATED_ONLY'}
        controls_owner='Codex in this chat';asset_custodians=$assets
    }
    $acceptanceSha = Hash $accepted
    $resources = Join-Path $runDir 'resources.json'
    New-Json $resources @{
        run_id=$runId;owners=@{technical='Codex in this chat';runtime=$identity.Name;storage=$owner}
        db_path="$db.mv.db";db_version='2.3.232';started_at=$started.ToString('O');deadline=$deadline.ToString('O')
        trace_limit=50;process_span_limit_per_trace=16;payload_budget_bytes=50*16*16KB
        accepted_trace_count=0;accepted_process_span_count=0;reserved_spans=@{}
        ingest_max_uncompressed_bytes=1MB;ingest_max_concurrency=2;directory_quota_bytes=1GB;reserve_bytes=2GB
        baseline_directory_bytes=[long]$baseline;current_directory_bytes=[long]$baseline;peak_directory_bytes=[long]$baseline
        free_disk_bytes=$drive.AvailableFreeSpace;backup_count=0;last_measured_at=$started.ToString('O')
        measurement_status='MEASURED';shutdown_clean=$false;conflict_pending=$false
        acceptance_record_id=$decision;acceptance_record_sha=$acceptanceSha;acceptance_expires_at=$expires.ToString('O')
        data_manifest_sha=$manifestSha;data_classification='SYNTHETIC_ONLY';asset_custodians=$assets;admission_reason='P0_UNBOUND'
    }
    New-Json $binding @{run_id=$runId;started_at=$started.ToString('O');acceptance_record_sha=$acceptanceSha}
    $obsProcess = Start-Java 'backend' @(
        '-Dfile.encoding=UTF-8', '-jar', $artifacts.backend, '--server.address=127.0.0.1', "--server.port=$obsPort",
        "--management.server.port=$opsPort", '--management.server.address=127.0.0.1',
        '--management.endpoints.web.exposure.include=health,shutdown', '--management.endpoint.shutdown.access=unrestricted',
        '--spring.data.redis.host=127.0.0.1', '--spring.data.redis.port=1', '--spring.data.redis.timeout=50ms',
        '--spring.data.redis.connect-timeout=50ms', "--spring.datasource.url=jdbc:h2:file:$db;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        '--spring.h2.console.enabled=false', '--obs.admin.destructive-endpoints=false',
        '--observability.demo.seed-business-events=false', '--observability.trace-process.enabled=true',
        "--observability.trace-process.p0-directory=$runDir", "--observability.trace-process.p0-acceptance-sha256=$acceptanceSha"
    ) $obsEnv
    Wait-Ready $obsProcess $obsPort 'backend' 'trusted demo producer registered'
    if ((Get-Content -LiteralPath $resources -Raw | ConvertFrom-Json).admission_reason -ne 'READY') { throw 'D02 runtime refused the bound resources.' }
    New-Json (Join-Path $evidence 'runtime.json') @{
        run_id=$runId;bank_pid=$bankProcess.Id;backend_pid=$obsProcess.Id;bank_port=$bankPort;backend_port=$obsPort
        bank_management_port=$bankOpsPort;backend_management_port=$opsPort
        database="$db.mv.db";artifact_sha256=$hashes;acceptance_record_sha=$acceptanceSha;data_manifest_sha=$manifestSha
    }
    $session = Login $password
    $csrf = Invoke-RestMethod "$obs/api/v1/auth/csrf" -WebSession $session -NoProxy -TimeoutSec 10
    $change = @{
        Method='Post';WebSession=$session;NoProxy=$true;TimeoutSec=10;ContentType='application/json'
        Headers=@{'X-XSRF-TOKEN'=$csrf.data.token};Body=(@{oldPassword=$password;newPassword=$nextPassword} | ConvertTo-Json -Compress)
    }
    Invoke-RestMethod "$obs/api/v1/auth/change-password" @change | Out-Null
    $session = Login $nextPassword
    foreach ($case in $cases) {
        $item = [ordered]@{case=$case.name;trace_id=$case.trace_id;status='NOT_RUN'}
        $results.Add($item)
        try {
            $parent = [guid]::NewGuid().ToString('N').Substring(0,16)
            $request = @{
                NoProxy=$true;TimeoutSec=115;Method='Post';ContentType='application/json; charset=UTF-8';Body=$case.body
                Headers=@{Accept='text/event-stream';traceparent="00-$($case.trace_id)-$parent-01"}
            }
            $response = Invoke-WebRequest "$bank/api/bank/chat?sessionId=$runId-$($case.name)" @request
            $item.http = [int]$response.StatusCode
            $types = foreach ($line in $response.Content -split '\r?\n') {
                if ($line -match '^data:\s*(\{.*\})$') {
                    try {
                        $type = ($Matches[1] | ConvertFrom-Json).type
                        if ($type -in @('CHUNK','COMPLETE','ERROR','THINK','INTERRUPTED','DISAMBIGUATION')) { $type }
                    } catch { }
                }
            }
            $item.sse_event_counts = @($types | Group-Object | ForEach-Object { @{type=$_.Name;count=$_.Count} })
            $item.status = 'TRACE_UNAVAILABLE'
            for ($attempt=0; $attempt -lt 12; $attempt++) {
                $detail = Invoke-WebRequest "$obs/api/v1/traces/$($case.trace_id)?includeProcess=true" -WebSession $session -NoProxy -TimeoutSec 8 -SkipHttpErrorCheck
                if ($detail.StatusCode -eq 200) {
                    $process = ($detail.Content | ConvertFrom-Json -Depth 100).data.processEvidence
                    $item.capture_state = $process.captureState
                    $item.reason_codes = @($process.reasonCodes)
                    $records = @($process.records | Where-Object { $_.recordKind -eq 'REASONING_OBSERVED' })
                    $item.records = @($records | ForEach-Object { @{
                        span_id=$_.spanId;record_id=$_.recordId;observed_fragments=$_.data.observed_fragments.value
                        content_state=$_.data.content_state.value;content_source=$_.data.content_source.value
                    } })
                    $item.no_store = [bool]($detail.Headers['Cache-Control'] -match 'no-store')
                    $item.status = 'TRACE_READ'
                    if ($records.Count -or $case.name -eq 'wealth-interpret') { break }
                }
                Start-Sleep -Milliseconds 500
            }
        } catch {
            $item.status = 'RUN_FAILED'
            $item.error_type = $_.Exception.GetType().Name
        }
    }
    New-Json (Join-Path $evidence 'cases.json') @($results.ToArray())
} finally {
    $bankStop = Stop-TraceProcessOwned -Process $bankProcess -Ports @($bankPort,$bankOpsPort) -ShutdownPort $bankOpsPort
    $basic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("d02-ops:$opsPassword"))
    $backendStop = Stop-TraceProcessOwned -Process $obsProcess -Ports @($obsPort,$opsPort) -ShutdownPort $opsPort -Headers @{Authorization="Basic $basic"}
    $clean = ($bankStop.action -eq 'GRACEFUL' -and $backendStop.action -eq 'GRACEFUL' -and
        $bankStop.listeners_after.Count -eq 0 -and $backendStop.listeners_after.Count -eq 0)
    $dbFile = Join-Path $runDir 'observability.mv.db'
    $shutdownFile = Join-Path $evidence 'shutdown.json'
    New-Json $shutdownFile @{
        run_id=$runId;shutdown_clean=$clean;bank=$bankStop;backend=$backendStop
        backend_graceful=($backendStop.action -eq 'GRACEFUL');backend_shutdown_http=$backendStop.http_status
        bank_exited=$bankStop.exited
        measured_at=[DateTimeOffset]::UtcNow.ToString('O')
        db_file_bytes=if (Test-Path -LiteralPath $dbFile) { (Get-Item -LiteralPath $dbFile).Length } else { $null }
    }
    if ($resources -and (Test-Path -LiteralPath $resources)) {
        Complete-TraceProcessLedger -Resources $resources -RunId $runId -ShutdownFile $shutdownFile -Clean $clean
    }
    Write-Output "D02 run directory $runDir"
}
if (-not $clean) { throw 'D02 closeout requires review. See the recorded shutdown and terminal ledger.' }
