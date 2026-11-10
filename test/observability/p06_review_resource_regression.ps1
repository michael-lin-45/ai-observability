param(
  [string]$SourceRoot = (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent),
  [string]$EvidenceRoot = (Join-Path $PSScriptRoot '../../tmp/test/p06-review-regressions')
)
$ErrorActionPreference = 'Stop'
. (Join-Path $SourceRoot 'test/observability/p06_span_layer_launch.ps1')
if (-not (Test-Path -LiteralPath $EvidenceRoot)) { New-Item -ItemType Directory -Path $EvidenceRoot | Out-Null }
$root = Join-Path $EvidenceRoot ('isolated-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $root | Out-Null
$rows = [System.Collections.Generic.List[object]]::new()
$child = $null
try {
  # No ports are bound: the only child is a sleeper owned by this invocation.
  $child = Start-Process -FilePath (Get-Command pwsh).Source -PassThru -WindowStyle Hidden -ArgumentList @('-Command', 'Start-Sleep -Seconds 90') -RedirectStandardOutput (Join-Path $root 'child.log') -RedirectStandardError (Join-Path $root 'child.err')
  $registered = Register-P06StartedProcess -Process $child -Name 'review-owned-sleeper'
  if ($registered.Verdict -ne 'PASS') { throw $registered.Detail }
  $real = $registered.Records[0]
  $script:P06ReviewOwnedPid = $real.Pid
  $script:P06ReviewIdentityReads = 0
  # Fault injection is limited to the OS identity-query boundary. The production
  # Test-P06OwnedIdentity and Invoke-P06OwnedCleanup decisions remain untouched.
  function Get-Process {
    param([int]$Id, [string]$ErrorAction)
    $live = Microsoft.PowerShell.Management\Get-Process -Id $Id -ErrorAction SilentlyContinue
    if ($Id -eq $script:P06ReviewOwnedPid) {
      $script:P06ReviewIdentityReads++
      if ($script:P06ReviewIdentityReads -ge 2 -and $live) {
        return [pscustomobject]@{Id=$live.Id; Path=$live.Path; StartTime=[datetime]'1999-01-01T00:00:00Z'}
      }
    }
    return $live
  }
  $result = Invoke-P06OwnedCleanup -Records @($real)
  Start-Sleep -Milliseconds 200
  $child.Refresh()
  $rows.Add([pscustomobject]@{case='second-check-birth-mismatch'; verdict=$result.Verdict; reason=$result.Reason; identityReads=$script:P06ReviewIdentityReads; childExited=$child.HasExited; required='RED and owned child remains alive'})

  $config = Join-Path $root 'comment-only-expected-ports.yaml'
  $changedYaml = [System.IO.File]::ReadAllText((Join-Path $SourceRoot 'test/observability/fixtures/native-span-layers-collector.yaml')).Replace('127.0.0.1:19319', '0.0.0.0:39999').Replace('port: 19321', 'port: 39998')
  [System.IO.File]::WriteAllText($config, "# expected 127.0.0.1:19319`n# expected port: 19321`n" + $changedYaml)
  $configResult = Test-P06CollectorConfig -Path $config
  $rows.Add([pscustomobject]@{case='expected-ports-only-in-comments'; verdict=$configResult.Verdict; reason=$configResult.Reason; required='RED because the actual receiver has a different endpoint'})

  [System.Environment]::SetEnvironmentVariable('P06_REVIEW_SENTINEL', 'prior-value', 'Process')
  $spec = [pscustomobject]@{Name='missing-exe'; FileName=(Join-Path $root 'does-not-exist.exe'); Arguments=@(); WorkingDirectory=$root; Environment=@{P06_REVIEW_SENTINEL='temporary-value'}}
  $launchError = ''
  try { Start-P06PlannedProcess -Spec $spec -RunDirectory $root | Out-Null } catch { $launchError=$_.Exception.GetType().Name }
  $after = [System.Environment]::GetEnvironmentVariable('P06_REVIEW_SENTINEL', 'Process')
  $rows.Add([pscustomobject]@{case='preexisting-caller-environment'; observedAfter=$after; launchError=$launchError; required='prior-value restored after failed launch'})
} finally {
  # Independent cleanup uses the retained Process object directly, never a port
  # search and never a numeric-PID kill. This child was created above.
  if ($child) {
    $child.Refresh()
    if (-not $child.HasExited) { $child.Kill(); $child.WaitForExit(5000) | Out-Null }
  }
}
$body = [pscustomobject]@{sourceRoot=$SourceRoot; isolatedRunDirectory=$root; cases=$rows.ToArray()}
$json = ConvertTo-Json -InputObject $body -Depth 6
[System.IO.File]::WriteAllText((Join-Path $root 'result.json'), $json, [System.Text.UTF8Encoding]::new($false))
Write-Output $json
$passed = $rows[0].verdict -eq 'RED' -and $rows[0].reason -eq 'identity-mismatch' -and -not $rows[0].childExited `
  -and $rows[1].verdict -eq 'RED' -and $rows[2].observedAfter -eq 'prior-value'
if (-not $passed) { exit 1 }
exit 0
