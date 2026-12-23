"""Bind the independently approved cohort to an immutable CSV export, outside the product DB.

The export is not a source of cohort membership, completeness or accepted request IDs.
Only use timestamp columns documented as UTC+08:00 wall times.
"""
import csv
from datetime import datetime, timedelta
import hashlib
import json
from pathlib import Path
import sys


def instant(value):
    t = datetime.fromisoformat(value) - timedelta(hours=8)
    precision = 'microseconds' if t.microsecond % 1000 else 'milliseconds' if t.microsecond else 'seconds'
    return t.isoformat(timespec=precision) + 'Z'


def bind(batch, source, expected_sha, zero_origins):
    if hashlib.sha256(source.read_bytes()).hexdigest() != expected_sha:
        raise ValueError('source digest changed')
    proofs = []
    with source.open(encoding='utf-8-sig') as f:
        for r in csv.DictReader(f):
            if r['system_key'] != batch['system'] or r['metric_id'] not in ('RUN-011','RUN-012','REL-016'):
                continue
            fields = [r['system_key'], r['metric_id'], r['fingerprint'], instant(r['window_start']),
                      instant(r['window_end']), r['temporality'], r['metric_value'], r['tags_json'],
                      r['source_series_key'], r['source']]
            digest = hashlib.sha256('\n'.join(fields).encode()).hexdigest()
            proofs.append(dict(fingerprint=r['fingerprint'], partition='export', sequence=len(proofs)+1,
                               zeroOrigin=r['fingerprint'] in zero_origins, digest=digest))
    keys = {p['fingerprint'] for p in proofs}
    if len(keys) != len(proofs) or not set(zero_origins) <= keys:
        raise ValueError('duplicate identity or missing origin')
    # This is the position in the sealed export only. It cannot prove continuity upstream.
    if batch['lastSequence'] != {'export': len(proofs)}:
        raise ValueError('export cardinality does not match approved ledger')
    return dict(batch, proofs=proofs)


if __name__ == '__main__':
    plan = json.loads(Path(sys.argv[1]).read_text(encoding='utf-8'))
    result = [bind(item['batch'], Path(item['csv']), item['sha256'], item['zeroOrigins']) for item in plan]
    with Path(sys.argv[2]).open('x', encoding='utf-8') as out:
        json.dump(result, out, indent=1)
