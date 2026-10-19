#Requires -Version 7.0
$ErrorActionPreference='Stop'
$repo=Split-Path (Split-Path $PSScriptRoot)
$command=Join-Path $PSScriptRoot 'jiuwen_p161_restart_owned.ps1'
if(!(Test-Path -LiteralPath $command -PathType Leaf)){throw 'Missing restart probe'}
$root=Join-Path $repo ('tmp/test/jiuwen-task6/p161-restart-preflight-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path (Join-Path $root 'db') -Force | Out-Null
$jar=Join-Path $root 'dummy.jar';[IO.File]::WriteAllText($jar,'dummy-test-only')
$sha=(Get-FileHash -LiteralPath $jar).Hash.ToLowerInvariant()
$listener=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
$listener.Start();$port=$listener.LocalEndpoint.Port
$proof=@{runId=(Split-Path $root -Leaf);runRoot=$root;jdbc=('jdbc:h2:file:'+$root.Replace('\','/')+'/db/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE');backendUrl=('http://127.0.0.1:'+$port);uiUrl='http://127.0.0.1:18771';backendPid=$PID;uiPid=$PID}
$proof | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $root 'owned-launch-proof.json') -Encoding utf8
$passed=0
function Reject($Name,$TargetRoot,$Hash){
  & pwsh -NoProfile -File $command -RunRoot $TargetRoot -BackendJar $jar -BackendSha256 $Hash -H2Jar $jar *> (Join-Path $root ($Name+'.log'))
  if($LASTEXITCODE -eq 0){throw ('Unexpected successful preflight: '+$Name)}
  if(@(Get-ChildItem -LiteralPath $root -Directory -Filter 'guard-restart-*').Count){throw 'Rejected preflight created a backup or started storage work'}
  $script:passed++
}
try {
  Reject 'foreign-root' $repo $sha
  Reject 'wrong-fingerprint' $root ('0'*64)
  Reject 'occupied-listener' $root $sha
  $listener.Stop()
  Reject 'live-owner' $root $sha
} finally {$listener.Stop()}
Write-Output ('PASS '+$passed+' owned restart preflight controls; evidence='+$root)
