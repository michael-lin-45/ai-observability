# Direct contract tests for the P06 span-layer launcher.
param([string]$OutputRoot = '')
$ErrorActionPreference = 'Stop'
. $PROFILE

$repo = 'D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102'
$pwshPath = (Get-Process -Id $PID).Path
$launchLib = Join-Path $repo 'test/observability/p06_span_layer_launch.ps1'
. $launchLib

$java = (Get-Command java).Source
$javac = Join-Path (Split-Path -Parent $java) 'javac.exe'
$collector = Join-Path $repo 'observability/otelcol-contrib.exe'
$yaml = Join-Path $repo 'test/observability/fixtures/native-span-layers-collector.yaml'
$proto = 'D:/GitHub/closures/r37-observation-1102-cache/repository/com/google/protobuf/protobuf-java/4.33.2/protobuf-java-4.33.2.jar'
$otlp = 'D:/GitHub/closures/r37-observation-1102-cache/repository/io/opentelemetry/proto/opentelemetry-proto/1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar'
$token = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
$downstream = 'http://127.0.0.1:9'

$parent = if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
  Join-Path $repo 'tmp/test/p06-launch'
} else {
  $OutputRoot
}
if (-not (Test-Path -LiteralPath $parent)) { New-Item -ItemType Directory -Path $parent | Out-Null }
$root = Join-Path $parent ('direct-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $root) { throw "refusing to reuse existing output: $root" }
New-Item -ItemType Directory -Path $root | Out-Null

$started = Get-Date
$cases = New-Object System.Collections.Generic.List[object]
$fixtures = New-Object System.Collections.Generic.List[object]
$failed = $false
$blocked = 0
$undecided = 0
$listener = $null
$listenerRecord = $null
$runLocks = New-Object System.Collections.Generic.List[object]

function Add-Case {
  param([string]$Id, [string]$Status, [string]$Detail)
  $script:cases.Add([pscustomobject]@{ id = $Id; status = $Status; detail = $Detail }) | Out-Null
  Write-Output ("{0} {1} {2}" -f $Status, $Id, $Detail)
  if ($Status -eq 'FAIL') { $script:failed = $true }
  elseif ($Status -eq 'BLOCKED') { $script:blocked++ }
  elseif ($Status -eq 'UNDECIDED') { $script:undecided++ }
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

function Start-ForeignListener {
  param([int]$Port, [string]$ReadyFile, [string]$ScriptPath)
  $proc = Start-Process -FilePath $pwshPath -PassThru -WindowStyle Hidden -ArgumentList @(
    '-NoProfile', '-File', $ScriptPath, '-Port', "$Port", '-ReadyFile', $ReadyFile
  )
  $deadline = (Get-Date).AddSeconds(45)
  while ((Get-Date) -lt $deadline) {
    $owners = @(Get-P06ListenOwners -Port $Port)
    if ($owners -contains [int]$proc.Id) { return $proc }
    $proc.Refresh()
    if ($proc.HasExited) { break }
    Start-Sleep -Milliseconds 100
  }
  throw ("foreign listener pid {0} did not take port {1}" -f $proc.Id, $Port)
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
  $deadline = (Get-Date).AddSeconds(45)
  while (-not (Test-Path -LiteralPath $readyFile) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 100 }
  if (-not (Test-Path -LiteralPath $readyFile)) { throw 'listener did not publish a port' }
  $occupiedPort = [int]([System.IO.File]::ReadAllText($readyFile).Trim())
  $seen = $false
  $deadline = (Get-Date).AddSeconds(45)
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
    Add-Case -Id 'P06-LAUNCH-12' -Status 'BLOCKED' -Detail '19319 or 19321 already has a listener'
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
    if ($started06.Lock) { $runLocks.Add($started06.Lock) }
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

    # P06-LAUNCH-12 a failure in the second layer recycles the first layer.
    $injected12 = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'startup-fail') -AllowedRoot $root `
      -ExportTapPort (New-FreePort) -IngestTapPort (New-FreePort) -IngestDownstream $downstream -CollectorConfig $yaml `
      -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token -StartAction {
        param($Spec)
        if ($Spec.Name -eq 'ingest-tap') { throw 'injected-second-layer-failure' }
        Start-Sleeper -Directory $repo
      }
    foreach ($record in @($injected12.Records)) {
      if ($record.Pid -and (Test-Alive -ProcessId ([int]$record.Pid))) { $fixtures.Add($record) | Out-Null }
    }
    $alive12 = @($injected12.Records | Where-Object { Test-Alive -ProcessId ([int]$_.Pid) })
    $green12 = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'startup-green') -AllowedRoot $root `
      -ExportTapPort (New-FreePort) -IngestTapPort (New-FreePort) -IngestDownstream $downstream -CollectorConfig $yaml `
      -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token -StartAction {
        param($Spec) Start-Sleeper -Directory $repo
      }
    foreach ($record in @($green12.Records)) {
      if ($record.Pid -and (Test-Alive -ProcessId ([int]$record.Pid))) { $fixtures.Add($record) | Out-Null }
    }
    $greenCleanup12 = Invoke-P06OwnedCleanup -Records @($green12.Records)
    if ($green12.Lock) { $runLocks.Add($green12.Lock) }
    $ok12 = $injected12.Verdict -eq 'RED' -and $injected12.Reason -eq 'startup-failed' `
      -and @($injected12.Records).Count -ge 1 -and $alive12.Count -eq 0 `
      -and (Test-Path -LiteralPath (Join-Path $root 'startup-fail/evidence-marker.txt')) `
      -and -not (Test-Path -LiteralPath (Join-Path $root 'startup-fail/ownership.json')) `
      -and (Test-Alive -ProcessId $listener.Id) `
      -and $green12.Verdict -eq 'PASS' -and $greenCleanup12.Verdict -eq 'PASS'
    Add-Case -Id 'P06-LAUNCH-12' -Status $(if ($ok12) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1} records={2} aliveAfter={3} green={4}" -f $injected12.Verdict, $injected12.Reason, @($injected12.Records).Count, $alive12.Count, $green12.Verdict)
  }

  $source = [System.IO.File]::ReadAllText($launchLib)
  $ok08 = $source -notmatch 'Remove-Item' -and $source -notmatch 'taskkill' -and $source -notmatch 'Get-NetTCPConnection' -and $source -notmatch 'Stop-Process'
  Add-Case -Id 'P06-LAUNCH-08' -Status $(if ($ok08) { 'PASS' } else { 'FAIL' }) -Detail 'source constraints'

  # P06-LAUNCH-13 export and ingest ports must not be the same value.
  $duplicate13 = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'duplicate-port') -AllowedRoot $root `
    -ExportTapPort 39121 -IngestTapPort 39121 -IngestDownstream $downstream -CollectorConfig $yaml `
    -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token
  $green13 = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'duplicate-green') -AllowedRoot $root `
    -ExportTapPort (New-FreePort) -IngestTapPort (New-FreePort) -IngestDownstream $downstream -CollectorConfig $yaml `
    -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token -StartAction {
      param($Spec) Start-Sleeper -Directory $repo
    }
  foreach ($record in @($green13.Records)) {
    if ($record.Pid -and (Test-Alive -ProcessId ([int]$record.Pid))) { $fixtures.Add($record) | Out-Null }
  }
  $greenCleanup13 = Invoke-P06OwnedCleanup -Records @($green13.Records)
  if ($green13.Lock) { $runLocks.Add($green13.Lock) }
  $ok13 = $duplicate13.Verdict -eq 'RED' -and $duplicate13.Reason -eq 'duplicate-port' `
    -and -not (Test-Path -LiteralPath (Join-Path $root 'duplicate-port')) `
    -and $green13.Verdict -eq 'PASS' -and $greenCleanup13.Verdict -eq 'PASS'
  Add-Case -Id 'P06-LAUNCH-13' -Status $(if ($ok13) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1} dirExists={2} green={3}" -f $duplicate13.Verdict, $duplicate13.Reason, (Test-Path -LiteralPath (Join-Path $root 'duplicate-port')), $green13.Verdict)

  $foreignScript = Join-Path $root 'foreign-listener.ps1'
  @(
    'param([int]$Port, [string]$ReadyFile)'
    '$l = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, $Port)'
    '$l.Start()'
    '[System.IO.File]::WriteAllText($ReadyFile, "ready")'
    'while ($true) { Start-Sleep -Seconds 2 }'
  ) | Set-Content -LiteralPath $foreignScript -Encoding ascii

  if (-not $portsFree) {
    Add-Case -Id 'P06-LAUNCH-14' -Status 'BLOCKED' -Detail '19319 or 19321 already has a listener'
    Add-Case -Id 'P06-LAUNCH-15' -Status 'BLOCKED' -Detail '19319 or 19321 already has a listener'
    Add-Case -Id 'P06-LAUNCH-16' -Status 'BLOCKED' -Detail '19319 or 19321 already has a listener'
  } else {
    # P06-LAUNCH-14 readiness positive: every real layer must own its listen socket
    # and answer its application signal before the round is accepted.
    $ready14 = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'ready-green') -AllowedRoot $root `
      -ExportTapPort (New-FreePort) -IngestTapPort (New-FreePort) -IngestDownstream $downstream -CollectorConfig $yaml `
      -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token `
      -VerifyReadiness -ReadinessTimeoutSeconds 60
    $cleanup14 = Invoke-P06OwnedCleanup -Records @($ready14.Records)
    if ($ready14.Lock) { $runLocks.Add($ready14.Lock) }
    $aliveAfter14 = @($ready14.Records | Where-Object { Test-Alive -ProcessId ([int]$_.Pid) })
    $ok14 = $ready14.Verdict -eq 'PASS' -and @($ready14.Records).Count -eq 3 `
      -and (Test-Path -LiteralPath (Join-Path $root 'ready-green/ownership.json')) `
      -and $cleanup14.Verdict -eq 'PASS' -and @($aliveAfter14).Count -eq 0
    Add-Case -Id 'P06-LAUNCH-14' -Status $(if ($ok14) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1} detail={2} records={3} cleanup={4} aliveAfter={5}" -f $ready14.Verdict, $ready14.Reason, $ready14.Detail, @($ready14.Records).Count, $cleanup14.Verdict, @($aliveAfter14).Count)

    # P06-LAUNCH-15 readiness negative: a layer that stays alive without listening
    # and without its application signal is not ready, and its process is recycled.
    $notReady15 = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'not-ready') -AllowedRoot $root `
      -ExportTapPort (New-FreePort) -IngestTapPort (New-FreePort) -IngestDownstream $downstream -CollectorConfig $yaml `
      -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token `
      -VerifyReadiness -ReadinessTimeoutSeconds 3 -StartAction {
        param($Spec) Start-Sleeper -Directory $repo
      }
    $cleanup15 = Invoke-P06OwnedCleanup -Records @($notReady15.Records)
    $aliveAfter15 = @($notReady15.Records | Where-Object { Test-Alive -ProcessId ([int]$_.Pid) })
    $ok15 = $notReady15.Verdict -eq 'RED' -and $notReady15.Reason -eq 'layer-not-ready' `
      -and @($notReady15.Records).Count -ge 1 -and $cleanup15.Verdict -eq 'PASS' -and @($aliveAfter15).Count -eq 0 `
      -and (Test-Path -LiteralPath (Join-Path $root 'not-ready/evidence-marker.txt')) `
      -and -not (Test-Path -LiteralPath (Join-Path $root 'not-ready/ownership.json'))
    Add-Case -Id 'P06-LAUNCH-15' -Status $(if ($ok15) { 'PASS' } else { 'FAIL' }) -Detail ("verdict={0} reason={1} records={2} cleanup={3} aliveAfter={4}" -f $notReady15.Verdict, $notReady15.Reason, @($notReady15.Records).Count, $cleanup15.Verdict, @($aliveAfter15).Count)

    # P06-LAUNCH-16 timing takeover: the precheck passes, then a foreign listener takes
    # a declared port before the layer can bind. The foreign process must survive and
    # every owned process must be recycled; ownership.json must not be written.
    # Variant 1: real java layers; export becomes ready, then the foreign owner appears
    # on the ingest port -> port-occupied (identity mismatch, not a self-crash).
    $script:foreign16a = $null
    $script:ingest16a = New-FreePort
    $script:export16a = New-FreePort
    $script:foreignReady16a = Join-Path $root 'foreign16a.ready'
    $takeover16a = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'takeover-startup') -AllowedRoot $root `
      -ExportTapPort $script:export16a -IngestTapPort $script:ingest16a -IngestDownstream $downstream -CollectorConfig $yaml `
      -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token `
      -VerifyReadiness -ReadinessTimeoutSeconds 15 -AfterPrecheckAction {
        param($RunDirectory)
        $script:foreign16a = Start-ForeignListener -Port $script:ingest16a -ReadyFile $script:foreignReady16a -ScriptPath $foreignScript
      }
    $cleanup16a = Invoke-P06OwnedCleanup -Records @($takeover16a.Records)
    $aliveAfter16a = @($takeover16a.Records | Where-Object { Test-Alive -ProcessId ([int]$_.Pid) })
    $foreignAlive16a = $script:foreign16a -and (Test-Alive -ProcessId ([int]$script:foreign16a.Id))
    if ($foreignAlive16a) { Stop-P06HeldProcess -Process $script:foreign16a -ExpectedPid ([int]$script:foreign16a.Id) }
    # Variant 2: the layer stays alive but the port is held by the foreign process
    # -> port-occupied, and the foreign owner is reported instead of being killed.
    $script:foreign16b = $null
    $script:export16b = New-FreePort
    $script:ingest16b = New-FreePort
    $script:foreignReady16b = Join-Path $root 'foreign16b.ready'
    $takeover16b = Invoke-P06SpanLayerLaunch -RunDirectory (Join-Path $root 'takeover-owner') -AllowedRoot $root `
      -ExportTapPort $script:export16b -IngestTapPort $script:ingest16b -IngestDownstream $downstream -CollectorConfig $yaml `
      -CollectorExe $collector -JavaExe $java -ClassPath $classPath -WorkingDirectory $repo -IngestToken $token `
      -VerifyReadiness -ReadinessTimeoutSeconds 5 -StartAction {
        param($Spec) Start-Sleeper -Directory $repo
      } -AfterPrecheckAction {
        param($RunDirectory)
        $script:foreign16b = Start-ForeignListener -Port $script:export16b -ReadyFile $script:foreignReady16b -ScriptPath $foreignScript
      }
    $cleanup16b = Invoke-P06OwnedCleanup -Records @($takeover16b.Records)
    $aliveAfter16b = @($takeover16b.Records | Where-Object { Test-Alive -ProcessId ([int]$_.Pid) })
    $foreignAlive16b = $script:foreign16b -and (Test-Alive -ProcessId ([int]$script:foreign16b.Id))
    if ($foreignAlive16b) { Stop-P06HeldProcess -Process $script:foreign16b -ExpectedPid ([int]$script:foreign16b.Id) }
    $ok16 = $takeover16a.Verdict -eq 'RED' -and $takeover16a.Reason -eq 'port-occupied' `
      -and (@($takeover16a.Owners) -contains [int]$script:foreign16a.Id) `
      -and @($takeover16a.Records).Count -ge 2 `
      -and $foreignAlive16a -and @($aliveAfter16a).Count -eq 0 -and $cleanup16a.Verdict -eq 'PASS' `
      -and (Test-Path -LiteralPath (Join-Path $root 'takeover-startup/evidence-marker.txt')) `
      -and -not (Test-Path -LiteralPath (Join-Path $root 'takeover-startup/ownership.json')) `
      -and $takeover16b.Verdict -eq 'RED' -and $takeover16b.Reason -eq 'port-occupied' `
      -and (@($takeover16b.Owners) -contains [int]$script:foreign16b.Id) `
      -and $foreignAlive16b -and @($aliveAfter16b).Count -eq 0 -and $cleanup16b.Verdict -eq 'PASS' `
      -and (Test-Path -LiteralPath (Join-Path $root 'takeover-owner/evidence-marker.txt')) `
      -and -not (Test-Path -LiteralPath (Join-Path $root 'takeover-owner/ownership.json'))
    Add-Case -Id 'P06-LAUNCH-16' -Status $(if ($ok16) { 'PASS' } else { 'FAIL' }) -Detail ("a={0}/{1} foreignAlive={2} ownAlive={3} b={4}/{5} owner={6} foreignAliveB={7} ownAliveB={8}" -f $takeover16a.Verdict, $takeover16a.Reason, $foreignAlive16a, @($aliveAfter16a).Count, $takeover16b.Verdict, $takeover16b.Reason, (@($takeover16b.Owners) -join ','), $foreignAlive16b, @($aliveAfter16b).Count)
  }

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
  foreach ($heldLock in $runLocks) {
    try { Exit-P06RunLock -Lock $heldLock -Outcome 'released' -Verdict 'PASS' -Reason 'launch-tests-recycled' } catch { }
  }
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
    blocked = [int]$blocked
    undecided = [int]$undecided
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

if ($failed -or $blocked -gt 0 -or $undecided -gt 0) {
  Write-Output ("BLOCKED_COUNT={0} UNDECIDED_COUNT={1}" -f $blocked, $undecided)
  exit 1
}
exit 0
