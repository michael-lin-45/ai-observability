"""Hash source inputs before/after a run. Never retroactively certifies old runs."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import time

ROOT = Path(__file__).resolve().parents[2]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--ui', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    records = []
    repos = []
    scopes = [(ROOT, ['pom.xml', 'src', 'skills', 'test/i18n', 'observability/backend/src',
                      'observability/backend/pom.xml', 'observability/frontend/src',
                      'observability/frontend/package.json', 'observability/frontend/package-lock.json',
                      'observability/frontend/vite.config.js']),
              (args.ui.resolve(strict=True), ['src', 'package.json', 'package-lock.json',
                                             'vite.config.ts', 'tsconfig.json', 'tsconfig.node.json'])]
    for repo, names in scopes:
        repos.append({'path': str(repo), 'head': subprocess.check_output(['git', '-C', str(repo), 'rev-parse', 'HEAD'], text=True).strip()})
        for name in names:
            item = repo / name
            files = item.rglob('*') if item.is_dir() else [item]
            for path in files:
                if path.is_file() and '__pycache__' not in path.parts and path.suffix != '.pyc':
                    records.append({'repo': str(repo), 'path': path.relative_to(repo).as_posix(),
                                    'sha256': hashlib.sha256(path.read_bytes()).hexdigest()})
    result = {'captured_at_ns': time.time_ns(), 'repos': repos,
              'files': sorted(records, key=lambda row: (row['repo'], row['path']))}
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open('x', encoding='utf-8') as target:
        json.dump(result, target, ensure_ascii=False, indent=2)
    print('SOURCE_FILES', len(records))


if __name__ == '__main__':
    main()
