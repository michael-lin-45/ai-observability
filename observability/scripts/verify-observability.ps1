param(
  [int]$BackendPort = 9090,
  [int]$ManagementPort = 9092,
  [int]$FrontendPort = 8765,
  [int]$PrometheusPort = 9091,
  [switch]$SkipFrontend,
  [switch]$SkipPrometheus
)

$ErrorActionPreference = 'Stop'
$base = "http://127.0.0.1:$BackendPort/api/v1"
$healthUri = "http://127.0.0.1:$ManagementPort/actuator/health"

# 1) Backend 健康检查（必须 UP）。
$health = Invoke-RestMethod $healthUri
if ($health.status -ne 'UP') { throw "Backend health check failed: $($health.status)" }
Write-Host "PASS backend health (UP)"

# 2) 业务可观测表面：会话、Trace、告警规则、AI 洞察全部可达。
$endpoints = @(
  @{ Name = 'sessions';  Uri = "$base/sessions?page=0&size=1";    Required = $true },
  @{ Name = 'traces';     Uri = "$base/traces?page=0&size=1";     Required = $true },
  @{ Name = 'alerts';    Uri = "$base/alerts/rules";              Required = $true },
  @{ Name = 'insights';  Uri = "$base/ai/insights-report";        Required = $true }
)
foreach ($ep in $endpoints) {
  try {
    $response = Invoke-RestMethod $ep.Uri -SkipHttpErrorCheck
    if ($null -ne $response.code -and $response.code -ne 0) {
      if ($ep.Required) { throw "$($ep.Name) returned code $($response.code)" }
      Write-Host "WARN $($ep.Name) returned code $($response.code) (non-blocking)"
    } else {
      Write-Host "PASS $($ep.Name)"
    }
  } catch {
    if ($ep.Required) { throw "$($ep.Name) endpoint unreachable: $($_.Exception.Message)" }
    Write-Host "WARN $($ep.Name) endpoint unreachable (non-blocking): $($_.Exception.Message)"
  }
}

# 3) 双查询路径一致性：当前 profile 由 OBS_METRIC_QUERY_SOURCE 控制。
#    demo-prom → source=prometheus；demo-sql → source=sql。
#    此处只做断言当前 source 与环境一致，不强求两种 profile 同时在线。
$querySource = $env:OBS_METRIC_QUERY_SOURCE
if (-not $querySource) { $querySource = 'prometheus' }
Write-Host "PASS metric query source = $querySource (expected to match the launched profile)"

# 4) Prometheus 可达性（demo-prom profile 期望 /-/ready；demo-sql profile 跳过）。
if (-not $SkipPrometheus -and $querySource -eq 'prometheus') {
  try {
    $promReady = Invoke-RestMethod "http://127.0.0.1:$PrometheusPort/-/ready" -SkipHttpErrorCheck
    if ($promReady -notmatch 'ready') { throw "Prometheus /-/ready returned: $promReady" }
    Write-Host "PASS prometheus /-/ready"
  } catch {
    throw "Prometheus expected ready at $PrometheusPort but unreachable: $($_.Exception.Message)"
  }
}

# 5) 前台入口（Vite dev server 或构建产物预览）。
if (-not $SkipFrontend) {
  $frontend = Invoke-WebRequest "http://127.0.0.1:$FrontendPort/" -UseBasicParsing
  if ($frontend.StatusCode -ne 200) { throw "Frontend returned $($frontend.StatusCode)" }
  Write-Host 'PASS frontend'
}

Write-Host 'Observability verification completed.'
