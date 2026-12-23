"""Offline source ledger. No application imports, private raw data or network."""
import csv
import hashlib
import json
from pathlib import Path
import sys

IDS = ['RUN-011', 'RUN-012', 'RUN-014', 'RUN-024', 'REL-016', 'REL-001']
EXPECTED = {
    'sample': [None, None, None, None, 20, None],
    'bankA': [8777, 1283, 10060, 2515, 4, None],
    'bankB': [8990, 957, 9947, 2486.75, 4, None],
    'lc': [14, 6, 20, None, None, None],
    'main': [3188, 658, 3846, 480.75, 14, None],
    'full': [5860, 3633, 9493, 1186.625, 14, None],
}


def ledger():
    accepted = ['r1', 'r2']
    calls = [['r1', 'c1', 'answer', 7, 3], ['r2', 'c2', 'answer', 5, 1]]
    # Independently specified receiver points, not translated from the source.
    points = [['REL-016', 1], ['RUN-011', 7], ['RUN-012', 3],
              ['REL-016', 1], ['RUN-011', 5], ['RUN-012', 1]]
    return dict(writers={'A': 'writer-a', 'B': 'writer-b'}, readers={'a': ['A'], 'b': ['B'], 'none': []},
                source=dict(accepted=accepted, calls=calls),
                mixedSource=[['shadow', 'r1'], ['replay', 'r1'], ['conflict', 'r1', 8],
                             ['title', 'orphan'], ['missing-output', 'r3'], ['B', 'r1']],
                receiver=points, durations=[[1250, 'ms'], [0.25, 's'], [1000, 'ms']],
                mixedReceiver=['unit', 'negative', 'bucket-count', 'conflict', 'unknown', 'sentinel'],
                expected={'A': [12, 4, 16, 8, 2, 2/60], 'mixedAccepted': 3, 'mixedAverage': None},
                effective=[f'chat-{i}' for i in range(1, 9)],
                other=[f'mixed-{i}' for i in range(1, 7)], failed=['mixed-5'], historical=EXPECTED)


def verify(evidence):
    with (evidence / '热查询逐点复算.csv').open(encoding='utf-8-sig') as f:
        rows = list(csv.reader(f))[1:]
    assert len(rows) == 145 and len({tuple(r[:4]) for r in rows}) == 12
    errors = []
    for r in rows:
        start, end, span, left, right, _, rule = map(float, r[8:15])
        errors.append(abs((end-start)*(span+left+right)/span - rule))
    assert max(errors) < 1e-7
    chats = [line.split('|') for line in (evidence / 'phase3/逐次对账.md').read_text(
        encoding='utf-8').splitlines() if line.startswith('|chat-')]
    assert [r[1] for r in chats] == ledger()['effective']
    assert len({r[k] for r in chats for k in [3, 5]}) == 16
    amounts = [[int(x) for k in (4, 6) for x in r[k].split('/')] for r in chats]
    assert list(map(sum, amounts)) == [1292, 975, 1315, 1216, 1164, 1284, 1049, 1198]
    assert list(map(sum, zip(*amounts))) == [3188, 658, 2672, 2975]
    return errors


if __name__ == '__main__':
    out = Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=False)
    for name, data in [('ledger', ledger()), ('errors', verify(Path(sys.argv[1])))]:
        payload = json.dumps(data, sort_keys=True, indent=2).encode()
        (out / (name+'.json')).write_bytes(payload)
        print(name, hashlib.sha256(payload).hexdigest())
