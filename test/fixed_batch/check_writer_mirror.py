"""Check the isolated writer-mirror evidence against vectors.py, never against a query-derived oracle."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re


def expected_facts():
    facts = Counter()
    for domain in 'ab':
        for encoding in range(2):
            values = {'REL-016': [1, 1], 'RUN-011': [7, 5], 'RUN-012': [3, 1],
                      'RUN-005': [1250, 250, 1000]}
            if domain == 'b':
                values['RUN-012'].append(0)
            for metric, points in values.items():
                model = '' if metric == 'REL-016' else domain + str(encoding)
                for value in points:
                    facts['m1-' + domain, metric, value, model] += 1
    return facts


def check(prefix):
    def read(suffix):
        return Path(str(prefix) + suffix).read_text(encoding='utf-8')

    def samples(name, keys):
        rows = json.loads(read(name + '.json'))
        result = {tuple(row['metric'][k] for k in keys): float(row['value'][1]) for row in rows}
        if len(result) != len(rows):
            raise ValueError('duplicate series in ' + name)
        return result

    expected = expected_facts()
    actual = Counter()
    counts, sums = Counter(), Counter()
    for (system, metric, value, _), n in expected.items():
        counts[system, metric] += n
        sums[system, metric] += n * value
    lines = read('.out').splitlines()
    for line in lines:
        fields = line.split('|')
        if len(fields) != 8:
            continue
        system, metric, value, count, total, tags, _, _ = fields
        if metric == 'RUN-005' and (float(count) != 1 or float(total) != float(value)):
            raise ValueError('histogram sample mismatch')
        actual[system, metric, float(value), json.loads(tags).get('model', '')] += 1

    dimensions = ['system_key', 'metric_id']
    checks = {
        'facts': actual == expected,
        'unchanged_on_replay': read('before.prom') == read('after.prom'),
        'scrape': samples('up', []) == {(): 1},
        'count': samples('lab_fact_count', dimensions) == dict(counts),
        'sum': samples('lab_fact_sum', dimensions) == dict(sums),
        'rule': samples('m11_admitted', ['system_key']) == {('m1-a',): 18, ('m1-b',): 20},
        'unexpected': not samples('m11_unexpected', []),
        'partial': sorted(map(int, re.findall(r'"dropped_data_points":\s*(\d+)', read('.collector'))))
                   == [18, 18, 27, 27],
        'authentication': sorted(line for line in lines if line.startswith('denials '))
                          == [f'denials {d} {n} [401] [401] [401] [403]' for d in 'ab' for n in range(2)],
    }
    print(json.dumps(dict(expected=sum(expected.values()), observed=sum(actual.values()),
                          missing=sum((expected - actual).values()), extra=sum((actual - expected).values()),
                          checks=checks), sort_keys=True))
    return all(checks.values())


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('prefix', type=Path)
    raise SystemExit(0 if check(parser.parse_args().prefix) else 1)
