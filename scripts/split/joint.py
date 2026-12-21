"""Bind the joint lane to two committed delivery trees, including their contract pins."""
import argparse
import hashlib
from pathlib import Path

from contract import validate, require
from delivery import git, owner, verify


def check_source(root, side, ref):
    manifest = verify(root, side)
    revision = git('rev-parse', '--verify', '--end-of-options', ref + '^{commit}').decode().strip()
    require(manifest['commit'] == revision, f'wrong {side} revision')
    expected = {}
    for entry in git('ls-tree', '-rz', '--full-tree', revision).split(b'\0'):
        if entry:
            meta, path = entry.split(b'\t', 1)
            if owner(path.decode()) in (side, 'both'):
                expected[path.decode()] = meta.split()[2].decode()
    require(expected.keys() == manifest['files'].keys(), f'incomplete {side} delivery')
    for path, oid in expected.items():
        data = (root / path).read_bytes()
        actual = hashlib.sha1(b'blob %d\0' % len(data) + data).hexdigest()
        require(oid == actual, f'not a committed input: {path}')
    print(side, revision, len(expected), 'committed inputs')
    return validate(root, side)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for side in ('platform', 'bank'):
        parser.add_argument('--' + side, type=Path, required=True)
        parser.add_argument('--' + side + '-ref', required=True)
    args = parser.parse_args()
    platform = check_source(args.platform, 'platform', args.platform_ref)
    bank = check_source(args.bank, 'bank', args.bank_ref)
    require(platform == bank, 'contract mismatch')
    print('matched', platform['catalog'], platform['sha256']['metric-catalog-v1.yaml'])
