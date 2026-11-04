# P05 / P05a 组件级证据运行入口（不启动 gateway / otelcol / 浏览器）。
# 运行态证据不在本入口产生：PASS 只代表组件判据通过，运行态记 NOT_RUN。
param(
    [string]$RunId = (Get-Date -Format 'yyyyMMdd-HHmmss')
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$runDir = Join-Path $repo "tmp/test/p05-$RunId"
$outFile = Join-Path $runDir 'component-summary.json'
$consoleFile = Join-Path $runDir 'console.txt'

if (Test-Path -LiteralPath $runDir) {
    throw "run 目录已存在，create-only 拒绝覆盖：$runDir"
}
New-Item -ItemType Directory -Path $runDir -Force | Out-Null

Push-Location $repo
try {
    python -X utf8 test/observability/p05_timeline_test.py --out $outFile 2>&1 |
        Tee-Object -FilePath $consoleFile
    $exitCode = $LASTEXITCODE
} finally {
    Pop-Location
}

$layerLine = "evidence_layer=COMPONENT`nruntime=NOT_RUN`nrun_id=$RunId`nexit_code=$exitCode"
Set-Content -LiteralPath (Join-Path $runDir 'layer.txt') -Value $layerLine -Encoding utf8

Write-Output "p05 component run: $runDir"
Write-Output "exit=$exitCode"
exit $exitCode
