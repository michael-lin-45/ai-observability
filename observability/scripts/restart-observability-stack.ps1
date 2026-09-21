<#
.SYNOPSIS
  强制重启 AI 业务可观测全栈服务：5 组件（Collector/Prometheus/backend/Agent/frontend）全部重启，绝不跳过
.DESCRIPTION
  流程：stop-observability-stack.ps1 -Component all 停止全部组件（含端口释放确认），
  再调用 start-observability-stack.ps1 -Component all -Force 拉起全部组件。
  与旧版差异（2026-09-05）：
    1) 不再支持局部重启：restart 永远全栈。旧参数 -Component / -StartAgent 仍可传入但被忽略并告警——
       防止局部重启把某组件（如 Agent）留在启动范围外，导致前端业务请求全挂而其他组件"看起来正常"。
       确需只重启单个组件，请直接组合 stop/start 脚本。
    2) start 阶段 -Force：stop 后端口仍被占用（残留进程）时，强制终止白名单内占用者再启动，
       不再"跳过已运行组件"；白名单外进程占用则该组件记失败，不影响其他组件。
    3) 单组件启动失败不再中断：继续拉起后续组件，结尾汇总失败清单，退出码 2（全部成功为 0）。
  Agent API Key：显式传 -AgentApiKey 优先；否则若设置了环境变量 SENSENOVA_API_KEY 则使用之；
  两者都缺省时，start 脚本自动从 config\snapshots\application - Copy.yml 提取各模型 key 注入
  （该快照 2026-09-18 由 src\main\resources 移出归档；start 脚本按候选路径兜底查找）
  （application.yml 已去除真实 key）。
.PARAMETER Profile
  prom（默认）或 sql。
.PARAMETER AgentApiKey
  Agent LLM API Key（SenseNova）。缺省读取环境变量 SENSENOVA_API_KEY；为空时不传参，由 start 脚本兜底。
.EXAMPLE
  .\restart-observability-stack.ps1                          # 强制全栈重启（5 组件）
  .\restart-observability-stack.ps1 -AgentApiKey sk-xxx      # 全栈重启并覆盖 LLM Key
#>
param(
  [ValidateSet('prom','sql')][string]$Profile = 'prom',
  [string]$AgentApiKey = $env:SENSENOVA_API_KEY,
  # 兼容旧用法：接受但忽略（restart 现在永远强制全栈，任何组件都不跳过）
  [ValidateSet('all','collector','prometheus','backend','agent','frontend')][string]$Component,
  [switch]$StartAgent
)

$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$stopScript  = Join-Path $here 'stop-observability-stack.ps1'
$startScript = Join-Path $here 'start-observability-stack.ps1'

# 旧参数兼容告警：restart 一律强制全栈
if ($PSBoundParameters.ContainsKey('Component') -and $Component -ne 'all') {
  Write-Host "[WARN] -Component '$Component' 已被忽略：restart 现在永远强制全栈重启（不再局部重启，防止漏拉组件如 Agent）。只重启单组件请直接组合 stop/start 脚本。" -ForegroundColor Yellow
}
if ($PSBoundParameters.ContainsKey('StartAgent') -and -not $StartAgent) {
  Write-Host "[WARN] -StartAgent:`$false 已被忽略：restart 现在永远强制全栈重启，Agent 一定会被拉起。" -ForegroundColor Yellow
}

# stop/start 脚本末尾用 [Environment]::Exit 结束自身进程，
# 必须以独立子进程方式调用，否则会把本重启进程一并带走（曾踩坑）。
$hostExe = (Get-Process -Id $PID).Path

Write-Host "`n===== RESTART 阶段 1/2: 强制停止全部组件 =====" -ForegroundColor Magenta
& $hostExe -NoProfile -ExecutionPolicy Bypass -File $stopScript -Component all
$stopExit = $LASTEXITCODE

if ($stopExit -ne 0) {
  Write-Host "`n[WARN] stop 报告存在残留端口（退出码 $stopExit），start 的 -Force 会强制终止白名单内占用者。" -ForegroundColor Yellow
}

Write-Host "`n===== RESTART 阶段 2/2: 强制拉起全部组件 (profile=$Profile) =====" -ForegroundColor Magenta
$startArgs = @(
  '-NoProfile',
  '-ExecutionPolicy', 'Bypass',
  '-File', $startScript,
  '-Profile', $Profile,
  '-Component', 'all',
  '-Force'
)
# SwitchParameter 不能吃 "-StartAgent:True" 这种字符串；Agent 在全栈模式下必然启动。
# 空值不传 -AgentApiKey：Windows PowerShell 会因缺少参数值绑定失败，且 start 脚本会自行兜底。
if (-not [string]::IsNullOrWhiteSpace($AgentApiKey)) {
  $startArgs += @('-AgentApiKey', $AgentApiKey)
}
& $hostExe @startArgs
$startExit = $LASTEXITCODE

if ($startExit -ne 0) {
  Write-Host "`n[✗] 重启完成但有组件失败：start 阶段退出码 $startExit，失败清单见上方汇总，日志在 stack-logs。" -ForegroundColor Red
  [Environment]::Exit(2)
}

Write-Host "`n===== RESTART 完成 ✓ =====" -ForegroundColor Green
[Environment]::Exit(0)
