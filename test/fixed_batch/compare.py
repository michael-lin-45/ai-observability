import json
from pathlib import Path
from sys import argv
from ledger import IDS, EXPECTED


def compare(path, group):
    response = json.loads(Path(path).read_text(encoding='utf-8'))
    errors = []
    for mode in ('single', 'batch'):
        for key, expected in zip(IDS, EXPECTED[group]):
            result = response[mode][key]
            summary = result.get('rangeSummary') or {}
            actual = summary.get('value')
            if actual != expected or not result['source'].startswith('fixed-batch/'):
                errors.append([mode, key, expected, actual, result['source']])
            if expected is None and result['points']:
                errors.append([mode, key, 'unexpected points'])
    if response['denied'] != 403:
        errors.append(['scope', response['denied']])
    return errors


if __name__ == '__main__':
    diffs = {k: compare(argv[1]+k+'.json', k) for k in argv[2:]}
    print(json.dumps(diffs, indent=2))
    raise SystemExit(int(any(diffs.values())))
