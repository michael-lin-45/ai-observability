"""Verify separately pinned Git sources and exported assets before running joint checks."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import sys

from contract import require, validate
from delivery import CONTROL, ROOT, digest, inputs, resolve, verify


def check_source(root, side, source, ref, version, sha256):
    require(re.fullmatch('[a-f0-9]{40}', ref), f'pin full {side} commit')
    revision = resolve(source, ref)
    expected = inputs(side, source, revision)
    require(digest((root / CONTROL).read_bytes()) == sha256, f'wrong {side} manifest digest')
    manifest = verify(root, side)
    require(manifest['commit'] == revision, f'wrong {side} revision')
    require(manifest['version'] == version, f'wrong {side} version')
    require(expected.keys() == manifest['files'].keys(), f'incomplete {side} delivery')
    for path, (mode, oid) in expected.items():
        file = root / path
        data = file.read_bytes()
        actual = hashlib.sha1(b'blob %d\0' % len(data) + data).hexdigest()
        require(oid.decode() == actual, f'not a committed input: {path}')
        if os.name != 'nt':
            require(bool(file.stat().st_mode & 0o111) == (mode == b'100755'), f'wrong mode: {path}')
    print(side, revision, version, sha256, len(expected), 'committed inputs', flush=True)
    return validate(root, side)


def check_pair(platform, bank):
    require(platform == bank, 'contract mismatch')
    print('matched', platform['catalog'], platform['sha256']['metric-catalog-v1.yaml'], flush=True)


def check_artifact(path, expected):
    with Path(path).open('rb') as stream:
        require(hashlib.file_digest(stream, 'sha256').hexdigest() == expected, f'wrong artifact digest: {path}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for side in ('platform', 'bank'):
        for key in ('', '-source', '-ref', '-version', '-sha256'):
            parser.add_argument('--' + side + key, type=Path if key in ('', '-source') else str, required=True)
        parser.add_argument('--' + side + '-artifact', nargs=2, action='append', metavar=('FILE', 'SHA256'))
    parser.add_argument('--mall', action='store_true', help='execute both offline compatibility suites')
    args = parser.parse_args()
    receipts = []
    for side in ('platform', 'bank'):
        root = getattr(args, side).resolve(strict=True)
        receipts.append(check_source(root, side, *(getattr(args, side + '_' + k)
                                                  for k in ('source', 'ref', 'version', 'sha256'))))
        for artifact in getattr(args, side + '_artifact') or []:
            check_artifact(*artifact)
    check_pair(*receipts)
    if args.mall:
        sys.path.insert(0, str(ROOT / 'test/split'))
        import suite
        roots = {'P': args.platform.resolve(), 'A': args.bank.resolve(), 'J': ROOT}
        require((roots['P'] / 'adapters/langchain-py/requirements.lock').read_bytes() ==
                (roots['A'] / 'demo/credit-mall-langchain/requirements.lock').read_bytes(), 'SDK lock mismatch')
        for framework in ('langchain', 'dify'):
            suite.execute('J-' + framework, roots)


if __name__ == '__main__':
    main()
