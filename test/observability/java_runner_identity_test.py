"""Use the runner's actual functions against a real owned subprocess, without starting services."""
import json
import subprocess
from pathlib import Path

RUNNER = Path(__file__).parents[2] / 'scripts/observability/verify-jiuwen-java-demo.ps1'


def run_probe(body):
    script = r'''
$ErrorActionPreference = 'Stop'
$tokens = $null; $errors = $null
$ast = [System.Management.Automation.Language.Parser]::ParseFile($args[0], [ref]$tokens, [ref]$errors)
if ($errors.Count) { throw 'Runner parse failed' }
foreach ($name in @('Get-VerifiedIdentity', 'Stop-VerifiedOwned')) {
  $definition = $ast.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | Where-Object Name -eq $name | Select-Object -First 1
  if (-not $definition) { throw 'Identity function absent' }
  Invoke-Expression $definition.Extent.Text
}
$exe = (Get-Command pwsh.exe).Source
$child = Start-Process $exe -ArgumentList @('-NoProfile', '-Command', 'Start-Sleep -Seconds 30') -WindowStyle Hidden -PassThru
try {
  $record = Get-VerifiedIdentity $child.Id $exe
''' + body + r'''
} finally {
  if (-not $child.HasExited) { $child.Kill(); $child.WaitForExit() }
}
'''
    # -Command receives a single literal argument; there is no PowerShell quote nesting at the caller.
    script = script.replace('$args[0]', "'" + str(RUNNER).replace("'", "''") + "'")
    result = subprocess.run(['pwsh', '-NoProfile', '-Command', script], text=True,
                            capture_output=True, timeout=40)
    assert result.returncode == 0, result.stderr
    return json.loads(result.stdout.strip())


def test_identity_has_real_nonempty_executable_and_stops_only_the_owned_child():
    result = run_probe(r'''
  Stop-VerifiedOwned $record
  $child.WaitForExit()
  [pscustomobject]@{ nonempty=[bool]$record.path; samePid=($record.pid -eq $child.Id); stopped=$child.HasExited } | ConvertTo-Json -Compress
''')
    assert result == {'nonempty': True, 'samePid': True, 'stopped': True}


def test_wrong_executable_is_refused_and_preserves_the_child():
    result = run_probe(r'''
  $rejected = $false
  try { Get-VerifiedIdentity $child.Id 'C:/not-owned.exe' | Out-Null } catch { $rejected = $true }
  [pscustomobject]@{ rejected=$rejected; alive=(-not $child.HasExited) } | ConvertTo-Json -Compress
''')
    assert result == {'rejected': True, 'alive': True}


def test_wrong_creation_time_is_refused_and_preserves_the_child():
    result = run_probe(r'''
  $record.startUtc = '2000-01-01T00:00:00.0000000Z'
  $rejected = $false
  try { Stop-VerifiedOwned $record } catch { $rejected = $true }
  [pscustomobject]@{ rejected=$rejected; alive=(-not $child.HasExited) } | ConvertTo-Json -Compress
''')
    assert result == {'rejected': True, 'alive': True}
