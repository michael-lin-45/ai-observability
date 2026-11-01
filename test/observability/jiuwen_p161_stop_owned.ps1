param([Parameter(Mandatory)][string]$ManifestFile)
$ErrorActionPreference='Stop'
$data=Get-Content -LiteralPath $ManifestFile -Raw | ConvertFrom-Json
$root=[IO.Path]::GetFullPath($data.bankRunRoot).Replace('\','/')
$allowed=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../tmp/test/jiuwen-bank-run')).Replace('\','/')+'/'
if(!$root.StartsWith($allowed,[StringComparison]::OrdinalIgnoreCase)){throw 'Not a run-owned bank path'}
$targets=@()
$started=if($data.startedUtc -is [datetime]){$data.startedUtc.ToUniversalTime()}elseif($data.startedUtc -is [datetimeoffset]){$data.startedUtc.UtcDateTime}else{([datetimeoffset]::Parse([string]$data.startedUtc)).UtcDateTime}
$serviceNames=@('java.exe','python.exe','python3.exe','python3.12.exe')
$declared=@($data.pids)
if($data.discoverRootServices -eq $true) {
 $declared=@(Get-CimInstance Win32_Process | Where-Object {$_.Name -in $serviceNames -and $_.CommandLine -and $_.CommandLine.Replace('\','/').Contains($root)} | ForEach-Object {[int]$_.ProcessId})
}
foreach($entry in $declared) {
 $live=Get-CimInstance Win32_Process -Filter ('ProcessId='+[int]$entry)
 if(!$live){continue}
 if($live.Name -notin $serviceNames -or !$live.CommandLine -or !$live.CommandLine.Replace('\','/').Contains($root) -or $live.CreationDate.ToUniversalTime() -lt $started) {
  throw 'Native bank process identity drift; no declared processes stopped'
 }
 $targets+=[int]$live.ProcessId
}
foreach($targetId in $targets){Stop-Process -Id $targetId -Force -ErrorAction Stop}
Write-Output ('Stopped verified native bank children='+$targets.Count)
