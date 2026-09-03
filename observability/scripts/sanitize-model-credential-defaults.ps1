param(
    [string]$ConfigPath = (Join-Path $PSScriptRoot '..\..\src\main\resources\application.yml')
)

$resolvedPath = [System.IO.Path]::GetFullPath($ConfigPath)
$content = [System.IO.File]::ReadAllText($resolvedPath)
$pattern = '(?m)(^\s*api-key:\s*)\$\{([A-Z0-9_]+):[^}\s]+\}'
$matchCount = [regex]::Matches($content, $pattern).Count

if ($matchCount -lt 1) {
    Write-Output 'sanitized_count=0'
    exit 0
}

$sanitized = [regex]::Replace($content, $pattern, {
    param($match)
    $match.Groups[1].Value + '$' + '{' + $match.Groups[2].Value + ':}'
})

if ([regex]::IsMatch($sanitized, $pattern)) {
    throw 'Fallback model credentials remain after sanitization.'
}

[System.IO.File]::WriteAllText(
    $resolvedPath,
    $sanitized,
    [System.Text.UTF8Encoding]::new($false)
)

Write-Output ('sanitized_count={0}' -f $matchCount)
