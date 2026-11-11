"""Stage and rehearse a Jiuwen carrier source upgrade in a create-only directory."""

import argparse
import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath, PureWindowsPath
import re
import subprocess
import sys
import zipfile


DEMOS = (
    'fast-intent-versatile-routing-demo',
    'bank-intent-acceptance-demo',
    'versatile-controller-handoff-demo',
)
WORKSPACE = Path(__file__).resolve().parents[2]
SCANNER = WORKSPACE / 'test/observability/secret_scan.py'


def git(repo, *args):
    return subprocess.run(
        ['git', '--no-optional-locks', '-C', str(repo), *args],
        check=True, stdout=subprocess.PIPE,
    ).stdout


def pin_sources(repo, baseline, candidate, upstream_ref):
    if not upstream_ref.startswith('refs/remotes/'):
        raise ValueError('Use a trusted local remote-tracking ref for the upstream source')
    upstream = git(repo, 'show-ref', '--verify', '--hash', upstream_ref).decode().strip()
    for revision in (baseline, candidate):
        if not re.fullmatch(r'[0-9a-f]{40}', revision) or git(repo, 'cat-file', '-t', revision).strip() != b'commit':
            raise ValueError('Each source must be a full commit SHA')
    git(repo, 'merge-base', '--is-ancestor', baseline, candidate)
    git(repo, 'merge-base', '--is-ancestor', candidate, upstream)
    return upstream


def archive_files(repo, tree):
    entries = git(repo, 'ls-tree', '-r', '-z', tree).split(b'\0')[:-1]
    modes = {}
    for entry in entries:
        metadata, raw_name = entry.split(b'\t', 1)
        name = raw_name.decode('utf-8')
        path = PurePosixPath(name)
        if (metadata.split()[:2] not in ([b'100644', b'blob'], [b'100755', b'blob'])
                or path.as_posix() != name or path.is_absolute() or '..' in path.parts
                or any(':' in part or '\\' in part or part.endswith((' ', '.'))
                       or PureWindowsPath(part).is_reserved() for part in path.parts)):
            raise ValueError(f'Unsupported snapshot entry: {name}')
        modes[name] = metadata.split()[0].decode()
    if 'pom.xml' not in modes or len({name.casefold() for name in modes}) != len(modes):
        raise ValueError(f'Incomplete or case-colliding demo tree: {tree}')
    with zipfile.ZipFile(io.BytesIO(git(repo, 'archive', '--format=zip', tree))) as archive:
        files = [item.filename for item in archive.infolist() if not item.is_dir()]
        if len(files) != len(modes) or set(files) != set(modes):
            raise ValueError(f'Archive contents differ from the Git tree: {tree}')
        return {name: (modes[name], archive.read(name)) for name in sorted(modes)}


def file_hashes(root):
    return {path.relative_to(root).as_posix(): hashlib.sha256(path.read_bytes()).hexdigest()
            for path in sorted(root.rglob('*')) if path.is_file()}


def write_json(path, value):
    with path.open('x', encoding='utf-8') as stream:
        json.dump(value, stream, ensure_ascii=False, indent=2)
        stream.write('\n')


def stage_bundle(repo, revision, root, waivers):
    root.mkdir()
    upstream = root / 'upstream'
    trees = {}
    expected = {}
    modes = {}
    copyright_files = 0
    for demo in DEMOS:
        ref = f'{revision}:common/example/{demo}'
        tree = git(repo, 'rev-parse', '--verify', ref).decode().strip()
        trees[demo] = tree
        for name, (mode, data) in archive_files(repo, tree).items():
            target = upstream / demo / name
            target.parent.mkdir(parents=True, exist_ok=True)
            with target.open('xb') as stream:
                stream.write(data)
            if mode == '100755':
                target.chmod(0o755)
        for name, (mode, data) in archive_files(repo, tree).items():
            expected[f'{demo}/{name}'] = hashlib.sha256(data).hexdigest()
            modes[f'{demo}/{name}'] = mode
            copyright_files += bool(re.search(rb'copyright|\bSPDX-License-Identifier\b', data, re.I))
    if file_hashes(upstream) != expected:
        raise ValueError('Independent archive does not match staged files')
    command = [sys.executable, '-B', '-X', 'utf8', str(SCANNER)]
    if waivers:
        command.extend(['--waive-list', str(waivers)])
    with (root / 'scan.log').open('xb') as output:
        subprocess.run([*command, str(upstream)], stdout=output, stderr=subprocess.STDOUT, check=True)
    if file_hashes(upstream) != expected:
        raise ValueError('Staged source changed after scanning')
    commit_date = git(repo, 'show', '-s', '--format=%cI', revision).decode().strip()
    manifest = {'sourceCommit': revision, 'commitDate': commit_date, 'trees': trees,
                'files': expected, 'gitModes': modes, 'copyrightFiles': copyright_files, 'scanExit': 0}
    write_json(root / 'manifest.json', manifest)
    (root / 'VENDOR.md').write_text(
        f'# Private carrier snapshot\n\nSource commit `{revision}`. '
        f'{len(expected)} files and {copyright_files} copyright or SPDX matches.\n',
        encoding='utf-8',
    )
    return manifest


def source_delta(before, after):
    old, new = before['files'], after['files']
    delta = {demo: {} for demo in DEMOS}
    for path in sorted(old.keys() | new.keys()):
        if old.get(path) == new.get(path) and before['gitModes'].get(path) == after['gitModes'].get(path):
            continue
        demo = path.split('/', 1)[0]
        delta[demo][path] = 'added' if path not in old else 'deleted' if path not in new else 'modified'
    return delta


def rehearse_switch(root, after_switch):
    """Switch and restore entire bundles. The caller owns this private root."""
    current, staged, backup = (root / name for name in ('baseline', 'candidate', 'backup'))
    original, replacement = file_hashes(current), file_hashes(staged)
    if backup.exists():
        raise ValueError('Backup path already exists')
    current.rename(backup)
    try:
        staged.rename(current)
        if file_hashes(current) != replacement:
            raise ValueError('Activated bundle differs from the staged bundle')
        after_switch(current)
    finally:
        if not staged.exists():
            current.rename(staged)
        backup.rename(current)
        if file_hashes(current) != original or file_hashes(staged) != replacement:
            raise ValueError('Restored bundle bytes differ from their starting state')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source-repo', type=Path, required=True)
    parser.add_argument('--upstream-ref', default='refs/remotes/origin/common')
    parser.add_argument('--baseline', required=True)
    parser.add_argument('--candidate', required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--waive-list', type=Path)
    parser.add_argument('--rehearse', action='store_true', help='Exercise only the private directory switch')
    args = parser.parse_args(argv)
    try:
        upstream = pin_sources(args.source_repo, args.baseline, args.candidate, args.upstream_ref)
        if os.path.lexists(args.output):
            raise FileExistsError(f'Private output already exists: {args.output}')
        output = args.output.resolve()
        source_root = Path(git(args.source_repo, 'rev-parse', '--show-toplevel').decode('utf-8').strip()).resolve()
        if (output.is_relative_to(source_root)
                or (output.is_relative_to(WORKSPACE) and not output.is_relative_to(WORKSPACE / 'tmp/test'))):
            raise ValueError('Use a private output outside source trees or under the workspace tmp/test')
        output.mkdir()
        waivers = None
        if args.waive_list:
            waivers = output / 'upstream-waivers.tsv'
            waivers.write_bytes(args.waive_list.read_bytes())
        baseline = stage_bundle(args.source_repo, args.baseline, output / 'baseline', waivers)
        candidate = stage_bundle(args.source_repo, args.candidate, output / 'candidate', waivers)
        delta = source_delta(baseline, candidate)
        rehearsal = 'NOT_RUN'
        if args.rehearse and any(delta.values()):
            rehearse_switch(output, lambda current: print(f'Activated private bundle {current}'))
            rehearsal = 'PASS'
        write_json(output / 'receipt.json', {
            'upstreamRef': args.upstream_ref, 'upstreamCommit': upstream,
            'baseline': args.baseline, 'candidate': args.candidate, 'delta': delta,
            'waiverSha256': hashlib.sha256(waivers.read_bytes()).hexdigest() if waivers else None,
            'privateDirectoryRehearsal': rehearsal, 'adapterBuild': 'NOT_RUN',
            'nativeWindow': 'NOT_RUN', 'formalCar11': 'NOT_RUN',
        })
    except (OSError, ValueError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        parser.exit(1, f'Snapshot preparation failed: {error}\n')
    return 0


if __name__ == '__main__':
    sys.exit(main())
