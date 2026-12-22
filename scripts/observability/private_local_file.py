"""Private test material in an owned local directory. Never repair existing ACLs implicitly."""
import os
from pathlib import Path
import tempfile
import stat
import subprocess


# Create with the final ACL, before any bytes are written. No credential in argv or env.
_WINDOWS = r"""
$ErrorActionPreference = 'Stop'
$file = [IO.FileInfo]::new($env:WP_PRIVATE_PATH)
$me = [Security.Principal.WindowsIdentity]::GetCurrent().User
if ($env:WP_PRIVATE_MODE -eq 'create') {
    $acl = [Security.AccessControl.FileSecurity]::new()
    $acl.SetOwner($me)
    $acl.SetAccessRuleProtection($true, $false)
    $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($me, 'FullControl', 'Allow'))
    $stream = [IO.FileSystemAclExtensions]::Create($file, 'CreateNew', 'FullControl', 'None', 4096, 'None', $acl)
    try { [Console]::OpenStandardInput().CopyTo($stream) } finally { $stream.Dispose() }
}
$acl = Get-Acl -LiteralPath $file.FullName
$rules = $acl.GetAccessRules($true, $true, [Security.Principal.SecurityIdentifier])
if (!$acl.AreAccessRulesProtected -or $acl.GetOwner([Security.Principal.SecurityIdentifier]) -ne $me -or
    $rules.Count -ne 1 -or $rules[0].IdentityReference -ne $me -or $rules[0].AccessControlType -ne 'Allow') {
    throw 'Private file ACL required'
}
"""


def _windows(path, content=None):
    env = dict(os.environ, WP_PRIVATE_PATH=str(path.absolute()),
               WP_PRIVATE_MODE='create' if content is not None else 'check')
    result = subprocess.run(['pwsh.exe', '-NoProfile', '-NonInteractive', '-Command', _WINDOWS],
                            input=content or b'', capture_output=True, env=env, timeout=30)
    if result.returncode:
        raise PermissionError('Private file ACL required. Use a fresh owned directory or check permissions.')


def require_private(path: Path):
    info = path.lstat()
    if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1:
        raise PermissionError('Expected a regular private file without links')
    if os.name == 'nt':
        _windows(path)
    elif info.st_uid != os.geteuid() or info.st_mode & 0o077:
        raise PermissionError('Private file must be owner-only')


def write_private(path: Path, content: bytes, *, replace=False):
    """Publish a complete owner-only file. Exclusive by default, even for racing creators."""
    if replace and path.is_symlink():
        raise PermissionError('Cannot replace a symlink')
    with tempfile.TemporaryDirectory(dir=path.parent, prefix='.private-') as staging:
        temp = Path(staging) / 'value'
        if os.name == 'nt':
            _windows(temp, content)
        else:
            with os.fdopen(os.open(temp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), 'wb') as out:
                out.write(content)
        if replace:
            temp.replace(path)
        else:
            os.link(temp, path)


if __name__ == '__main__':
    import sys

    import argparse

    parser = argparse.ArgumentParser()
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument('--check', action='store_true', help='verify without reading contents')
    modes.add_argument('--update-private', action='store_true', help='allow updating an existing private file')
    parser.add_argument('path', type=Path)
    args = parser.parse_args()
    if args.check:
        require_private(args.path)
    else:
        existing = args.update_private and os.path.lexists(args.path)
        if existing:
            require_private(args.path)
        payload = sys.stdin.buffer.read()
        if not payload:
            raise SystemExit('Refusing empty input')
        write_private(args.path, payload, replace=existing)
