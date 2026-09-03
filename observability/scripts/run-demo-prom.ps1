param(
  [int]$BackendPort = 9090,
  [int]$PrometheusPort = 9091,
  [switch]$NoStart
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$prom = Join-Path $root 'observability\prometheus-3.14.0.windows-386\prometheus.exe'
$config = Join-Path $root 'observability\prometheus\prometheus.yml'
if (-not (Test-Path $config)) { $config = Join-Path $root 'observability\prometheus-3.14.0.windows-386\prometheus.yml' }

# DEMO profile: 应用 + backend + Collector + Prometheus + Redis + frontend。
# Prometheus 仅承担热监控旁路；Session/Trace/Metric 权威数据由 SQL 事件链路保证。
$env:OBS_METRIC_QUERY_SOURCE = 'prometheus'
$env:OBS_PROMETHEUS_ENABLED   = 'true'
$env:OBS_PROMETHEUS_URL       = "http://127.0.0.1:$PrometheusPort"

if (-not $NoStart) {
  if (-not (Test-Path $prom)) { throw "Prometheus executable not found: $prom" }
  # NOTE: 不要用 $args 作为变量名 —— 它是 PowerShell 自动变量（保存未绑定参数），
  # 赋值后语义会被覆盖，且 Start-Process -ArgumentList 行为不稳定。改用 $promArgs。
  $promArgs = @('--config.file', $config, '--web.listen-address', "127.0.0.1:$PrometheusPort")
  Start-Process -FilePath $prom -ArgumentList $promArgs -WindowStyle Hidden | Out-Null

  # 轮询 /-/ready 确认 Prometheus 真正就绪，再宣告 profile 启动完成。
  $ready = $false
  for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Milliseconds 500
    try {
      $resp = Invoke-RestMethod "http://127.0.0.1:$PrometheusPort/-/ready" -SkipHttpErrorCheck
      if ($resp -match 'ready') { $ready = $true; break }
    } catch {
      # Prometheus 还在启动；继续轮询。
    }
  }
  if (-not $ready) { throw "Prometheus did not become ready at port $PrometheusPort within 15s" }
}

Write-Host "PROM profile ready: backend=$BackendPort prometheus=$PrometheusPort"
Write-Host "Verify: Invoke-RestMethod http://127.0.0.1:$PrometheusPort/-/ready"
Write-Host "Profile env: OBS_METRIC_QUERY_SOURCE=$env:OBS_METRIC_QUERY_SOURCE OBS_PROMETHEUS_ENABLED=$env:OBS_PROMETHEUS_ENABLED"
