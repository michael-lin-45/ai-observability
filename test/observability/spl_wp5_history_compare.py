"""Compare synchronized WP-5 history probes without publishing customer data."""
import argparse
from datetime import datetime
import hashlib
import json
from pathlib import Path

METRICS = ('diagnosis', 'accuracy', 'perf', 'token', 'external', 'funnel', 'satisfaction')


def digest(value):
    canonical = json.dumps(value, sort_keys=True, ensure_ascii=False).encode()
    return hashlib.sha256(canonical).hexdigest()


def order_labels(tab):
    # Only the ordering of comma-separated dimension pairs is unspecified.
    # Keep values, duplicates, prose, timestamps, and all list ordering intact.
    for item in tab['historicalReferences']:
        text = item.get('impact') or ''
        labels, sep, suffix = text.removeprefix('用户在 ').partition(' 切片下')
        pairs = labels.split(', ')
        if text.startswith('用户在 ') and sep and all('=' in pair for pair in pairs):
            item['impact'] = '用户在 ' + ', '.join(sorted(pairs)) + sep + suffix


def compare(old, new):
    keys = ('sessions', 'traces', 'conversion', *METRICS)
    if set(old) != set(new) or set(old) != set(keys):
        raise ValueError('Incomplete history snapshot')
    result = {}
    for key in keys:
        before, after = old[key], new[key]
        row = {'oldRaw': digest(before), 'newRaw': digest(after)}
        if key in METRICS:
            row['window'] = {k: before['window'][k] for k in ('from', 'to', 'range')}
            row['observations'] = len(before['observations'])
            row['metrics'] = len(before['metrics'])
            row['evidence'] = before['factEvidenceStatus']
            # Snapshot metadata is created independently by each server.
            # Record both instants and compare every timestamp in the data.
            stamps = [tab.pop('generatedAt') for tab in (before, after)]
            row['generatedAt'] = stamps
            a, b = [datetime.fromisoformat(s.replace('Z', '+00:00')) for s in stamps]
            if abs((a - b).total_seconds()) >= 1:
                raise ValueError(f'Unsynchronized refresh for {key}')
            order_labels(before)
            order_labels(after)
        else:
            row['rows'] = len(before['stages' if key == 'conversion' else 'content'])
        row.update(old=digest(before), new=digest(after))
        row['equal'] = row['old'] == row['new']
        result[key] = row
    return result


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    for arg in ('old', 'new', 'output'):
        parser.add_argument(arg, type=Path)
    args = parser.parse_args()
    summary = compare(*(json.loads(p.read_text(encoding='utf-8')) for p in (args.old, args.new)))
    args.output.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding='utf-8')
    diff = [k for k, v in summary.items() if not v['equal']]
    if diff:
        raise SystemExit(f'History differs: {diff}')
    print(f'Compared {len(summary)} complete responses')
