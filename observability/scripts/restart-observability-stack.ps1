<#
.SYNOPSIS
  重启 AI 业务可观测全栈服务 = stop + start 一键串联
.DESCRIPTION
  先调用 stop-observability-stack.ps1 停止目标组件（含端口释放确认），
  再调用 start-observability-stack.ps1 按相同组件范围拉起。
  start 脚本自带"已在运行则跳过"能力，因此 restart 对未停止的组件是幂等安全的。
.PARAMETER Profile
  prom（默认）或 sql。
.PARAMETER Component
  all（默认）/ collector / prometheus / backend / agent / frontend。
.PARAMETER StartAgent
  Component=all 时是否启动主应用 Agent（默认 $true）。
.PARAMETER AgentApiKey
  Agent LLM API Key（SenseNova）。缺省读取环境变量 SENSENOVA_API_KEY。
.EXAMPLE
  .\restart-observability-stack.ps1                          # 全栈重启
  .\restart-observability-stack.ps1 -Component agent         # 只重启主 Agent
  .\restart-observability-stack.ps1 -Component agent -AgentApiKey sk-xxx
#>
param(
  [ValidateSet('prom','sql')][string]$Profile = 'prom',
  [ValidateSet('all','collector','prometheus','backend','agent','frontend')][string]$Component = 'all',
  [switch]$StartAgent = $true,
  [string]$AgentApiKey = $env:SENSENOVA_API_KEY
)

$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$stopScript  = Join-Path $here 'stop-observability-stack.ps1'
$startScript = Join-Path $here 'start-observability-stack.ps1'

# stop/start 脚本末尾用 [Environment]::Exit 结束自身进程，
# 必须以独立子进程方式调用，否则会把本重启进程一并带走（曾踩坑）。
$hostExe = (Get-Process -Id $PID).Path

Write-Host "===== RESTART 阶段 1/2: 停止 (component=$Component) =====" -ForegroundColor Magenta
& $hostExe -NoProfile -ExecutionPolicy Bypass -File $stopScript -Component $Component
$stopExit = $LASTEXITCODE

if ($stopExit -ne 0) {
  Write-Host "`n[WARN] stop 报告存在残留端口（退出码 $stopExit），继续尝试启动——start 脚本会跳过已就绪组件。" -ForegroundColor Yellow
}

Write-Host "`n===== RESTART 阶段 2/2: 启动 (profile=$Profile, component=$Component) =====" -ForegroundColor Magenta
$startArgs = @(
  '-NoProfile',
  '-ExecutionPolicy', 'Bypass',
  '-File', $startScript,
  '-Profile', $Profile,
  '-Component', $Component
)
# SwitchParameter 不能吃 "-StartAgent:True" 这种字符串；默认即为 $true。
# Component=all 且明确不启 agent 时才传开关。
if ($Component -eq 'all' -and -not $StartAgent) {
  $startArgs += '-StartAgent:$false'
}
if (-not [string]::IsNullOrWhiteSpace($AgentApiKey)) {
  $startArgs += @('-AgentApiKey', $AgentApiKey)
}
& $hostExe @startArgs
$startExit = $LASTEXITCODE

if ($startExit -ne 0) {
  Write-Host "`n[✗] 重启失败：start 阶段退出码 $startExit，请查看 stack-logs 中对应组件日志。" -ForegroundColor Red
  [Environment]::Exit(2)
}

Write-Host "`n===== RESTART 完成 ✓ =====" -ForegroundColor Green
[Environment]::Exit(0)
