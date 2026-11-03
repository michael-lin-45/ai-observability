# Direct contract tests for the P06 span-layer launcher.
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$launchLib = Join-Path $repo 'test/observability/p06_span_layer_launch.ps1'
. $launchLib

$java = (Get-Command java).Source
$javac = Join-Path (Split-Path -Parent $java) 'javac.exe'
$collector = Join-Path $repo 'observability/otelcol-contrib.exe'
$yaml = Join-Path $repo 'test/observability/fixtures/native-span-layers-collector.yaml'
$proto = 'D:/GitHub/closures/r37-observation-1102-cache/repository/com/google/protobuf/protobuf-java/4.33.2/protobuf-java-4.33.2.jar'
$otlp = 'D:/GitHub/closures/r37-observation-1102-cache/repository/io/opentelemetry/proto/opentelemetry-proto/1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar'
$token = 'REDACTED_WP104'
$downstream = 'http://127.0.0.1:9'

$parent = 'D:/GitHub/closures/r37-closure70-1103-cache/p06-launch-1103'
if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
$root = Join-Path $parent ('direct-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null

$started = Get-Date
$cases = New-Object System.Collections.Generic.List[object]
$fixtures = New-Object System.Collections.Generic.List[object]
$failed = $false
$listener = $null
$listenerRecord = $null

function Add-Case {
  param([string]$Id, [string]$Status, [string]$Detail)
  $script:cases.Add([pscustomobject]@{ id = $Id; status = $Status; detail = $Detail }) | Out-Null
  Write-Output ("{0} {1} {2}" -f $Status, $Id, $Detail)
  if ($Status -eq 'FAIL') { $script:failed = $true }
}

function Test-Alive {
  param([int]$ProcessId)
  $null -ne (Get-Process -Id $ProcessId -ErrorAction SilentlyContinue)
}

function Start-Sleeper {
  param([string]$Directory)
  Start-Process -FilePath 'pwsh' -PassThru -WindowStyle Hidden -WorkingDirectory $Directory -ArgumentList @(
    '-NoProfile', '-Command', 'Start-Sleep -Seconds 180'
  )
}

function Test-FixedPortsFree {
  foreach ($port in @(19319, 19321)) {
    $owners = @(Get-P06ListenOwners -Port $port)
    if ($owners.Count -gt 0) { return $false }
  }
  return $true
}

function New-FreePort {
  $probe = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
  $probe.Start()
  $port = ([System.Net.IPEndPoint]$probe.LocalEndpoint).Port
  $probe.Stop()
  return $port
}

$classes = Join-Path $root 'tapclasses'
New-Item -ItemType Directory -Path $classes | Out-Null
& $javac -encoding UTF-8 -cp ($proto + ';' + $otlp) -d $classes (Join-Path $repo 'test/observability/OtlpTraceTap.java')
$compileExit = $LASTEXITCODE
$selfOut = Join-Path $root 'selftest.txt'
$selfErr = Join-Path $root 'selftest.err'
$self = Start-Process -FilePath $java -PassThru -Wait -WindowStyle Hidden `
  -ArgumentList @('-cp', ($classes + ';' + $proto + ';' + $otlp), 'OtlpTraceTap', '--selftest') `
  -RedirectStandardOutput $selfOut -RedirectStandardError $selfErr
$selfText = [System.IO.File]::ReadAllText($selfOut)
$ok10 = $compileExit -eq 0 -and $self.ExitCode -eq 0 -and $selfText.Contains('selftest ledgerLines=')
Add-Case -Id 'P06-LAUNCH-10' -Status $(if ($ok10) { 'PASS' } else { 'FAIL' }) -Detail ("compile={0} selftest={1}" -f $compileExit, $self.ExitCode)
$classPath = $classes + ';' + $proto + ';' + $otlp
$portsFree = Test-FixedPortsFree

try {
  $missing = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'missing-exe') -AllowedRoot $root `
    -ExportTapPort 39111 -IngestTapPort 39112 -IngestDownstream $downstream -CollectorConfig $yaml `
    -CollectorExe (Join-Path $root 'missing-collector.exe') -JavaExe $java -ClassPath $classPath `
    -WorkingDirectory $repo -IngestToken $token
  $empty = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'empty-token') -AllowedRoot $root `
    -ExportTapPort 39113 -IngestTapPort 39114 -IngestDownstream $downstream -CollectorConfig $yaml `
    -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken ''
  $ok01 = $missing.Verdict -eq 'RED' -and $missing.Reason -eq 'missing-input' -and -not (Test-Path (Join-Path $root 'missing-exe')) `
    -and $empty.Verdict -eq 'RED' -and $empty.Reason -eq 'missing-input' -and -not (Test-Path (Join-Path $root 'empty-token'))
  Add-Case -Id 'P06-LAUNCH-01' -Status $(if ($ok01) { 'PASS' } else { 'FAIL' }) -Detail ("missing={0}/{1} empty={2}/{3}" -f $missing.Verdict, $missing.Reason, $empty.Verdict, $empty.Reason)

  $badYaml = Join-Path $root 'collector-bad.yaml'
  $yamlText = [System.IO.File]::ReadAllText($yaml).Replace('127.0.0.1:19319', '127.0.0.1:1')
  [System.IO.File]::WriteAllText($badYaml, $yamlText)
  $bad = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'bad-config') -AllowedRoot $root `
    -ExportTapPort 39115 -IngestTapPort 39116 -IngestDownstream $downstream -CollectorConfig $badYaml `
    -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token
  $ok02 = $bad.Verdict -eq 'RED' -and $bad.Reason -eq 'collector-config-unexpected' -and -not (Test-Path (Join-Path $root 'bad-config'))
  Add-Case -Id 'P06-LAUNCH-02' -Status $(if ($ok02) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1}" -f $bad.Verdict, $bad.Reason)

  $collision = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'collision') -AllowedRoot $root `
    -ExportTapPort 19319 -IngestTapPort 39117 -IngestDownstream $downstream -CollectorConfig $yaml `
    -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token
  $ok03 = $collision.Verdict -eq 'RED' -and $collision.Reason -eq 'port-collision' -and -not (Test-Path (Join-Path $root 'collision'))
  Add-Case -Id 'P06-LAUNCH-03' -Status $(if ($ok03) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1}" -f $collision.Verdict, $collision.Reason)

  $listenerScript = Join-Path $root 'loopback-listener.ps1'
  @(
    'param([Parameter(Mandatory)][string]$ReadyFile)'
    '$listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)'
    '$listener.Start()'
    '$port = ([System.Net.IPEndPoint]$listener.LocalEndpoint).Port'
    '[System.IO.File]::WriteAllText($ReadyFile, [string]$port)'
    'while ($true) { Start-Sleep -Seconds 2 }'
  ) | Set-Content -LiteralPath $listenerScript -Encoding ascii
  $readyFile = Join-Path $root 'listener-port.txt'
  $listener = Start-Process -FilePath 'pwsh' -PassThru -WindowStyle Hidden -ArgumentList @(
    '-NoProfile', '-File', $listenerScript, '-ReadyFile', $readyFile
  )
  $deadline = (Get-Date).AddSeconds(10)
  while (-not (Test-Path -LiteralPath $readyFile) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 100 }
  if (-not (Test-Path -LiteralPath $readyFile)) { throw 'listener did not publish a port' }
  $occupiedPort = [int]([System.IO.File]::ReadAllText($readyFile).Trim())
  $seen = $false
  $deadline = (Get-Date).AddSeconds(10)
  while ((Get-Date) -lt $deadline) {
    $owners = @(Get-P06ListenOwners -Port $occupiedPort)
    if ($owners -contains $listener.Id) { $seen = $true; break }
    Start-Sleep -Milliseconds 100
  }
  if (-not $seen) { throw "listener pid $($listener.Id) is not visible on $occupiedPort" }
  $registeredListener = Register-P06StartedProcess -Process $listener -Name 'fixture-listener'
  if ($registeredListener.Verdict -ne 'PASS') { throw $registeredListener.Detail }
  $listenerRecord = $registeredListener.Records[0]
  $ingestPort = New-FreePort
  $occupied = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'occupied') -AllowedRoot $root `
    -ExportTapPort $occupiedPort -IngestTapPort $ingestPort -IngestDownstream $downstream -CollectorConfig $yaml `
    -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token
  $ok04 = $occupied.Verdict -eq 'RED' -and $occupied.Reason -eq 'port-occupied' `
    -and (@($occupied.Owners) -contains $listener.Id) -and (Test-Alive -ProcessId $listener.Id) `
    -and -not (Test-Path (Join-Path $root 'occupied'))
  Add-Case -Id 'P06-LAUNCH-04' -Status $(if ($ok04) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1} owners={2}" -f $occupied.Verdict, $occupied.Reason, ($occupied.Owners -join ','))

  $dir05 = Join-Path $root 'existing'
  New-Item -ItemType Directory -Path $dir05 | Out-Null
  $keep = Join-Path $dir05 'keep.txt'
  [System.IO.File]::WriteAllText($keep, 'original-bytes')
  $hashBefore = (Get-FileHash -Algorithm SHA256 -LiteralPath $keep).Hash
  $existing = Invoke-P06SpanLayerLaunch -RunDirectory $dir05 -AllowedRoot $root `
    -ExportTapPort (New-FreePort) -IngestTapPort (New-FreePort) -IngestDownstream $downstream -CollectorConfig $yaml `
    -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token
  $hashAfter = (Get-FileHash -Algorithm SHA256 -LiteralPath $keep).Hash
  if (-not $portsFree) {
    $ok05 = $existing.Verdict -eq 'RED' -and $existing.Reason -eq 'port-occupied' -and $hashBefore -eq $hashAfter
    Add-Case -Id 'P06-LAUNCH-05' -Status $(if ($ok05) { 'BLOCKED' } else { 'FAIL' }) -Detail ("fixed ports busy verdict={0} reason={1}" -f $existing.Verdict, $existing.Reason)
  } else {
    $ok05 = $existing.Verdict -eq 'RED' -and $existing.Reason -eq 'path-exists' -and $hashBefore -eq $hashAfter `
      -and -not (Test-Path (Join-Path $dir05 'evidence-marker.txt'))
    Add-Case -Id 'P06-LAUNCH-05' -Status $(if ($ok05) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1} hashSame={2}" -f $existing.Verdict, $existing.Reason, ($hashBefore -eq $hashAfter))
  }

  if (-not $portsFree) {
    Add-Case -Id 'P06-LAUNCH-06' -Status 'BLOCKED' -Detail '19319 or 19321 already has a listener'
    Add-Case -Id 'P06-LAUNCH-07' -Status 'BLOCKED' -Detail '19319 or 19321 already has a listener'
  } else {
    $script:collectorTokenMatched = $false
    $started06 = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'stub-ok') -AllowedRoot $root `
      -ExportTapPort (New-FreePort) -IngestTapPort (New-FreePort) -IngestDownstream $downstream -CollectorConfig $yaml `
      -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token -StartAction {
        param($Spec)
        if ($Spec.Name -eq 'collector' -and $Spec.Environment['OBS_E2E_INGEST_TOKEN'] -eq $token) {
          $script:collectorTokenMatched = $true
        }
        Start-Sleeper -Directory $repo
      }
    foreach ($record in @($started06.Records)) {
      if ($record.Pid -and (Test-Alive -ProcessId ([int]$record.Pid))) { $fixtures.Add($record) | Out-Null }
    }
    $ownerFile = Join-Path $root 'stub-ok/ownership.json'
    $ownerText = if (Test-Path -LiteralPath $ownerFile) { [System.IO.File]::ReadAllText($ownerFile) } else { '' }
    $planBits = New-Object System.Collections.Generic.List[string]
    foreach ($item in @($started06.Plan)) {
      $planBits.Add([string]$item.Name) | Out-Null
      foreach ($argument in $item.Arguments) { $planBits.Add([string]$argument) | Out-Null }
      foreach ($name in $item.EnvironmentNames) { $planBits.Add([string]$name) | Out-Null }
    }
    $planText = $planBits -join "`n"
    $ok06 = $started06.Verdict -eq 'PASS' -and @($started06.Records).Count -eq 3 -and $script:collectorTokenMatched `
      -and $ownerText -notlike "*$token*" -and $planText -notlike "*$token*" -and (Test-Alive -ProcessId $listener.Id)
    Add-Case -Id 'P06-LAUNCH-06' -Status $(if ($ok06) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} records={1} tokenMatched={2}" -f $started06.Verdict, @($started06.Records).Count, $script:collectorTokenMatched)

    $exitCmd = Join-Path $root 'exit-now.cmd'
    Set-Content -LiteralPath $exitCmd -Encoding ascii -Value '@exit /b 7'
    $defaultLaunch = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'default-fail') -AllowedRoot $root `
      -ExportTapPort (New-FreePort) -IngestTapPort (New-FreePort) -IngestDownstream $downstream -CollectorConfig $yaml `
      -CollectorExe $exitCmd -JavaExe $exitCmd -ClassPath $classPath `
      -WorkingDirectory $repo -IngestToken $token
    foreach ($record in @($defaultLaunch.Records)) {
      if ($record.Pid -and (Test-Alive -ProcessId ([int]$record.Pid))) { $fixtures.Add($record) | Out-Null }
    }
    $tokenLeft = [string][System.Environment]::GetEnvironmentVariable('OBS_E2E_INGEST_TOKEN', 'Process')
    $ok07 = $defaultLaunch.Verdict -eq 'RED' -and $defaultLaunch.Reason -eq 'startup-failed' `
      -and $tokenLeft -ne $token -and (Test-Path (Join-Path $root 'default-fail/evidence-marker.txt'))
    Add-Case -Id 'P06-LAUNCH-07' -Status $(if ($ok07) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1} detail={2}" -f $defaultLaunch.Verdict, $defaultLaunch.Reason, $defaultLaunch.Detail)
  }

  $source = [System.IO.File]::ReadAllText($launchLib)
  $ok08 = $source -notmatch 'Remove-Item' -and $source -notmatch 'taskkill' -and $source -notmatch 'Get-NetTCPConnection' -and $source -notmatch 'Stop-Process'
  Add-Case -Id 'P06-LAUNCH-08' -Status $(if ($ok08) { 'PASS' } else { 'FAIL' }) -Detail 'source constraints'

  $directOut = Join-Path $root 'direct-exec.txt'
  $direct = Start-Process -FilePath 'pwsh' -PassThru -Wait -WindowStyle Hidden `
    -RedirectStandardOutput $directOut -RedirectStandardError (Join-Path $root 'direct-exec.err') `
    -ArgumentList @('-NoProfile', '-File', $launchLib)
  $directText = [System.IO.File]::ReadAllText($directOut)
  $ok09 = $direct.ExitCode -eq 2 -and $directText.Contains('is a library')
  Add-Case -Id 'P06-LAUNCH-09' -Status $(if ($ok09) { 'PASS' } else { 'FAIL' }) -Detail ("exit={0}" -f $direct.ExitCode)
} catch {
  $script:failed = $true
  Add-Case -Id 'HARNESS' -Status 'FAIL' -Detail $_.Exception.Message
} finally {
  if ($listenerRecord) { $fixtures.Add($listenerRecord) | Out-Null }
  if ($fixtures.Count -gt 0) { Invoke-P06OwnedCleanup -Records @($fixtures.ToArray()) | Out-Null }
  if ($listener -and -not $listener.HasExited) {
    try { Stop-P06HeldProcess -Process $listener -ExpectedPid ([int]$listener.Id) } catch { }
  }
  $elapsed = [math]::Round(((Get-Date) - $started).TotalSeconds, 3)
  $caseRows = New-Object System.Collections.Generic.List[object]
  for ($index = 0; $index -lt $cases.Count; $index++) {
    $case = $cases[$index]
    $caseRows.Add([pscustomobject]@{ id = [string]$case.id; status = [string]$case.status; detail = [string]$case.detail }) | Out-Null
  }
  $summary = [pscustomobject]@{
    runDirectory = [string]$root
    elapsedSeconds = $elapsed
    failed = [bool]$failed
    fixedPortsFree = [bool]$portsFree
    protobufSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $proto).Hash
    otlpProtoSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $otlp).Hash
    cases = $caseRows.ToArray()
  }
  $json = ConvertTo-Json -InputObject $summary -Depth 6
  [System.IO.File]::WriteAllText((Join-Path $root 'direct-result.json'), $json, [System.Text.UTF8Encoding]::new($false))
  Write-Output "RUN_DIRECTORY=$root"
  Write-Output "ELAPSED_SECONDS=$elapsed"
}

if ($failed) { exit 1 }
exit 0
