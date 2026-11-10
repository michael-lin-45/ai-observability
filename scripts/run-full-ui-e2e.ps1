<#
.SYNOPSIS
  启动可观测全栈与新版手机 UI，播种全量数据并执行根 Playwright 全量回归。
.PARAMETER PlanOnly
  只校验并打印路径、启动、Seed 与 Playwright 命令，不启动进程或写入数据。
#>
param(
  [ValidateSet('prom','sql')][string]$Profile = 'prom',
  [string]$MobileUiPath,
  [switch]$PlanOnly,
  [switch]$StartAgent = $true,
  [switch]$SkipStack,
  [switch]$SkipSeed,
  [int]$MobilePort = 5173,
  [int]$Workers = 1
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (-not $MobileUiPath) {
  $parent = [System.IO.DirectoryInfo]::new($repoRoot).Parent
  while ($parent) {
    $candidate = Join-Path $parent.FullName 'mobile-ai-bank-ui'
    if (Test-Path -LiteralPath (Join-Path $candidate 'package.json') -PathType Leaf) {
      $MobileUiPath = $candidate
      break
    }
    $parent = $parent.Parent
  }
  if (-not $MobileUiPath) {
    throw '找不到独立 mobile-ai-bank-ui 仓，请通过 -MobileUiPath 指定其路径。'
  }
}
$MobileUiPath = [System.IO.Path]::GetFullPath($MobileUiPath)
$mobilePackage = Join-Path $MobileUiPath 'package.json'
$stackScript = Join-Path $repoRoot 'observability\scripts\start-observability-stack.ps1'
$seedScript = Join-Path $repoRoot 'scripts\seed\full_e2e_seed.py'
$playwrightConfig = Join-Path $repoRoot 'playwright.config.mjs'
$logDir = Join-Path $repoRoot 'tmp\test\full-ui-e2e'
$mobileUrl = 'http://127.0.0.1:{0}/' -f $MobilePort

foreach ($required in @($mobilePackage, $stackScript, $seedScript, $playwrightConfig)) {
  if (-not (Test-Path -LiteralPath $required)) {
    Write-Error "Required path not found: $required"
    exit 2
  }
}
if ($Workers -lt 1) {
  Write-Error 'Workers must be at least 1.'
  exit 2
}

Write-Host "[PLAN] repo root : $repoRoot"
Write-Host "[PLAN] mobile UI : $MobileUiPath"
Write-Host "[PLAN] mobile URL: $mobileUrl"
$startAgentPlan = if ($StartAgent) { '(default: enabled)' } else { '-StartAgent:$false' }
Write-Host "[PLAN] stack     : powershell -File $stackScript -Profile $Profile $startAgentPlan"
Write-Host "[PLAN] seed      : python $seedScript"
Write-Host "[PLAN] Playwright: npx playwright test --config=$playwrightConfig --workers=$Workers"

if ($PlanOnly) {
  Write-Host 'PlanOnly: no process started and no data written.'
  exit 0
}

New-Item -ItemType Directory -Force -Path $logDir | Out-Null

function Test-HttpReady {
  param([string]$Url)
  try {
    & curl.exe -s --fail --noproxy '*' --max-time 2 $Url | Out-Null
    return ($LASTEXITCODE -eq 0)
  } catch {
    return $false
  }
}

function Wait-HttpReady {
  param([string]$Name, [string]$Url, [int]$TimeoutSec = 90)
  $deadline = (Get-Date).AddSeconds($TimeoutSec)
  while ((Get-Date) -lt $deadline) {
    if (Test-HttpReady -Url $Url) {
      Write-Host "[READY] $Name $Url" -ForegroundColor Green
      return $true
    }
    Start-Sleep -Milliseconds 500
  }
  Write-Host "[TIMEOUT] $Name $Url" -ForegroundColor Red
  return $false
}

if (-not $SkipStack) {
  Write-Host "[1/4] Starting observability stack (profile=$Profile, agent=$StartAgent)..."
  $stackArgs = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $stackScript,
                 '-Profile', $Profile)
  if (-not $StartAgent) {
    $stackArgs += @('-StartAgent', '0')
  }
  & powershell @stackArgs
  if ($LASTEXITCODE -ne 0) {
    Write-Error "Observability stack failed with exit code $LASTEXITCODE"
    exit $LASTEXITCODE
  }
} else {
  Write-Host '[1/4] Reusing existing observability stack (-SkipStack).'
}

$requiredServices = @(
  @{ Name = 'observability-backend'; Url = 'http://127.0.0.1:9092/actuator/health' },
  @{ Name = 'observability-frontend'; Url = 'http://127.0.0.1:8765/' }
)
if (-not $SkipSeed) {
  $requiredServices += @{ Name = 'mobile-agent'; Url = 'http://127.0.0.1:8080/actuator/health' }
}
foreach ($service in $requiredServices) {
  if (-not (Wait-HttpReady -Name $service.Name -Url $service.Url -TimeoutSec 90)) {
    Write-Host "[ERROR] Required service is unavailable: $($service.Name) $($service.Url)" -ForegroundColor Red
    exit 2
  }
}

$mobileStarted = $false
if (Test-HttpReady -Url $mobileUrl) {
  Write-Host "[2/4] Reusing mobile UI at $mobileUrl"
} else {
  Write-Host "[2/4] Starting mobile UI at $mobileUrl..."
  $npm = Get-Command npm.cmd -ErrorAction Stop
  $mobileOut = Join-Path $logDir 'mobile-ui.stdout.log'
  $mobileErr = Join-Path $logDir 'mobile-ui.stderr.log'
  $viteArgs = @('run', 'dev', '--', '--host', '127.0.0.1', '--port', [string]$MobilePort, '--strictPort')
  $mobileProcess = Start-Process -FilePath $npm.Source -ArgumentList $viteArgs `
    -WorkingDirectory $MobileUiPath -RedirectStandardOutput $mobileOut `
    -RedirectStandardError $mobileErr -WindowStyle Hidden -PassThru
  $mobileStarted = $true
  if (-not (Wait-HttpReady -Name 'mobile-ui' -Url $mobileUrl -TimeoutSec 90)) {
    Write-Error "Mobile UI failed to become ready. See $mobileOut and $mobileErr"
    exit 2
  }
  Write-Host "[INFO] mobile UI PID=$($mobileProcess.Id); logs=$logDir"
}

if (-not $SkipSeed) {
  Write-Host '[3/4] Running full E2E seed...'
  & python $seedScript
  if ($LASTEXITCODE -ne 0) {
    Write-Error "Full E2E seed failed with exit code $LASTEXITCODE"
    exit $LASTEXITCODE
  }
} else {
  Write-Host '[3/4] Skipping seed (-SkipSeed).'
}

Write-Host '[4/4] Running all Playwright tests...'
$env:MOBILE_URL = $mobileUrl
$env:OBS_URL = 'http://127.0.0.1:9090'
$npx = Get-Command npx.cmd -ErrorAction Stop
& $npx.Source playwright test ('--config={0}' -f $playwrightConfig) ('--workers={0}' -f $Workers)
$testExit = $LASTEXITCODE
if ($testExit -ne 0) {
  Write-Error "Playwright failed with exit code $testExit. Artifacts: $repoRoot\tmp\test\playwright"
  exit $testExit
}

$mobileNote = if ($mobileStarted) { 'started by this run and left available' } else { 'reused' }
Write-Host "[DONE] Full UI E2E passed; mobile UI was $mobileNote at $mobileUrl" -ForegroundColor Green
exit 0
