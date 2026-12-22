# Windows manual stack. No existing password, account file or ACL is changed during validation.
function Assert-ManualAccountFile([string]$Path) {
  & python -I -B (Join-Path $PSScriptRoot 'private_local_file.py') --check $Path
  if ($LASTEXITCODE -ne 0) { throw 'Expected a private, single-link account file owned by this user.' }
}

function Read-ManualAccounts {
  $path = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../tmp/test/jiuwen-manual-durable/accounts.local.txt'))
  Assert-ManualAccountFile $path
  [IO.File]::ReadAllLines($path, [Text.Encoding]::UTF8)
}

function Save-ManualAccounts([string]$Path, [string[]]$Lines) {
  if (!$Lines.Count) { throw 'Empty manual account list.' }
  $OutputEncoding = [Text.UTF8Encoding]::new($false)
  $Lines | & python -I -B (Join-Path $PSScriptRoot 'private_local_file.py') --update-private $Path
  if ($LASTEXITCODE -ne 0) { throw 'Failed to write private manual account file.' }
}

function Get-BcryptHash([string]$Plain, [string]$CryptoJar) {
  $logging = Get-ChildItem -Path (Join-Path $env:USERPROFILE '.m2\repository\commons-logging\commons-logging') -Recurse -Filter 'commons-logging-1*.jar' |
    Sort-Object FullName -Descending | Select-Object -First 1
  if (-not $logging) { throw '找不到 commons-logging，无法生成口令哈希。' }
  $info = [Diagnostics.ProcessStartInfo]::new('java')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.StandardInputEncoding = [Text.UTF8Encoding]::new($false)
  $info.ArgumentList.Add('-cp')
  $info.ArgumentList.Add("$CryptoJar;$($logging.FullName)")
  $info.ArgumentList.Add((Join-Path $PSScriptRoot 'ManualPasswordHash.java'))
  foreach ($name in @($info.Environment.Keys)) {
    if ($name -match 'PASSWORD|TOKEN|SECRET|API_KEY') { [void]$info.Environment.Remove($name) }
  }
  $child = [Diagnostics.Process]::Start($info)
  try {
    $child.StandardInput.Write($Plain)
    $child.StandardInput.Close()
    $hash = $child.StandardOutput.ReadToEnd()
    $child.WaitForExit()
    if ($child.ExitCode -ne 0 -or $hash -cnotmatch '^\{bcrypt\}\$2[aby]\$\d\d\$[./A-Za-z0-9]{53}$') {
      throw '口令哈希失败。'
    }
    return $hash
  } finally {
    $child.Dispose()
  }
}
