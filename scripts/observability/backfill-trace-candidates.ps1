param(
  [Parameter(Mandatory=$true)][string]$DatabasePath,
  [Parameter(Mandatory=$true)][string]$BuildDirectory,
  [string]$VerifiedBackupPath,
  [ValidateRange(1,10000)][int]$BatchSize=1000,
  [switch]$Apply
)
$ErrorActionPreference='Stop'
$repo=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$target=(Resolve-Path -LiteralPath $DatabasePath).Path
$copyRoot=[IO.Path]::GetFullPath((Join-Path $repo 'tmp/test'))+[IO.Path]::DirectorySeparatorChar
if(-not $target.StartsWith($copyRoot,[StringComparison]::OrdinalIgnoreCase) -or -not $target.EndsWith('.mv.db')){
  throw 'Only an explicit offline copy under this repository tmp/test is supported; shared/production DB is refused'
}
$base=$target.Substring(0,$target.Length-6)
if(Test-Path -LiteralPath ($base+'.lock.db')){throw 'Database may be in use; no lock removed or process stopped'}
if($Apply){
  if(-not $VerifiedBackupPath){throw 'Apply requires a distinct verified offline backup'}
  $backup=(Resolve-Path -LiteralPath $VerifiedBackupPath).Path
  if($backup -eq $target){throw 'Backup cannot be the target itself'}
  if(-not $backup.EndsWith('.mv.db')){throw 'Verified backup must be an H2 database file'}
  $backupBase=$backup.Substring(0,$backup.Length-6)
}else{
  $backupBase='-'
}
$build=(Resolve-Path -LiteralPath $BuildDirectory).Path
$reportFile=Get-ChildItem -LiteralPath (Join-Path $build 'surefire-reports') -Filter TEST-*.xml | Select-Object -First 1
if(-not $reportFile){throw 'Fresh build test classpath evidence is required'}
[xml]$report=Get-Content -LiteralPath $reportFile.FullName -Raw
$classPath=($report.testsuite.properties.property | Where-Object name -eq 'java.class.path').value
$classes=Join-Path $build 'classes'
if(-not (Test-Path -LiteralPath (Join-Path $classes 'com/observability/repository/SpanCandidateBackfill.class'))){throw 'Projection code is absent from selected build'}
$deps=@($classPath.Split(';') | Where-Object {$_.EndsWith('.jar')})
$cp=(@($classes)+$deps) -join ';'
$mode=if($Apply){'true'}else{'false'}
& java '-Xmx768m' '-Dfile.encoding=UTF-8' '-Dh2.bindAddress=127.0.0.1' -cp $cp (Join-Path $PSScriptRoot 'TraceCandidateBackfillTool.java') $base $mode $BatchSize $backupBase
if($LASTEXITCODE -ne 0){throw 'Offline projection operation failed; preserve backup and inspect bounded evidence'}
