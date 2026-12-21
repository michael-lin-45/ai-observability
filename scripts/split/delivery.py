"""Export a pinned platform or bank tree without a Git repository. Python 3.11+."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[2]
CONTROL = 'delivery.json'
COMMON = ['test/split/suite.py', 'scripts/split/contract.py', '.gitattributes']
PLATFORM = ['test/split/P.json', 'observability/', 'adapters/', 'config/', 'tools/observability/',
            'scripts/deploy/observability/']
BANK = ['test/split/A.json', 'demo/', 'scripts/deploy/demo-mobile-bank/', 'scripts/wealth/',
        'scripts/seed/market_insight.py', 'scripts/market_insight.py', 'mvnw', 'mvnw.cmd',
        'test/observability/spl_wp7_source.py', 'docs/tests/observability/fixtures/wealth-fixtures.json',
        'test/observability/fixtures/jiuwen_dual_stack_fixture.json']
PRIVATE = re.compile(r'(^|/)(\.env($|\.(?!.*example$))|[^/]*\.local(?:\.|$)|[^/]*\.(db|db\..*|sqlite3?|pem|key|p12|pfx|jks|jar|pfx|log|exe|class|py[co])$|__pycache__/|node_modules/|target/|\.git/)', re.I)
ARCHIVE = ('demo/mobile-bank-jiuwen-java/adapter/legacy-root/',
           'demo/mobile-bank-jiuwen-java/adapter/owned-sdk/')


def matches(path, entries):
    return any(path.startswith(p) if p.endswith('/') else path == p for p in entries)


def owner(path):
    if PRIVATE.search(path) or re.search(
            r'(^|/)(application-local(?!\.example\.ya?ml$)[^/]*\.ya?ml|[^/]+\.(db|sqlite3?)[.-].+)$', path, re.I):
        return 'excluded'
    if path.startswith(ARCHIVE) and not path.startswith(ARCHIVE[1] + 'wp7/'):
        return 'archive'
    if matches(path, COMMON):
        return 'both'
    if matches(path, PLATFORM):
        return 'platform'
    if matches(path, BANK):
        return 'bank'
    return 'integration'


def digest(data):
    return hashlib.sha256(data).hexdigest()


def git(*args, source=ROOT):
    return subprocess.check_output(['git', '-C', source, *args], env=git_env())


def git_env():
    # Do not let an enclosing CI checkout redirect a different source's object lookup.
    return {k: v for k, v in os.environ.items() if not k.startswith('GIT_')} | {'GIT_NO_REPLACE_OBJECTS': '1'}


def resolve(source, ref):
    source = source.resolve(strict=True)
    top = git('rev-parse', '--show-toplevel', source=source).decode().strip()
    if Path(top).resolve() != source:
        raise ValueError('source must be a checkout root')
    return git('rev-parse', '--verify', '--end-of-options', ref + '^{commit}', source=source).decode().strip()


def inputs(side, source, revision):
    records = git('ls-tree', '-rz', '--full-tree', revision, source=source).split(b'\0')
    files = {}
    for item in records:
        if not item:
            continue
        meta, raw = item.split(b'\t', 1)
        path = raw.decode()
        if owner(path) not in (side, 'both'):
            continue
        mode, kind, oid = meta.split()
        if kind != b'blob' or mode not in (b'100644', b'100755'):
            raise ValueError(f'Unexpected linked input {path}')
        files[path] = (mode, oid)
    anchor = 'observability/docs/contracts/contract-v1.lock.json' if side == 'platform' else (
        'demo/mobile-bank-spring-ai/src/main/resources/observability/contract-v1.lock.json')
    if anchor not in files:
        raise ValueError(f'wrong source for {side}')
    return files


def export(side, output, ref, source=ROOT, version=None):
    revision = resolve(source, ref)
    files = inputs(side, source, revision)
    output.mkdir(parents=True, exist_ok=False)
    manifest = {'format': 2, 'owner': side, 'version': version or revision, 'commit': revision, 'files': {}}
    # Read committed blobs, without smudge filters, local modifications or ignored files.
    with subprocess.Popen(['git', '-C', source, 'cat-file', '--batch'], env=git_env(), stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE) as batch:
        for path, (mode, oid) in files.items():
            batch.stdin.write(oid + b'\n')
            batch.stdin.flush()
            got, kind, length = batch.stdout.readline().split()
            data = batch.stdout.read(int(length))
            if got != oid or kind != b'blob' or len(data) != int(length) or batch.stdout.read(1) != b'\n':
                raise ValueError(path)
            dest = output / path
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(data)
            if os.name != 'nt' and mode == b'100755':
                dest.chmod(0o755)
            manifest['files'][path] = digest(data)
        batch.stdin.close()
        if batch.wait():
            raise RuntimeError('Git object read failed')
    (output / CONTROL).write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n', encoding='utf8')
    print(side, revision, len(files), output, digest((output / CONTROL).read_bytes()))


def verify(root, side):
    root = root.resolve()
    for entry in root.rglob('*'):
        if entry.is_symlink() or getattr(entry, 'is_junction', lambda: False)():
            raise ValueError(f'linked input {entry}')
    info = json.loads((root / CONTROL).read_text(encoding='utf8'))
    if info['owner'] != side or info['format'] != 2 or not info['version'] or not info['files'] or not re.fullmatch('[0-9a-f]{40}', info['commit']):
        raise ValueError('Wrong delivery')
    if (root / '.git').exists() or (root / ('demo' if side == 'platform' else 'observability')).exists():
        raise ValueError('Source isolation violated')
    actual = {p.relative_to(root).as_posix() for p in root.rglob('*') if p.is_file()}
    if actual != set(info['files']) | {CONTROL}:
        raise ValueError('missing or undeclared delivery file')
    for path, expected in info['files'].items():
        f = root / path
        if (owner(path) not in (side, 'both') or not f.resolve().is_relative_to(root)
                or digest(f.read_bytes()) != expected):
            raise ValueError(f'Invalid input: {path}')
    return info


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['export', 'verify', 'inventory'])
    parser.add_argument('side', choices=['platform', 'bank', 'all'])
    parser.add_argument('output', type=Path)
    parser.add_argument('--ref', default='HEAD')
    parser.add_argument('--source', type=Path, default=ROOT)
    parser.add_argument('--version')
    args = parser.parse_args()
    if args.action == 'inventory':
        names = git('ls-tree', '-rz', '--name-only', resolve(args.source, args.ref), source=args.source).decode().strip('\0').split('\0')
        args.output.write_text(''.join(f'{owner(p)}\t{p}\n' for p in names), encoding='utf8')
    elif args.side == 'all':
        parser.error('select a side')
    elif args.action == 'verify':
        print('verified', verify(args.output, args.side)['commit'])
    else:
        export(args.side, args.output.resolve(), args.ref, args.source, args.version)
