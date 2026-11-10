# P06 C-round aggregate verdict. Dot-source this library.
# Every gate is a separate blocking check with its own reason code: a failed persistence,
# cleanup, port ownership, readiness, source binding, freeze or four-layer binding may
# never be absorbed into PASS. Offline negative controls exercise this function directly.

function Get-P06RoundVerdict {
  param([Parameter(Mandatory)]$Result)

  function Test-P06HasProperty($Object, [string]$Name) {
    if (-not $Object) { return $false }
    if ($Object -is [System.Collections.IDictionary]) { return $Object.Contains($Name) }
    return ($Object.PSObject.Properties.Name -contains $Name)
  }

  $checks = New-Object System.Collections.Generic.List[object]
  $checks.Add([pscustomobject]@{ Id = 'turn'; Ok = $false; Verdict = 'RED'; Reason = 'turn-failed'; Detail = 'turn result missing' }) | Out-Null
  if (Test-P06HasProperty $Result 'turn') {
    $status = [int]$Result.turn.status
    $checks[0] = [pscustomobject]@{
      Id = 'turn'; Ok = ($status -ge 200 -and $status -lt 300); Verdict = 'RED'; Reason = 'turn-failed'
      Detail = ("turn.status={0}" -f $status)
    }
  }

  $checks.Add([pscustomobject]@{ Id = 'persist'; Ok = $false; Verdict = 'RED'; Reason = 'persist-failed'; Detail = 'persistExit missing' }) | Out-Null
  if (Test-P06HasProperty $Result 'persistExit') {
    $persistExit = [int]$Result.persistExit
    $checks[1] = [pscustomobject]@{
      Id = 'persist'; Ok = ($persistExit -eq 0); Verdict = 'RED'; Reason = 'persist-failed'
      Detail = ("persistExit={0}" -f $persistExit)
    }
  }

  $stop = $null
  if (Test-P06HasProperty $Result 'stop') { $stop = $Result.stop }
  elseif (Test-P06HasProperty $Result 'cleanup') { $stop = $Result.cleanup }
  $stopVerdict = if (Test-P06HasProperty $stop 'verdict') { [string]$stop.verdict } else { '' }
  $stopReason = if (Test-P06HasProperty $stop 'reason') { [string]$stop.reason } else { 'cleanup-missing' }
  $checks.Add([pscustomobject]@{
    Id = 'cleanup'; Ok = ($stopVerdict -eq 'PASS'); Verdict = 'RED'; Reason = 'cleanup-failed'
    Detail = ("cleanup={0}/{1}" -f $(if ($stopVerdict) { $stopVerdict } else { 'missing' }), $stopReason)
  }) | Out-Null

  $ports = @(if (Test-P06HasProperty $Result 'portEvidence') { $Result.portEvidence } else { @() })
  $portOk = ($ports.Count -gt 0) -and (@($ports | Where-Object { -not $_.allOwned }).Count -eq 0)
  $checks.Add([pscustomobject]@{
    Id = 'ports'; Ok = $portOk; Verdict = 'RED'; Reason = 'port-not-owned'
    Detail = $(if ($ports.Count -eq 0) { 'port evidence missing' } else { 'listener ownership not all owned' })
  }) | Out-Null

  $readiness = @(if (Test-P06HasProperty $Result 'readiness') { $Result.readiness } else { @() })
  $readyOk = ($readiness.Count -gt 0) -and (@($readiness | Where-Object { [string]$_.verdict -ne 'PASS' }).Count -eq 0)
  $checks.Add([pscustomobject]@{
    Id = 'readiness'; Ok = $readyOk; Verdict = 'RED'; Reason = 'layer-not-ready'
    Detail = $(if ($readiness.Count -eq 0) { 'readiness evidence missing' } else { 'a layer readiness verdict is not PASS' })
  }) | Out-Null

  $sourceBind = if (Test-P06HasProperty $Result 'sourceBind') { $Result.sourceBind } else { $null }
  $sourceVerdict = if (Test-P06HasProperty $sourceBind 'verdict') { [string]$sourceBind.verdict } else { '' }
  $sourceReason = if (Test-P06HasProperty $sourceBind 'reason') { [string]$sourceBind.reason } else { 'source-binding-missing' }
  $checks.Add([pscustomobject]@{
    Id = 'source-binding'; Ok = ($sourceVerdict -eq 'PASS'); Verdict = 'RED'
    Reason = $(if ($sourceVerdict) { $sourceReason } else { 'source-binding-missing' })
    Detail = ("sourceBind={0}/{1}" -f $(if ($sourceVerdict) { $sourceVerdict } else { 'missing' }), $sourceReason)
  }) | Out-Null

  # Post-run re-check: inputs replaced or rewritten during the run must be caught here.
  # A missing post record cannot be read as "unchanged"; it stays UNDECIDED.
  $sourceBindPost = if (Test-P06HasProperty $Result 'sourceBindPost') { $Result.sourceBindPost } else { $null }
  $postVerdict = if (Test-P06HasProperty $sourceBindPost 'verdict') { [string]$sourceBindPost.verdict } else { '' }
  $postReason = if (Test-P06HasProperty $sourceBindPost 'reason') { [string]$sourceBindPost.reason } else { 'source-binding-post-missing' }
  $checks.Add([pscustomobject]@{
    Id = 'source-binding-post'; Ok = ($postVerdict -eq 'PASS')
    Verdict = $(if ($postVerdict) { 'RED' } else { 'UNDECIDED' })
    Reason = $(if ($postVerdict) { $postReason } else { 'source-binding-post-missing' })
    Detail = ("sourceBindPost={0}/{1}" -f $(if ($postVerdict) { $postVerdict } else { 'missing' }), $postReason)
  }) | Out-Null

  $freeze = if (Test-P06HasProperty $Result 'freeze') { $Result.freeze } else { $null }
  $freezeVerdict = if (Test-P06HasProperty $freeze 'verdict') { [string]$freeze.verdict } else { '' }
  $freezeReason = if (Test-P06HasProperty $freeze 'reason') { [string]$freeze.reason } else { 'freeze-missing' }
  $checks.Add([pscustomobject]@{
    Id = 'freeze'; Ok = ($freezeVerdict -eq 'PASS'); Verdict = 'RED'
    Reason = $(if ($freezeVerdict) { $freezeReason } else { 'freeze-missing' })
    Detail = ("freeze={0}/{1}" -f $(if ($freezeVerdict) { $freezeVerdict } else { 'missing' }), $freezeReason)
  }) | Out-Null

  $bind = if (Test-P06HasProperty $Result 'bind') { $Result.bind } else { $null }
  $bindVerdict = if (Test-P06HasProperty $bind 'verdict') { [string]$bind.verdict } else { '' }
  $bindReason = if (Test-P06HasProperty $bind 'reason') { [string]$bind.reason } else { 'bind-missing' }
  $checks.Add([pscustomobject]@{
    Id = 'bind'; Ok = ($bindVerdict -eq 'PASS'); Verdict = $(if ($bindVerdict -eq 'UNDECIDED') { 'UNDECIDED' } else { 'RED' })
    Reason = $(if ($bindVerdict) { $bindReason } else { 'bind-missing' })
    Detail = ("bind={0}/{1}" -f $(if ($bindVerdict) { $bindVerdict } else { 'missing' }), $bindReason)
  }) | Out-Null

  # Startup binaries must be the ones the manifest pinned. Without this gate a round could
  # run whatever PATH or a hard-coded path pointed at and still look green.
  $startupBind = if (Test-P06HasProperty $Result 'startupBind') { $Result.startupBind } else { $null }
  $startupVerdict = if (Test-P06HasProperty $startupBind 'verdict') { [string]$startupBind.verdict } else { '' }
  $startupReason = if (Test-P06HasProperty $startupBind 'reason') { [string]$startupBind.reason } else { 'startup-bind-missing' }
  $startupLayers = if (Test-P06HasProperty $startupBind 'layersStarted') { [int]$startupBind.layersStarted } else { -1 }
  $checks.Add([pscustomobject]@{
    Id = 'startup-binding'; Ok = (($startupVerdict -eq 'PASS') -and ($startupLayers -eq 0))
    Verdict = 'RED'
    Reason = $(if ($startupVerdict) { $startupReason } else { 'startup-bind-missing' })
    Detail = ("startupBind={0}/{1} layersAtGate={2}" -f $(if ($startupVerdict) { $startupVerdict } else { 'missing' }), $startupReason, $startupLayers)
  }) | Out-Null

  $blocking = @($checks | Where-Object { -not $_.Ok })
  if ($blocking.Count -eq 0) {
    return [pscustomobject]@{ Verdict = 'PASS'; Reason = 'ok'; Detail = 'all round gates passed'; Checks = @($checks.ToArray()) }
  }
  $first = $blocking[0]
  return [pscustomobject]@{ Verdict = $first.Verdict; Reason = $first.Reason; Detail = $first.Detail; Checks = @($checks.ToArray()) }
}

if ($MyInvocation.InvocationName -ne '.') {
  Write-Output 'p06_round_verdict.ps1 is a library. Dot-source it.'
  exit 2
}
