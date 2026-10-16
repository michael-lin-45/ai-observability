function Get-SpringNativeModelOverrideArgument {
  param([AllowNull()][string]$ModelOverride)

  if ([string]::IsNullOrWhiteSpace($ModelOverride)) {
    return $null
  }

  if ($ModelOverride -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$') {
    throw 'Invalid model override'
  }

  return '--models.wealth-interpret.model=' + $ModelOverride
}
