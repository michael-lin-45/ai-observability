#Requires -Version 7.0
param(
  [Parameter(Mandatory)][string]$RunRoot,
  [Parameter(Mandatory)][string]$BackendJar,
  [Parameter(Mandatory)][string]$BackendSha256,
  [Parameter(Mandatory)][string]$H2Jar
)
$ErrorActionPreference='Stop'
$repoRoot=Split-Path (Split-Path $PSScriptRoot)
. (Join-Path $repoRoot 'scripts/observability/jiuwen-bank-artifacts.ps1')
$launch=Get-Content -LiteralPath (Join-Path $RunRoot 'owned-launch-proof.json') -Raw | ConvertFrom-Json
$port=([uri]$launch.backendUrl).Port
$null=Assert-JiuwenOwnedPlatformLaunch $repoRoot $RunRoot $port $launch.jdbc $launch.runId
if((Get-FileHash -LiteralPath $BackendJar).Hash.ToLowerInvariant() -cne $BackendSha256){throw 'Backend fingerprint mismatch'}
if(Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue){throw 'Existing listener must not be stopped or replaced by this restart probe'}
if(Get-Process -Id $launch.backendPid -ErrorAction SilentlyContinue){throw 'Original owned backend must be stopped by its owning runner first'}
$db=Join-Path $RunRoot 'db/observability.mv.db'
$exclusive=[IO.File]::Open($db,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::None)
$out=Join-Path $RunRoot ('guard-restart-'+(Get-Date -Format 'yyyyMMdd-HHmmss'))
try {
  New-Item -ItemType Directory -Path $out | Out-Null
  $backup=[IO.File]::Create((Join-Path $out 'observability.before.mv.db'))
  try{$exclusive.CopyTo($backup)}finally{$backup.Dispose()}
} finally {$exclusive.Dispose()}
function Counts([string]$Label) {
  $csv=(Join-Path $out ($Label+'.csv')).Replace('\','/').Replace("'","''")
  $query="SELECT (SELECT COUNT(*) FROM sessions WHERE system_key IS NULL OR TRIM(system_key)='' OR UPPER(system_key)='UNKNOWN') AS unknown_count,(SELECT COUNT(*) FROM session_fact_events) AS fact_count,(SELECT COUNT(*) FROM session_event_inbox) AS inbox_count"
  $sql="CALL CSVWRITE('$csv','"+$query.Replace("'","''")+"')"
  $text=& java -cp $H2Jar org.h2.tools.Shell -url $launch.jdbc -user sa -sql $sql 2>&1
  if($LASTEXITCODE -ne 0 -or ($text -join '') -match 'Error:|Exception|SQLState'){throw 'Owned count SQL failed'}
  return Import-Csv -LiteralPath $csv
}
$before=Counts 'before'
if([long]$before.unknown_count -ne 0){throw 'UNKNOWN already exists; do not disable the guard or rewrite identities'}
$env:SPRING_DATASOURCE_URL=$launch.jdbc
$env:SERVER_ADDRESS='127.0.0.1'
$env:SERVER_PORT=[string]$port
$env:MANAGEMENT_SERVER_PORT='0'
$env:OBS_SESSION_COMPOSITE_IDENTITY_ENABLED='true'
$env:OBS_ALERT_SCHEDULER_ENABLED='false'
$env:OBS_METRIC_CACHE_ENABLED='false'
$env:OBS_INGEST_TOKEN=[IO.File]::ReadAllText((Join-Path $RunRoot 'p161-native/ingest.private.txt'))
$backend=Start-Process java -ArgumentList @('-jar',$BackendJar) -WorkingDirectory $repoRoot -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $out 'backend.log') -RedirectStandardError (Join-Path $out 'backend.err.log')
try {
  $ready=$false
  $deadline=(Get-Date).AddSeconds(120)
  while((Get-Date) -lt $deadline) {
    if($backend.HasExited){throw 'Guard restart exited early'}
    try {
      $health=Invoke-WebRequest -Uri ($launch.backendUrl+'/health') -TimeoutSec 2
      if($health.StatusCode -eq 200 -and (Select-String -LiteralPath (Join-Path $out 'backend.log') -SimpleMatch 'Startup cleanup skipped' -Quiet)){$ready=$true;break}
    } catch {}
    Start-Sleep -Milliseconds 500
  }
  if(!$ready){throw 'Guard restart readiness timed out'}
  $after=Counts 'after'
  foreach($field in @('unknown_count','fact_count','inbox_count')){if($before.$field -cne $after.$field){throw ('Restart changed '+$field)}}
  [ordered]@{pass=$true;guardEnabled=$true;runId=$launch.runId;backendSha256=$BackendSha256;before=$before;after=$after;backupRetained=$true} | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $out 'result.json') -Encoding utf8
  Write-Output ('Owned guard restart PASS evidence='+$out)
} finally {
  if(!$backend.HasExited){Stop-Process -Id $backend.Id -Force;$backend.WaitForExit(10000) | Out-Null}
}
