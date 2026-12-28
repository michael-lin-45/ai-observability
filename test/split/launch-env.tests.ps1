param([switch]$Child)
$ErrorActionPreference = 'Stop'
if ($Child) {
    $v = [Environment]::GetEnvironmentVariable('WP104_LAUNCH_TEST')
    if (!$v -or [Environment]::CommandLine.Contains($v)) { exit 3 }
    [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($v)))
    exit 0
}
$dev = Join-Path $PSScriptRoot '../../scripts/dev'
$errors = $null
$tokens = $null
$ast = [Management.Automation.Language.Parser]::ParseFile((Resolve-Path "$dev/start-all.ps1").Path, [ref]$tokens, [ref]$errors)
if ($errors.Count) { throw 'Invalid PowerShell launcher' }
foreach ($name in 'start-all.ps1','start-all.sh') {
    $text = [IO.File]::ReadAllText((Join-Path $dev $name))
    if ($text -match '--(?:workflow\.bank\.(?:model\.api-key|ingest-token|shared-rag-token)|bank\.shared-rag\.token)(?:=|\s)') {
        throw "Unexpected command-line credential in $name"
    }
    foreach ($field in 'BANK_SHARED_RAG_TOKEN','WORKFLOW_BANK_SHARED_RAG_TOKEN','WORKFLOW_BANK_INGEST_TOKEN','WORKFLOW_BANK_MODEL_API_KEY') {
        if ($text -cnotmatch ("\b" + $field + '\s*=')) { throw "Missing child environment field in $name" }
    }
}
# Resolve all common signals on a non-default port without launching the applications.
$profileDef = $ast.Find({param($node) $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq 'Get-ObservationEnvironment'}, $true)
. ([scriptblock]::Create($profileDef.Extent.Text.Replace('$PSScriptRoot', '$dev')))
$OtelPort = 39118
foreach ($role in 'spring','jw','rag') {
    $settings = Get-ObservationEnvironment $role
    foreach ($signal in 'LOGS','METRICS','TRACES') {
        if ($settings["OTEL_${signal}_EXPORTER"] -ne 'otlp') { throw "Missing $role $signal" }
    }
    if ($settings.OTEL_EXPORTER_OTLP_ENDPOINT -ne "http://127.0.0.1:$OtelPort") { throw 'Wrong collector' }
    if ($role -eq 'jw' -and $settings.OTEL_EXPORTER_OTLP_LOGS_ENDPOINT -ne "http://127.0.0.1:$OtelPort/v1/logs") {
        throw 'Wrong workflow log endpoint'
    }
}
# Only load the launcher function. Do not start the joint development stack.
$goDef = $ast.Find({param($node) $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq 'Go'}, $true)
. ([scriptblock]::Create($goDef.Extent.Text))
$script:Started = @()
$temp = Join-Path ([IO.Path]::GetTempPath()) ('wp104-check-' + [guid]::NewGuid().ToString('N'))
$priorValue = $env:WP104_LAUNCH_TEST
try {
    $null = New-Item -ItemType Directory -Path $temp
    $PidDir = $LogDir = $temp
    $EmptyIn = Join-Path $temp 'empty.txt'
    [IO.File]::WriteAllText($EmptyIn,'')
    $sample = [guid]::NewGuid().ToString('N') + ' +!%'
    $expected = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($sample)))
    $env:WP104_LAUNCH_TEST = 'parent'
    $extra = @{ WP104_LAUNCH_TEST = $sample }
    Go 'probe' ([Environment]::ProcessPath) @('-NoProfile','-File',('"' + $PSCommandPath + '"'),'-Child') $temp $extra
    if ($env:WP104_LAUNCH_TEST -cne 'parent') { throw 'Parent environment changed' }
    # Output may become visible before pwsh closes its inherited handles.
    $probeId = [int][IO.File]::ReadAllText((Join-Path $temp 'probe.pid'))
    $probe = Get-Process -Id $probeId -ErrorAction SilentlyContinue
    if ($probe -and !$probe.WaitForExit(30000)) { throw 'Child did not exit within 30 seconds' }
    $outputFile = Join-Path $temp 'probe.out.log'
    for ($n = 0; $n -lt 100 -and [IO.File]::ReadAllText($outputFile).Trim() -cne $expected; $n++) {
        Start-Sleep -Milliseconds 100
    }
    if ([IO.File]::ReadAllText($outputFile).Trim() -cne $expected) { throw 'Child inheritance check failed' }
    $failed = $false
    try { Go 'missing' (Join-Path $temp 'missing.exe') @('fail') $temp $extra } catch { $failed = $true }
    if (!$failed -or $env:WP104_LAUNCH_TEST -cne 'parent') { throw 'Failed launch did not restore parent' }
    'PASS child process, command line and cleanup'
} finally {
    [Environment]::SetEnvironmentVariable('WP104_LAUNCH_TEST',$priorValue)
    if (Test-Path -LiteralPath $temp) {
        for ($attempt = 0; $attempt -lt 50; $attempt++) {
            foreach ($file in 'empty.txt','probe.pid','probe.out.log','probe.err.log','missing.out.log','missing.err.log') {
                Remove-Item -LiteralPath (Join-Path $temp $file) -Force -ErrorAction SilentlyContinue
            }
            try { [IO.Directory]::Delete($temp); break }
            catch [IO.IOException] {
                if ($attempt -eq 49) { throw }
                Start-Sleep -Milliseconds 100
            }
        }
    }
}
