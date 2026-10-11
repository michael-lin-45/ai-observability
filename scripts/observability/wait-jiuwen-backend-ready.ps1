#Requires -Version 7.0
param(
  [string]$ReadinessUrl = 'http://127.0.0.1:9092/actuator/health/readiness',
  [ValidateRange(1, 600)][int]$TimeoutSeconds = 480,
  [ValidateRange(50, 5000)][int]$RetryMilliseconds = 1000,
  [int]$BackendProcessId = 0
)
$ErrorActionPreference = 'Stop'
$uri = [Uri]$ReadinessUrl
if (-not $uri.IsLoopback -or $uri.Scheme -ne 'http' -or $uri.UserInfo -or
    $uri.AbsolutePath -ne '/actuator/health/readiness') {
  throw 'Readiness check only accepts the local anonymous Actuator readiness endpoint.'
}
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
while ((Get-Date) -lt $deadline) {
  if ($BackendProcessId -gt 0 -and -not (Get-Process -Id $BackendProcessId -ErrorAction SilentlyContinue)) {
    Write-Error 'Owned backend exited before readiness; stack is not ready.' -ErrorAction Continue
    exit 2
  }
  try {
    $response = Invoke-WebRequest -Uri $uri -TimeoutSec 2 -SkipHttpErrorCheck
    # Vendor +json media types may be returned as Byte[] by PowerShell.
    # Decode only that representation; invalid JSON still fails closed below.
    $content = $response.Content
    if ($content -is [byte[]]) {
      $content = [System.Text.Encoding]::UTF8.GetString($content)
    }
    if ($response.StatusCode -eq 200 -and ($content | ConvertFrom-Json).status -eq 'UP') {
      Write-Host 'Backend readiness HTTP 200 / UP'
      exit 0
    }
  } catch {
    # No raw response/exception/headers in operational logs.
  }
  Start-Sleep -Milliseconds $RetryMilliseconds
}
Write-Error 'Backend did not reach readiness HTTP 200 / UP before timeout; stack is not ready.' -ErrorAction Continue
exit 2
