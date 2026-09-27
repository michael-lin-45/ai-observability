param(
  [int]$BackendPort = 9090,
  [int]$ManagementPort = 9092
)

$ErrorActionPreference = 'Stop'
$base = "http://127.0.0.1:$BackendPort/api/v1"
$health = Invoke-RestMethod "http://127.0.0.1:$ManagementPort/actuator/health"
if ($health.status -ne 'UP') { throw "Backend health check failed: $($health.status)" }

Write-Host "SQL profile: backend=$BackendPort"
Write-Host "Prometheus is optional; governed metric reads use the SQL adapter when PROMETHEUS_ENABLED=false."
Write-Host "Set OBS_METRICS_SOURCE=sql and OBS_PROMETHEUS_ENABLED=false before starting the backend."
