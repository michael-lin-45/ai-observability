function Resolve-ObservabilityExecutable {
  param(
    [Parameter(Mandatory)][string]$RepoRoot,
    [Parameter(Mandatory)][string]$RelativePath,
    [Parameter(Mandatory)][string]$OverrideVariable,
    [switch]$Required
  )

  $override = [Environment]::GetEnvironmentVariable($OverrideVariable)
  if ($override) {
    if (-not (Test-Path -LiteralPath $override -PathType Leaf)) {
      throw "$OverrideVariable does not point to an existing executable: $override"
    }
    return (Resolve-Path -LiteralPath $override).Path
  }

  $local = Join-Path $RepoRoot $RelativePath
  if (Test-Path -LiteralPath $local -PathType Leaf) { return $local }

  # Linked worktrees share Git metadata with the main checkout. Reuse its local
  # binary while still loading configuration and state from the current worktree.
  $commonDir = $null
  if (Get-Command git -CommandType Application -ErrorAction SilentlyContinue) {
    $commonDir = & git -C $RepoRoot rev-parse --path-format=absolute --git-common-dir 2>$null
    if ($LASTEXITCODE -ne 0) { $commonDir = $null }
  }
  if ($commonDir -and (Split-Path -Leaf $commonDir) -eq '.git') {
    $prefix = & git -C $RepoRoot rev-parse --show-prefix 2>$null
    if ($LASTEXITCODE -ne 0) { $prefix = '' }
    $shared = Join-Path (Split-Path -Parent $commonDir) ($prefix + $RelativePath)
    if (Test-Path -LiteralPath $shared -PathType Leaf) { return $shared }
  }

  if ($Required) { throw "Missing executable $local. Install it there or set $OverrideVariable." }
}
