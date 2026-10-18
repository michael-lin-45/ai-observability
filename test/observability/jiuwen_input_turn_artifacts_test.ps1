#Requires -Version 7.0
$ErrorActionPreference='Stop'
$root=Split-Path (Split-Path $PSScriptRoot)
. (Join-Path $root 'scripts/observability/jiuwen-bank-artifacts.ps1')
$passed=0
function Check($value,$message){if(!$value){throw $message};$script:passed++}
function Reject($call,$message){try{& $call}catch{$script:passed++;return};throw $message}
$temp=Join-Path ([IO.Path]::GetTempPath()) ('p161-closure-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $temp | Out-Null
try {
 Check (@(Get-JiuwenInputTurnArguments $false $true $null).Count -eq 0) 'Default off must preserve legacy arguments'
 Reject {Get-JiuwenInputTurnArguments $true $true $null} 'New mode must reject a missing closure attestation'
 $artifacts=@{}
 $jar=Join-Path $temp 'bank.jar'
 $zip=[IO.Compression.ZipFile]::Open($jar,[IO.Compression.ZipArchiveMode]::Create)
 try {
  foreach($artifact in @('agent-service-spec','agent-service-app','agent-service-adapters-common','agent-service-adapters-agentcore')) {
   $content=[Text.Encoding]::UTF8.GetBytes('fixed runtime '+$artifact)
   $entry=$zip.CreateEntry('BOOT-INF/lib/'+$artifact+'-0.1.3.jar')
   $stream=$entry.Open();try{$stream.Write($content)}finally{$stream.Dispose()}
   $artifacts[$artifact]=@{sha256=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($content)).ToLowerInvariant();bytes=$content.Length}
  }
 } finally {$zip.Dispose()}
 $proof=@{inputTurnClosure=@{schemaVersion=1;runtimeCommit=('a'*40);solutionCommit=('b'*40);runtimeArtifacts=$artifacts}}
 Check ((@(Get-JiuwenInputTurnArguments $true $true $proof) -join '') -eq '--openjiuwen.service.otel.session-events.input-turns.enabled=true') 'Owner must enable new mode explicitly'
 Check ((@(Get-JiuwenInputTurnArguments $true $false $proof) -join '') -eq '--openjiuwen.service.otel.session-events.input-turns.enabled=false') 'Leaf must explicitly disable new mode'
 Assert-JiuwenInputTurnBankJar $jar $proof
 $passed++
 $artifacts['agent-service-spec'].sha256='0'*64
 Reject {Assert-JiuwenInputTurnBankJar $jar $proof} 'Old or different embedded Runtime must reject before service startup'
 $artifacts.Remove('agent-service-app')
 Reject {Get-JiuwenInputTurnArguments $true $true $proof} 'Partial runtime closure must reject'
 $token=Join-Path $temp 'private dummy token.txt';[IO.File]::WriteAllText($token,'dummy-test-value')
 Check ((Get-JiuwenSessionEventTokenFile $temp $token) -eq $token) 'Explicit owned token file path must survive spaces'
 Check ((Get-JiuwenSessionEventTokenFile $temp '') -eq (Join-Path $temp 'tmp/test/jiuwen-manual-durable/ingest.local.txt')) 'Legacy default remains unchanged'
 Reject {Get-JiuwenSessionEventTokenFile $temp (Join-Path $temp 'missing.txt')} 'Explicit missing token file must not fall back to shared credentials'
 Reject {Get-JiuwenSessionEventTokenFile $temp $temp} 'Token directory is not a credential file'
 $owned=Join-Path $temp 'tmp/test/jiuwen-task6/owned-run'
 New-Item -ItemType Directory -Path (Join-Path $owned 'db') -Force | Out-Null
 $launch=@{runId='owned-run';runRoot=$owned;jdbc=('jdbc:h2:file:'+$owned.Replace('\','/')+'/db/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE');backendUrl='http://127.0.0.1:19096';uiUrl='http://127.0.0.1:18771';backendPid=123;uiPid=456}
 $launch | ConvertTo-Json | Set-Content (Join-Path $owned 'owned-launch-proof.json')
 $result=Assert-JiuwenOwnedPlatformLaunch $temp $owned 19096 $launch.jdbc 'owned-run'
 Check ($result.backendPid -eq 123) 'Explicit owned launch identity must be preserved'
 Reject {Assert-JiuwenOwnedPlatformLaunch $temp $owned 9090 $launch.jdbc 'owned-run'} 'Shared backend must never be accepted as an owned launch'
 Reject {Assert-JiuwenOwnedPlatformLaunch $temp $owned 19096 'jdbc:h2:file:elsewhere' 'owned-run'} 'Foreign database must reject'
 Reject {Assert-JiuwenOwnedPlatformLaunch $temp $owned 19096 $launch.jdbc 'other-run'} 'Foreign run identity must reject'
 Check (Test-JiuwenOwnedProcessLineage 30 10 @{30=20;20=10;10=1}) 'Vite node child must belong to its attested launcher'
 Check (!(Test-JiuwenOwnedProcessLineage 30 99 @{30=20;20=10;10=1})) 'Unrelated listener must never be accepted'
 Check (!(Test-JiuwenOwnedProcessLineage 30 99 @{30=20;20=30})) 'Malformed cyclic lineage must reject'
 'PASS '+$passed+' input-turn artifact contracts'
} finally {
 if($temp.StartsWith([IO.Path]::GetTempPath(),[StringComparison]::OrdinalIgnoreCase) -and (Split-Path $temp -Leaf).StartsWith('p161-closure-')) {
  Remove-Item -LiteralPath $temp -Recurse -Force
 }
}
