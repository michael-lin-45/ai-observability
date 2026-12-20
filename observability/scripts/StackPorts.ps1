# Local demos may run side-by-side. Apply the same offset to probes,
# clients, exporters and listeners. Never edit the distributed YAML in place.
function Get-StackPorts {
  $offset = [int]$env:OBS_STACK_PORT_OFFSET
  if ($offset -lt 0 -or $offset -gt 47445) { throw 'Invalid OBS_STACK_PORT_OFFSET' }
  @{
    Api = 9090 + $offset; Management = 9092 + $offset; Ui = 8765 + $offset
    Health = 13133 + $offset; Prometheus = 9091 + $offset; Agent = 8080 + $offset
    Grpc = 4317 + $offset; Http = 4318 + $offset; Tool = 4319 + $offset
    Spring = 18085 + $offset; Jiuwen = 18090 + $offset
    JiuwenUi = 5187 + $offset; SpringUi = 5188 + $offset
    Metrics = 9464 + $offset; Internal = 8887 + $offset
  }
}

function New-StackConfiguration([string]$Source, [string]$Directory) {
  $offset = [int]$env:OBS_STACK_PORT_OFFSET
  $text = [IO.File]::ReadAllText($Source).Replace('0.0.0.0:', '127.0.0.1:')
  $text = [regex]::Replace($text, '(?<=127\.0\.0\.1:)(4317|4318|4319|9090|9464|13133)\b|(?<=port: )8887\b', {
    param($match)
    [string]([int]$match.Value + $offset)
  })
  $destination = Join-Path $Directory (Split-Path -Leaf $Source)
  if ([IO.Path]::GetFullPath($Source) -eq [IO.Path]::GetFullPath($destination)) {
    throw 'Runtime configuration must be separate from its source'
  }
  [IO.File]::WriteAllText($destination, $text)
  if ($Source -like '*prometheus.yml') {
    foreach ($name in @('recording-rules.yml','alert-rules.yml')) {
      Copy-Item -LiteralPath (Join-Path (Split-Path -Parent $Source) $name) -Destination $Directory
    }
  }
  return $destination
}
