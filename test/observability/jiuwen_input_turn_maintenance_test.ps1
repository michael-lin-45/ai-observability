#Requires -Version 7.0
$ErrorActionPreference='Stop'
$root=Split-Path (Split-Path $PSScriptRoot)
$scriptFile=Join-Path $root 'scripts/observability/requeue-jiuwen-input-event.ps1'
if(!(Test-Path -LiteralPath $scriptFile -PathType Leaf)){throw 'Maintenance command is not implemented'}
$temp=Join-Path ([IO.Path]::GetTempPath()) ('p161-maint-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $temp | Out-Null
try {
 $db=Join-Path $temp 'outbox.db'; [IO.File]::WriteAllText($db,'must stay unchanged')
 $manifest=Join-Path $temp 'classpath.json'; [IO.File]::WriteAllText($manifest,'{"classpath":[]}')
 $initial=(Get-FileHash -LiteralPath $db).Hash
 $passed=0
 foreach($case in @(
  @{owner=$PID;id=('a'*64);manifest=$manifest},
  @{owner=99999999;id='evt_bad';manifest=$manifest},
  @{owner=99999999;id=('a'*64);manifest=(Join-Path $temp 'missing.json')},
  @{owner=99999999;id=('a'*64);manifest=$manifest}
 )) {
  $rejected=$false
  try {& $scriptFile -OutboxPath $db -OwnerProcessId $case.owner -EventId $case.id -ExpectedReason UNSUPPORTED_SCHEMA -ExpectedPayloadSha256 ('b'*64) -ClasspathManifest $case.manifest -BackupDirectory $temp *> $null}
  catch {$rejected=$true}
  if(!$rejected){throw 'Unsafe maintenance request was not refused'}
  if((Get-FileHash -LiteralPath $db).Hash -ne $initial){throw 'Maintenance preflight changed outbox'}
  if(@(Get-ChildItem -LiteralPath $temp -Directory).Count -ne 0){throw 'Invalid request created a misleading backup'}
  $passed++
 }
 'PASS '+$passed+' maintenance preflight contracts'
} finally {
 if($temp.StartsWith([IO.Path]::GetTempPath(),[StringComparison]::OrdinalIgnoreCase) -and (Split-Path $temp -Leaf).StartsWith('p161-maint-')) {
  Remove-Item -LiteralPath $temp -Recurse -Force
 }
}
