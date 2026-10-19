#Requires -Version 7.0
param([Parameter(Mandatory)][string]$ClasspathManifest,[Parameter(Mandatory)][string]$OutputDirectory)
$ErrorActionPreference='Stop'
$repo=Split-Path (Split-Path $PSScriptRoot)
. (Join-Path $repo 'scripts/observability/jiuwen-bank-artifacts.ps1')
$root=$env:OBS_E2E_OWNED_RUN_ROOT
$null=Assert-JiuwenOwnedPlatformLaunch $repo $root ([uri]$env:OBS_API_PROXY_TARGET).Port $env:SPRING_DATASOURCE_URL $env:OBS_TASK6_FRESH_DATABASE
$out=[IO.Path]::GetFullPath($OutputDirectory)
if(!$out.StartsWith([IO.Path]::GetFullPath($root).TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase)){throw 'Mixed-mode probe must remain run-owned'}
if(Test-Path -LiteralPath $out){throw 'Use a new mixed-mode evidence directory'}
$manifest=Get-Content -LiteralPath $ClasspathManifest -Raw | ConvertFrom-Json
foreach($entry in $manifest){if((Get-FileHash -LiteralPath $entry.file).Hash.ToLowerInvariant() -cne $entry.sha256){throw 'Mixed-mode dependency fingerprint changed'}}
New-Item -ItemType Directory -Path $out | Out-Null
$env:P161_MODE_SWITCH_DB=Join-Path $out 'outbox.db'
& jshell.exe '--class-path' (($manifest | ForEach-Object {$_.file}) -join ';') (Join-Path $PSScriptRoot 'jiuwen_p161_mixed_mode.jsh') *> (Join-Path $out 'probe.log')
$exit=$LASTEXITCODE;$log=Get-Content -LiteralPath (Join-Path $out 'probe.log') -Raw
$matched=[regex]::Match($log,'P161_MIXED_MODE_PASS sessionId=([a-z0-9-]+) events=2')
if($exit -ne 0 -or !$matched.Success -or $log -match 'Error:|Exception java[.]'){throw 'Mixed-mode source downgrade probe failed'}
@{pass=$true;sourceFeatureSwitchRollback=$true;oldBinaryRollbackClaimed=$false;componentControl=$true;sessionId=$matched.Groups[1].Value;events=2} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $out 'source-proof.json') -Encoding utf8
Write-Output 'Mixed-mode source switch control PASS; platform projection still requires independent readback'
