[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [switch]$SkipPrometheus,
    [switch]$SkipApi,
    [string]$ApiBaseUrl = 'http://127.0.0.1:9090',
    [string]$CatalogPath = '',
    [string]$CorrectedWorkbookPath = '',
    [string]$OriginalWorkbookPath = ''
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$scriptRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoRoot = Split-Path -Parent $scriptRoot
$expectedMetricCount = 101
$expectedFormulaCount = 3108
$expectedOriginalWorkbookSha256 = 'd945c940cde40bdf136c8f8cb3b3199f3ef7a95bfddbE02736a21612c624e969'.ToLowerInvariant()

function Resolve-VerificationPath {
    param(
        [string]$Path,
        [string]$DefaultRelativePath
    )

    $candidate = if ([string]::IsNullOrWhiteSpace($Path)) {
        Join-Path $repoRoot $DefaultRelativePath
    } elseif ([System.IO.Path]::IsPathRooted($Path)) {
        $Path
    } else {
        Join-Path $repoRoot $Path
    }
    return [System.IO.Path]::GetFullPath($candidate)
}

function Assert-Contract {
    param(
        [bool]$Condition,
        [string]$Message
    )

    if (-not $Condition) {
        throw $Message
    }
}

function Assert-Property {
    param(
        [object]$Object,
        [string]$Name,
        [string]$Context
    )

    Assert-Contract ($null -ne $Object) "$Context is null."
    Assert-Contract ($Object.PSObject.Properties.Name -contains $Name) `
        "$Context is missing required field '$Name'."
}

function Invoke-CheckedCommand {
    param(
        [string]$Executable,
        [string[]]$Arguments,
        [string]$WorkingDirectory,
        [string]$Description
    )

    Write-Output "[verify] $Description"
    Push-Location $WorkingDirectory
    try {
        & $Executable @Arguments
        if ($LASTEXITCODE -ne 0) {
            throw "$Description failed with exit code $LASTEXITCODE."
        }
    } finally {
        Pop-Location
    }
}

function Test-WorkbookFormulaContract {
    param([string]$WorkbookPath)

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $formulaCount = 0
    $cachedErrors = [System.Collections.Generic.List[string]]::new()
    $unquotedReferences = [System.Collections.Generic.List[string]]::new()
    $cellPattern = [regex]::new(
        '<(?:\w+:)?c\b[^>]*>.*?</(?:\w+:)?c>',
        [System.Text.RegularExpressions.RegexOptions]::Singleline)
    $formulaPattern = [regex]::new(
        '<(?:\w+:)?f(?:\s[^>]*)?(?:/>|>.*?</(?:\w+:)?f>)',
        [System.Text.RegularExpressions.RegexOptions]::Singleline)

    $archive = [System.IO.Compression.ZipFile]::OpenRead($WorkbookPath)
    try {
        foreach ($entry in $archive.Entries) {
            if ($entry.FullName -notmatch '^xl/worksheets/[^/]+\.xml$') {
                continue
            }
            $stream = $entry.Open()
            $reader = [System.IO.StreamReader]::new($stream, [System.Text.Encoding]::UTF8, $true)
            try {
                $xml = $reader.ReadToEnd()
            } finally {
                $reader.Dispose()
                $stream.Dispose()
            }

            foreach ($cellMatch in $cellPattern.Matches($xml)) {
                $cell = $cellMatch.Value
                $formulaMatch = $formulaPattern.Match($cell)
                if (-not $formulaMatch.Success) {
                    continue
                }
                $formulaCount++
                if ($cell -match '\bt="e"' -or
                        $cell -match '<(?:\w+:)?v>#(?:REF!|DIV/0!|VALUE!|NAME\?|N/A)</(?:\w+:)?v>') {
                    $cachedErrors.Add($entry.FullName)
                }
                $formula = [System.Net.WebUtility]::HtmlDecode($formulaMatch.Value)
                if ($formula -match "(?<!')[\p{IsCJKUnifiedIdeographs}][^'!<]*!") {
                    $unquotedReferences.Add($entry.FullName)
                }
            }
        }
    } finally {
        $archive.Dispose()
    }

    Assert-Contract ($formulaCount -eq $expectedFormulaCount) `
        "Workbook formula count drift: expected $expectedFormulaCount, found $formulaCount."
    Assert-Contract ($cachedErrors.Count -eq 0) `
        "Workbook contains $($cachedErrors.Count) cached formula error cells."
    Assert-Contract ($unquotedReferences.Count -eq 0) `
        "Workbook contains $($unquotedReferences.Count) unquoted cross-sheet references."
}

$CatalogPath = Resolve-VerificationPath $CatalogPath 'observability\backend\src\main\resources\observability\metric-catalog-v1.yaml'
$specRoot = Join-Path $repoRoot 'tools\observability'
if ([string]::IsNullOrWhiteSpace($CorrectedWorkbookPath)) {
    # Use the workbook governed by the platform contract, never a docs working copy.
    $authoritativeRelative = 'AI_Agent可观测指标体系_整合_0830V10_整改版_0910全链路口径同步_公式修复.xlsx'
    $authoritativePath = Join-Path $specRoot $authoritativeRelative
    Assert-Contract (Test-Path -LiteralPath $authoritativePath -PathType Leaf) `
        "Authoritative corrected V10 workbook is missing: $authoritativePath"
    $CorrectedWorkbookPath = $authoritativePath
} else {
    $CorrectedWorkbookPath = Resolve-VerificationPath $CorrectedWorkbookPath ''
}
if ([string]::IsNullOrWhiteSpace($OriginalWorkbookPath)) {
    # Original Git blob 1bc1e7a from cc752c7, before the V10 corrections.
    $originalRelative = 'baseline\AI_Agent可观测指标体系_整合_0830V10.xlsx'
    $originalPath = Join-Path $specRoot $originalRelative
    Assert-Contract (Test-Path -LiteralPath $originalPath -PathType Leaf) `
        "Original V10 workbook baseline is missing: $originalPath"
    $OriginalWorkbookPath = $originalPath
} else {
    $OriginalWorkbookPath = Resolve-VerificationPath $OriginalWorkbookPath ''
}

foreach ($requiredPath in @($CatalogPath, $CorrectedWorkbookPath, $OriginalWorkbookPath)) {
    Assert-Contract (Test-Path -LiteralPath $requiredPath -PathType Leaf) `
        "Required verification input is missing: $requiredPath"
}

Write-Output '[verify] catalog and workbook contract'
$catalogText = Get-Content -LiteralPath $CatalogPath -Raw
$metricCountMatch = [regex]::Match($catalogText, '(?m)^metric_count:\s*(\d+)\s*$')
$sourceShaMatch = [regex]::Match($catalogText, '(?m)^source_sha256:\s*"([0-9a-fA-F]{64})"\s*$')
$idMatches = [regex]::Matches($catalogText, '(?m)^  - id:\s*"([A-Z]{3}-\d{3})"\s*$')

Assert-Contract $metricCountMatch.Success 'Catalog is missing metric_count.'
Assert-Contract ([int]$metricCountMatch.Groups[1].Value -eq $expectedMetricCount) `
    "Catalog metric_count must be $expectedMetricCount."
Assert-Contract $sourceShaMatch.Success 'Catalog is missing a valid source_sha256.'

$metricIds = @($idMatches | ForEach-Object { $_.Groups[1].Value })
$uniqueMetricIds = @($metricIds | Sort-Object -Unique)
Assert-Contract ($metricIds.Count -eq $expectedMetricCount) `
    "Catalog must contain $expectedMetricCount metric rows; found $($metricIds.Count)."
Assert-Contract ($uniqueMetricIds.Count -eq $expectedMetricCount) `
    'Catalog contains duplicate metric IDs.'

$correctedHash = (Get-FileHash -LiteralPath $CorrectedWorkbookPath -Algorithm SHA256).Hash.ToLowerInvariant()
$originalHash = (Get-FileHash -LiteralPath $OriginalWorkbookPath -Algorithm SHA256).Hash.ToLowerInvariant()
Assert-Contract ($sourceShaMatch.Groups[1].Value.ToLowerInvariant() -eq $correctedHash) `
    'Catalog source_sha256 does not match the corrected workbook.'
Assert-Contract ($originalHash -eq $expectedOriginalWorkbookSha256) `
    'Original V10 workbook hash changed; the preserved baseline was modified.'

Test-WorkbookFormulaContract $CorrectedWorkbookPath

$temporaryCatalog = Join-Path ([System.IO.Path]::GetTempPath()) (
    'metric-catalog-verify-{0}.yaml' -f [guid]::NewGuid().ToString('N'))
try {
    $javaHomeJava = if ($env:JAVA_HOME) {
        Join-Path $env:JAVA_HOME 'bin\java.exe'
    }
    $java = if ($javaHomeJava -and (Test-Path -LiteralPath $javaHomeJava -PathType Leaf)) {
        $javaHomeJava
    } else {
        (Get-Command java.exe).Source
    }
    Assert-Contract ([IO.Path]::IsPathFullyQualified([string]$env:BANK_SOURCE_ROOT) -and
        (Test-Path -LiteralPath (Join-Path $env:BANK_SOURCE_ROOT 'demo/mobile-bank-spring-ai/pom.xml') -PathType Leaf)) `
        'Set BANK_SOURCE_ROOT to the absolute service-app-demo root for joint catalog regeneration.'
    $expectedUi = Join-Path $env:BANK_SOURCE_ROOT 'demo/mobile-bank-ui'
    if ($env:BANK_UI_REPO) {
        Assert-Contract ([IO.Path]::GetFullPath($env:BANK_UI_REPO).TrimEnd('\', '/') -ceq
            [IO.Path]::GetFullPath($expectedUi)) 'BANK_UI_REPO must point to demo/mobile-bank-ui in the selected bank source.'
    }
    Invoke-CheckedCommand $java @(
        '-Dfile.encoding=UTF-8',
        'tools/observability/MetricCatalogGenerator.java',
        $CorrectedWorkbookPath,
        $temporaryCatalog
    ) $repoRoot ("regenerate the {0}-item catalog" -f $expectedMetricCount)

    $checkedInCatalogHash = (Get-FileHash -LiteralPath $CatalogPath -Algorithm SHA256).Hash
    $generatedCatalogHash = (Get-FileHash -LiteralPath $temporaryCatalog -Algorithm SHA256).Hash
    Assert-Contract ($checkedInCatalogHash -eq $generatedCatalogHash) `
        'Generated catalog differs from the checked-in catalog.'
} finally {
    Remove-Item -LiteralPath $temporaryCatalog -Force -ErrorAction SilentlyContinue
}

if (-not $SkipBuild) {
    $maven = (Get-Command mvn.cmd).Source
    $npm = (Get-Command npm.cmd).Source
    $savedContractRoot = $env:OBS_CONTRACT_ROOT
    try {
        $env:OBS_CONTRACT_ROOT = $repoRoot
        $springRoot = Join-Path $env:BANK_SOURCE_ROOT 'demo/mobile-bank-spring-ai'
        Invoke-CheckedCommand $maven @('test') $springRoot 'run Spring bank tests'
        Invoke-CheckedCommand $maven @('-Pplatform-contract', 'test') $springRoot 'run joint contract tests'
    } finally {
        $env:OBS_CONTRACT_ROOT = $savedContractRoot
    }
    Invoke-CheckedCommand $maven @('test') (Join-Path $repoRoot 'observability\backend') `
        'run observability backend Maven tests'
    Invoke-CheckedCommand $npm @('test') (Join-Path $repoRoot 'observability\frontend') `
        'run observability frontend tests'
    Invoke-CheckedCommand $npm @('run', 'build') (Join-Path $repoRoot 'observability\frontend') `
        'build observability frontend'
}

if (-not $SkipPrometheus) {
    $bundledPromtool = Join-Path $repoRoot 'observability\prometheus-3.14.0.windows-386\promtool.exe'
    $promtool = if (Test-Path -LiteralPath $bundledPromtool -PathType Leaf) {
        $bundledPromtool
    } else {
        (Get-Command promtool.exe).Source
    }
    Invoke-CheckedCommand $promtool @(
        'check',
        'rules',
        'observability/prometheus/recording-rules.yml',
        'observability/prometheus/alert-rules.yml'
    ) $repoRoot 'check Prometheus recording and alert rules'
    Invoke-CheckedCommand $promtool @(
        'test',
        'rules',
        'observability/prometheus/rule-tests.yml'
    ) $repoRoot 'run Prometheus rule tests'
}

if (-not $SkipApi) {
    Write-Output ("[verify] live API contract for all {0} metrics and 1h/6h/24h windows" -f $expectedMetricCount)
    $baseUrl = $ApiBaseUrl.TrimEnd('/')
    $health = Invoke-RestMethod -Uri "$baseUrl/health" -TimeoutSec 15
    Assert-Contract ($health.code -eq 0) 'Health endpoint returned a nonzero code.'
    Assert-Property $health.data 'status' 'health.data'
    Assert-Contract ($health.data.status -eq 'UP') 'Observability backend is not UP.'

    $catalogResponse = Invoke-RestMethod `
        -Uri "$baseUrl/api/v1/metrics/catalog?includeLow=true&envelope=true" `
        -TimeoutSec 30
    Assert-Contract ($catalogResponse.code -eq 0) 'Catalog API returned a nonzero code.'
    foreach ($field in @('catalogVersion', 'sourceSha256', 'metrics')) {
        Assert-Property $catalogResponse.data $field 'catalog response data'
    }
    $apiMetrics = @($catalogResponse.data.metrics)
    Assert-Contract ($apiMetrics.Count -eq $expectedMetricCount) `
        "Catalog API must return $expectedMetricCount metrics; found $($apiMetrics.Count)."
    Assert-Contract ($catalogResponse.data.sourceSha256.ToLowerInvariant() -eq $correctedHash) `
        'Running backend catalog hash does not match the corrected workbook.'
    foreach ($entry in $apiMetrics) {
        foreach ($field in @(
                'metricId', 'status', 'dataPlane', 'targetStatus',
                'evidenceMode', 'freshnessSla', 'responsibilityDomain')) {
            Assert-Property $entry $field "catalog metric $($entry.metricId)"
        }
    }

    $apiMetricIds = @($apiMetrics | ForEach-Object { $_.metricId })
    $allowedDataStatuses = @(
        'FRESH', 'STALE', 'NO_DATA', 'UNAVAILABLE', 'WAITING_SOURCE',
        'WAITING_EVALUATION', 'WAITING_EXTERNAL', 'NOT_IMPLEMENTED'
    )
    $to = [DateTimeOffset]::UtcNow
    foreach ($hours in @(1, 6, 24)) {
        $request = @{
            metricIds = $apiMetricIds
            from = $to.AddHours(-$hours).ToString('o')
            to = $to.ToString('o')
            step = '5m'
        } | ConvertTo-Json -Depth 4
        $batch = Invoke-RestMethod `
            -Method Post `
            -Uri "$baseUrl/api/v1/metrics/query/batch" `
            -ContentType 'application/json' `
            -Body $request `
            -TimeoutSec 60
        Assert-Contract ($batch.code -eq 0) "${hours}h batch query returned a nonzero code."
        $results = @($batch.data.PSObject.Properties)
        Assert-Contract ($results.Count -eq $expectedMetricCount) `
            "${hours}h batch query must return $expectedMetricCount results; found $($results.Count)."
        foreach ($property in $results) {
            $result = $property.Value
            foreach ($field in @(
                    'metricId', 'canonicalName', 'window', 'points', 'status',
                    'sourceUpdatedAt', 'freshnessSeconds', 'source', 'thresholdStatus')) {
                Assert-Property $result $field "${hours}h result $($property.Name)"
            }
            Assert-Contract ($allowedDataStatuses -contains $result.status) `
                "${hours}h result $($property.Name) has invalid data status '$($result.status)'."
        }
        $statusSummary = $results |
            Group-Object { $_.Value.status } |
            Sort-Object Name |
            ForEach-Object { '{0}={1}' -f $_.Name, $_.Count }
        Write-Output ("[verify] ${hours}h data statuses: {0}" -f ($statusSummary -join ', '))
    }
}

Write-Output ('VERIFY_OBSERVABILITY_OK metrics={0} corrected_sha256={1}' -f `
    $expectedMetricCount, $correctedHash)
