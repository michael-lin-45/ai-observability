#Requires -Version 7.5
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$BackendJar,
    [Parameter(Mandatory)][string]$BankJar,
    [Parameter(Mandatory)][string]$ArtifactsManifest,
    [switch]$Run
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'trace-process-shutdown.ps1')
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
function Hash($Path) { (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant() }
$windowSource = Join-Path $repo 'docs/tests/observability/evidence/d02-next-window-1109-a2/decision.json'
$windowSha = '82644476650e5c703471680ba6d9bae5f845e47b45f45d92769c25d8de5ce034'
if ((Hash $windowSource) -cne $windowSha) { throw 'D02 immutable decision SHA mismatch.' }
$window = Get-Content -LiteralPath $windowSource -Raw | ConvertFrom-Json -AsHashtable -DateKind String
$decision = $window.decision_id
$backendReadySeconds = 180
$expires = [DateTimeOffset]::Parse($window.acceptance_expires_at)
$runId = $window.run_id
$runDir = [IO.Path]::GetFullPath($window.run_directory)
$root = Split-Path -Parent $runDir
$binding = Join-Path $root "$decision.json"
$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$rootAcl = Get-Acl -LiteralPath $root
$drive = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($root))
if ($decision -cne 'D02-PROCESS-DEMO-1109-A2' -or $window.backend_readiness_seconds -ne $backendReadySeconds -or $expires -ne [DateTimeOffset]::Parse('2026-11-10T10:00:00Z') -or
    $identity.User.Value -cne $window.asset_custodians.runtime_identity.Substring(8) -or
    $rootAcl.Owner -cne $window.asset_custodians.storage_identity -or -not $rootAcl.AreAccessRulesProtected -or
    (Get-Item -LiteralPath $root).Attributes.HasFlag([IO.FileAttributes]::ReparsePoint) -or
    [DateTimeOffset]::UtcNow -ge $expires -or (Test-Path -LiteralPath $binding) -or
    (Test-Path -LiteralPath $runDir) -or $drive.AvailableFreeSpace -lt 2GB + 2MB) {
    throw 'D02 identity, isolated directory, expiry, single-use or disk preflight rejected.'
}
$artifacts = @{
    backend = (Resolve-Path -LiteralPath $BackendJar).Path
    bank = (Resolve-Path -LiteralPath $BankJar).Path
    agent = (Resolve-Path -LiteralPath (Join-Path $repo 'tmp/test/d02-next-frozen-1109-a1/agent.jar')).Path
}
$hashes = @{}
foreach ($key in $artifacts.Keys) {
    if (-not $artifacts[$key].StartsWith("$repo\", [StringComparison]::OrdinalIgnoreCase)) { throw 'Foreign artifact path.' }
    $hashes[$key] = Hash $artifacts[$key]
}
$artifactLockPath = Join-Path $repo 'docs/tests/observability/evidence/d02-next-window-1109-a2/artifacts.json'
if ((Resolve-Path -LiteralPath $ArtifactsManifest).Path -ne (Resolve-Path -LiteralPath $artifactLockPath).Path) {
    throw 'D02 requires the reviewed artifact manifest.'
}
$artifactLock = Get-Content -LiteralPath $artifactLockPath -Raw | ConvertFrom-Json -AsHashtable -DateKind String
if ($artifactLock.decision_sha256 -cne $windowSha -or $artifactLock.runner_sha256 -cne (Hash $PSCommandPath) -or
    $artifactLock.backend_readiness_seconds -ne $backendReadySeconds -or
    $artifactLock.shutdown_helper_sha256 -cne (Hash (Join-Path $PSScriptRoot 'trace-process-shutdown.ps1'))) {
    throw 'D02 launcher or decision pin mismatch.'
}
foreach ($key in $artifacts.Keys) {
    if ($hashes[$key] -cne $artifactLock.artifacts[$key].sha256 -or
        $artifacts[$key] -ne (Resolve-Path -LiteralPath $artifactLock.artifacts[$key].path).Path) {
        throw "D02 artifact pin mismatch for $key."
    }
}
foreach ($row in $artifactLock.frontend) {
    if ((Hash $row.path) -cne $row.sha256) { throw 'D02 frontend artifact pin mismatch.' }
}
foreach ($row in $artifactLock.skills) {
    if ((Hash (Join-Path $artifactLock.skills_root $row.path)) -cne $row.sha256) {
        throw 'D02 bank skills input pin mismatch.'
    }
}
$actualSkills = @(Get-ChildItem -LiteralPath $artifactLock.skills_root -Recurse -File)
if ($actualSkills.Count -ne $artifactLock.skills.Count -or
    $actualSkills.Where({ $_.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint) }).Count -ne 0) {
    throw 'D02 skills file set mismatch.'
}
if ((Hash $artifactLock.h2.path) -cne $artifactLock.h2.sha256) { throw 'D02 H2 dependency pin mismatch.' }
$browserScript = Join-Path $PSScriptRoot 'collect-trace-process-d02-browser.mjs'
$node = (Get-Command node.exe).Source
if ((Hash $browserScript) -cne $artifactLock.browser.helper_sha256 -or
    (Hash $artifactLock.browser.playwright_entry) -cne $artifactLock.browser.playwright_sha256) {
    throw 'D02 browser collector pin mismatch.'
}
$roles = @($window.model_roles.Keys)

$baseEnv = @{
    JAVA_TOOL_OPTIONS=$null; JDK_JAVA_OPTIONS=$null; _JAVA_OPTIONS=$null
    SPRING_APPLICATION_JSON=$null; SPRING_PROFILES_ACTIVE=$null
    SPRING_CONFIG_ADDITIONAL_LOCATION=$null; SPRING_CONFIG_IMPORT=$null
    SPRING_CONFIG_LOCATION=$null
}
foreach ($item in [Environment]::GetEnvironmentVariables().Keys) {
    if ($item -match '^(OTEL|MODELS?|SPRING|BANKING|TRANSFER|RAG|OBS|SERVER|MANAGEMENT|MEMORY|HTTP_PROXY|HTTPS_PROXY|ALL_PROXY|NO_PROXY)($|_)') {
        $baseEnv[$item] = $null
    }
}
$bankEnv = $baseEnv.Clone()
# Read only credential fields. The approved decision provides endpoint and model.
$credentialSource = if ($env:BANK_LOCAL_CONFIG) { $env:BANK_LOCAL_CONFIG } elseif (Test-Path (Join-Path $repo 'demo/mobile-bank-spring-ai/config/application-local.yml')) { Join-Path $repo 'demo/mobile-bank-spring-ai/config/application-local.yml' } else { Join-Path $repo 'config/application-local.yml' }
if ((Hash $credentialSource) -cne $artifactLock.credential_source_sha256) {
    throw 'D02 controlled credential source version mismatch.'
}
$role = ''
foreach ($line in [IO.File]::ReadLines($credentialSource)) {
    if ($line -match '^  ([a-z][a-z-]*):\s*(?:#.*)?$') {
        $role = $Matches[1].Replace('-','_').ToUpperInvariant()
    } elseif ($role -in $roles -and $line -match '^    api-key:\s*(.+?)\s*(?:\s+#.*)?$') {
        $credential = $Matches[1].Trim().Trim('"', "'")
        if ($credential -and $credential -notmatch '^\$\{') { $bankEnv[$role + '_API_KEY'] = $credential }
    }
}
$bankEnv['WEALTH_RECOMMEND_API_KEY'] = $bankEnv['WEALTH_INTERPRET_API_KEY']
foreach ($role in $roles) {
    if (-not $bankEnv[$role + '_API_KEY']) { throw "Local model credential is unavailable for $role." }
    $bankEnv[$role + '_BASE_URL'] = $window.model_roles[$role].endpoint
    $bankEnv[$role + '_MODEL'] = $window.model_roles[$role].model_id
}
$bankEnv['RAG_EMBEDDING_BASE_URL'] = 'http://127.0.0.1:1'
$bankEnv['RAG_EMBEDDING_MODEL'] = 'disabled-for-d02'
$bankEnv['RAG_EMBEDDING_API_KEY'] = 'disabled-for-d02'
$bankEnv['MODEL_THINKING_ENABLED'] = 'false'
$bankEnv['MODEL_WEALTH_RECOMMEND_THINKING'] = 'true'

if (-not $Run) {
    [pscustomobject]@{ status='PREFLIGHT_ONLY'; decision_id=$decision; window_sha256=$windowSha
        expires_utc=$expires.ToString('O'); run_id=$runId; run_directory=$runDir
        runtime_identity=$window.asset_custodians.runtime_identity; storage_identity=$rootAcl.Owner
        artifact_sha256=$hashes; model_roles=$window.model_roles; backend_readiness_seconds=$backendReadySeconds; binding_consumed=$false }
    return
}

function New-Json($Path, $Object) {
    $bytes = [Text.Encoding]::UTF8.GetBytes(($Object | ConvertTo-Json -Depth 18))
    $stream = [IO.File]::Open($Path, [IO.FileMode]::CreateNew)
    try { $stream.Write($bytes); $stream.Flush($true) } finally { $stream.Dispose() }
}
function Port {
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
    $listener.Server.ExclusiveAddressUse = $true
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
function Wait-Ready($Process, $Port, $Name, $Text, [int]$TimeoutSeconds) {
    $until = [DateTimeOffset]::UtcNow.AddSeconds($TimeoutSeconds)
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

New-Item -ItemType Directory -Path $runDir -ErrorAction Stop | Out-Null
$acl = Get-Acl -LiteralPath $runDir
$acl.SetAccessRuleProtection($true,$false)
$acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($identity.User,'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
Set-Acl -LiteralPath $runDir -AclObject $acl
if ((Get-Acl -LiteralPath $runDir).Owner -cne $window.asset_custodians.storage_identity) { throw 'D02 run directory owner mismatch.' }
[IO.File]::Copy($windowSource, (Join-Path $runDir 'window.json'), $false)
$evidence = Join-Path $runDir 'evidence'
New-Item -ItemType Directory -Path $evidence | Out-Null
New-Item -ItemType Directory -Path (Join-Path $runDir 'data') | Out-Null
New-Item -ItemType File -Path (Join-Path $runDir 'admission.lock') | Out-Null
Copy-Item -LiteralPath $artifactLock.skills_root -Destination (Join-Path $runDir 'skills') -Recurse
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
$cases = @(@{name=$window.scope.case;prompt=$window.synthetic_input.prompt})
$manifestCases = foreach ($case in $cases) {
    $case.trace_id = [guid]::NewGuid().ToString('N')
    $case.body = @{message=$case.prompt;userId=$window.synthetic_input.user_id;turnId="d02-$($case.name)"} | ConvertTo-Json -Compress
    $digest = [Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($case.body))
    @{name=$case.name; trace_id=$case.trace_id; account_source='SYNTHETIC_FIXTURE'; input_sha256=[Convert]::ToHexString($digest).ToLowerInvariant()}
}
$manifest = Join-Path $runDir 'data-manifest.json'
New-Json $manifest @{
    run_id=$runId; data_classification='SYNTHETIC_ONLY'; transport='LOOPBACK_ISOLATED'; cases=@($manifestCases)
    bank_source=$window.synthetic_input.provider; supplier='token.sensenova.cn'; artifacts=$artifacts; artifact_sha256=$hashes
    window_sha256=$windowSha; model_roles=$window.model_roles
}
$manifestSha = Hash $manifest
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
    $started = [DateTimeOffset]::UtcNow
    if ($started -ge $expires) { throw 'D02 expired before binding.' }
    $deadline = $started.AddHours(24)
    if ($deadline -gt $expires) { $deadline = $expires }
    $db = (Join-Path $runDir 'observability').Replace('\','/')
    $owner = (Get-Acl -LiteralPath $runDir).Owner
    $assets = $window.asset_custodians
    if ($assets.db_path -cne "$db.mv.db" -or $assets.source_artifact_paths -cne $evidence.Replace('\','/')) {
        throw 'D02 database or evidence directory does not match the decision.'
    }
    $baseline = (Get-ChildItem -LiteralPath $runDir -Recurse -File | Measure-Object Length -Sum).Sum
    if ($baseline -gt 256MB -or (Test-Path -LiteralPath "$db.mv.db")) { throw 'Isolated database baseline failed.' }
    $accepted = Join-Path $runDir 'acceptance.json'
    New-Json $accepted @{
        decision_id=$decision;decision='ACCEPTED_CONDITIONAL';activation_status='READY';run_id_binding=$runId
        started_at=$started.ToString('O');decided_at=$window.decided_at;review_due=$expires.ToString('O');window_sha256=$windowSha
        acceptance_expires_at=$expires.ToString('O');data_manifest_sha=$manifestSha
        risk_ids=$window.risk_ids;excluded=$window.excluded;acceptor_identity=$window.acceptor_identity
        evidence_ref=$window.evidence_ref;scope=$window.scope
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
    New-Json $binding @{run_id=$runId;started_at=$started.ToString('O');acceptance_record_sha=$acceptanceSha;window_sha256=$windowSha}
    $bankProcess = Start-Java 'bank' @(
        '-Dfile.encoding=UTF-8', '-Djava.net.useSystemProxies=false', "-javaagent:$($artifacts.agent)", '-jar', $artifacts.bank,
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
    Wait-Ready $bankProcess $bankPort 'bank' 'Started ' 75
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
    Wait-Ready $obsProcess $obsPort 'backend' 'trusted demo producer registered' $backendReadySeconds
    if ((Get-Content -LiteralPath $resources -Raw | ConvertFrom-Json).admission_reason -ne 'READY') { throw 'D02 runtime refused the bound resources.' }
    New-Json (Join-Path $evidence 'runtime.json') @{
        run_id=$runId;bank_pid=$bankProcess.Id;backend_pid=$obsProcess.Id;bank_port=$bankPort;backend_port=$obsPort
        bank_management_port=$bankOpsPort;backend_management_port=$opsPort
        database="$db.mv.db";artifact_sha256=$hashes;acceptance_record_sha=$acceptanceSha;data_manifest_sha=$manifestSha
        decision_id=$decision;window_sha256=$windowSha;model_roles=$window.model_roles;deadline=$deadline.ToString('O')
    }
    $session = Login $password
    $csrf = Invoke-RestMethod "$obs/api/v1/auth/csrf" -WebSession $session -NoProxy -TimeoutSec 10
    $change = @{
        Method='Post';WebSession=$session;NoProxy=$true;TimeoutSec=10;ContentType='application/json'
        Headers=@{'X-XSRF-TOKEN'=$csrf.data.token};Body=(@{oldPassword=$password;newPassword=$nextPassword} | ConvertTo-Json -Compress)
    }
    Invoke-RestMethod "$obs/api/v1/auth/change-password" @change | Out-Null
    $session = Login $nextPassword
    $casePassed = $false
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
                $detail = Invoke-WebRequest "$obs/api/v1/traces/$($case.trace_id)?systemKey=mbank-demo&includeProcess=true" -WebSession $session -NoProxy -TimeoutSec 8 -SkipHttpErrorCheck
                if ($detail.StatusCode -eq 200) {
                    $traceDetail = ($detail.Content | ConvertFrom-Json -Depth 100).data
                    $process = $traceDetail.processEvidence
                    $item.capture_state = $process.captureState
                    $item.reason_codes = @($process.reasonCodes)
                    $records = @($process.records | Where-Object { $_.recordKind -eq 'REASONING_OBSERVED' })
                    $item.records = @($records | ForEach-Object { @{
                        span_id=$_.spanId;record_id=$_.recordId;observed_fragments=$_.data.observed_fragments.value
                        content_state=$_.data.content_state.value;content_source=$_.data.content_source.value
                    } })
                    $item.no_store = [bool]($detail.Headers['Cache-Control'] -match 'no-store')
                    $aRecords = @($process.records | Where-Object { $_.sourceChannel -in @('SPRING_TOOL','SPRING_RULE') })
                    $item.a_records = @($aRecords | ForEach-Object {
                        @{span_id=$_.spanId;invocation_id=$_.invocationId;record_id=$_.recordId;kind=$_.recordKind
                          cause_record_id=$_.causeRecordId;tool=$_.data.name.value;branch=$_.actual.value;appended=$_.data.output_count.value}
                    })
                    $starts = @($aRecords | Where-Object recordKind -eq 'TOOL_STARTED')
                    $completed = @($aRecords | Where-Object recordKind -eq 'TOOL_COMPLETED')
                    $failed = @($aRecords | Where-Object recordKind -eq 'TOOL_FAILED')
                    $rules = @($aRecords | Where-Object ruleId -eq 'SAA_RISK_BRANCH')
                    $joined = $rules.Count -gt 0 -and $rules.Count -eq $starts.Count -and $completed.Count -eq $starts.Count -and -not $failed.Count
                    $seen = @{}
                    foreach ($rule in $rules) {
                        $start = @($starts | Where-Object { $_.recordId -eq $rule.causeRecordId -and
                            $_.spanId -eq $rule.spanId -and $_.invocationId -eq $rule.invocationId })
                        $done = @($completed | Where-Object { $_.spanId -eq $rule.spanId -and $_.invocationId -eq $rule.invocationId })
                        if ($start.Count -ne 1 -or $done.Count -ne 1 -or
                            $start[0].data.name.value -ne 'query_products' -or $done[0].data.name.value -ne 'query_products' -or
                            $seen.ContainsKey($rule.invocationId) -or
                            $rule.recordKind -ne 'RULE_EVALUATED' -or $rule.result -ne 'BRANCH_TAKEN' -or
                            $rule.actual.value -ne '稳健' -or $rule.data.output_count.value -notmatch '^\d+$') { $joined = $false }
                        $seen[$rule.invocationId] = $true
                    }
                    $item.status = 'TRACE_READ'
                    if ($joined -and $item.no_store -and $traceDetail.traceId -ceq $case.trace_id -and
                        $traceDetail.systemKey -ceq 'mbank-demo' -and $item.capture_state -eq 'CAPTURED' -and
                        $types -contains 'CHUNK' -and @($types | Where-Object { $_ -eq 'COMPLETE' }).Count -eq 1 -and
                        $types -notcontains 'ERROR') {
                        $casePassed = $true
                        $item.status = 'API_FACTS_MATCHED'
                        break
                    }
                }
                Start-Sleep -Milliseconds 500
            }
        } catch {
            $item.status = 'RUN_FAILED'
            $item.error_type = $_.Exception.GetType().Name
        }
    }
    New-Json (Join-Path $evidence 'cases.json') @($results.ToArray())
    if (-not $casePassed) { throw 'D02 same-trace authenticated API and tool/rule evidence did not reconcile.' }
    $control = Join-Path $runDir ('browser-control-' + [guid]::NewGuid().ToString('N') + '.json')
    $controlCreated = $false
    try {
        $expectedRows = @($item.a_records | Where-Object kind -eq 'RULE_EVALUATED' |
            ForEach-Object { "$($_.branch):$($_.appended)" } | Sort-Object)
        $browserInput = @{run_id=$runId;trace=$item.trace_id;backend=$obs;system_key='mbank-demo'
            username='d02-observer';password=$nextPassword;expected_rows=$expectedRows
            frontend_root=$artifactLock.frontend_root;evidence=$evidence}
        $browserInput | ConvertTo-Json -Depth 18 -Compress |
            & python -I -B (Join-Path $PSScriptRoot 'private_local_file.py') $control
        if ($LASTEXITCODE -ne 0) { throw 'D02 private browser handoff failed.' }
        $controlCreated = $true
        if ([DateTimeOffset]::UtcNow.AddMinutes(5) -ge $deadline) { throw 'D02 has insufficient time for browser collection.' }
        & $node $browserScript $control $artifactLock.browser.playwright_entry
        $browserExit = $LASTEXITCODE
        $browserPath = Join-Path $evidence 'browser-result.json'
        if ($browserExit -ne 0 -or -not (Test-Path -LiteralPath $browserPath)) { throw 'D02 authenticated browser collector failed.' }
        $browser = Get-Content -LiteralPath $browserPath -Raw | ConvertFrom-Json -AsHashtable
        if ($browser.run_id -cne $runId -or $browser.trace -cne $item.trace_id -or $browser.status -cne 'PASS' -or
            $browser.login_http -ne 200 -or $browser.authenticated_process_http -ne 200 -or -not $browser.no_store -or
            (@($browser.rows | Sort-Object) -join '|') -cne ($expectedRows -join '|') -or
            (Hash (Join-Path $evidence 'browser-aria.yml')) -cne $browser.dom_sha256 -or
            (Hash (Join-Path $evidence 'browser-trace.png')) -cne $browser.screenshot_sha256) {
            throw 'D02 same-trace browser evidence does not match the API facts.'
        }
    } finally {
        if ($controlCreated) { [IO.File]::Delete($control) }
    }
} finally {
    $bankStop = Stop-TraceProcessOwned -Process $bankProcess -Ports @($bankPort,$bankOpsPort) -ShutdownPort $bankOpsPort
    $basic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("d02-ops:$opsPassword"))
    $backendStop = Stop-TraceProcessOwned -Process $obsProcess -Ports @($obsPort,$opsPort) -ShutdownPort $opsPort -Headers @{Authorization="Basic $basic"}
    $clean = ($bankStop.action -eq 'GRACEFUL' -and $backendStop.action -eq 'GRACEFUL' -and
        $bankStop.listeners_after.Count -eq 0 -and $backendStop.listeners_after.Count -eq 0)
    $dbFile = Join-Path $runDir 'observability.mv.db'
    $cold = [ordered]@{status='NOT_RUN'}
    if ($bankStop.exited -and $backendStop.exited -and $bankStop.listeners_after.Count -eq 0 -and
        $backendStop.listeners_after.Count -eq 0 -and (Test-Path -LiteralPath $dbFile) -and $results.Count -eq 1) {
        try {
            $h2 = $artifactLock.h2.path
            if ((Hash $h2) -cne $artifactLock.h2.sha256) { throw 'D02 H2 dependency pin mismatch.' }
            $cold.trace = $results[0].trace_id
            if ($cold.trace -cnotmatch '^[0-9a-f]{32}$') { throw 'Invalid D02 cold-read trace ID.' }
            $cold.db_sha256_before = Hash $dbFile
            $expectedSpans = @($results[0].a_records | Where-Object kind -eq 'RULE_EVALUATED' |
                ForEach-Object span_id | Sort-Object -Unique)
            if (-not $expectedSpans.Count -or @($expectedSpans | Where-Object { $_ -cnotmatch '^[0-9a-f]{16}$' }).Count) {
                throw 'D02 cold-read tool Span set is missing or invalid.'
            }
            $idList = ($expectedSpans | ForEach-Object { "'$_'" }) -join ','
            $cold.expected_tool_spans = $expectedSpans
            $sql = "select count(distinct span_id) as matched from spans where trace_id='$($cold.trace)' and span_id in ($idList) and attributes like '%obs.process.%';"
            $coldOutput = & (Get-Command java.exe).Source '-cp' $h2 'org.h2.tools.Shell' '-url' "jdbc:h2:file:$db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE;ACCESS_MODE_DATA=r" '-user' 'sa' '-password' '' '-sql' $sql
            $cold.exit_code = $LASTEXITCODE
            $cold.db_sha256_after = Hash $dbFile
            $rows = @($coldOutput | Where-Object { $_ -match '^\s*[1-9]\d*\s*$' })
            if ($rows.Count -eq 1) { $cold.matched_process_spans = [int]$rows[0].Trim() }
            $cold.status = if ($cold.exit_code -eq 0 -and $cold.matched_process_spans -eq $expectedSpans.Count -and
                $cold.db_sha256_before -ceq $cold.db_sha256_after) { 'PASS' } else { 'FAIL' }
        } catch {
            $cold.status = 'FAIL'
            $cold.error_type = $_.Exception.GetType().Name
        }
    }
    $shutdownFile = Join-Path $evidence 'shutdown.json'
    New-Json $shutdownFile @{
        run_id=$runId;shutdown_clean=$clean;bank=$bankStop;backend=$backendStop;cold_read=$cold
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
if (-not $clean -or $cold.status -ne 'PASS') { throw 'D02 closeout requires review. See shutdown and terminal ledger.' }
