"""Offline checks for the M1 committed-window cutover. No network or credentials."""
from collections import Counter
from pathlib import Path
import argparse
import json
import math
import re

from check_writer_mirror import expected_facts


def verify(prefix, extended_histograms=False):
    def read(suffix):
        return Path(str(prefix) + suffix).read_text(encoding='utf-8')

    def series(name, dimensions):
        rows = json.loads(read(name + '.json'))
        data = {tuple(r['metric'].get(k, '') for k in dimensions): float(r['value'][1]) for r in rows}
        if len(rows) != len(data):
            raise ValueError('Unexpected duplicate series for ' + name)
        return data

    lines = read('.out').splitlines()
    observed = Counter()
    for line in lines:
        fields = line.split('|')
        if len(fields) == 8:
            system, metric, value, count, total, tags, _, _ = fields
            if metric == 'RUN-005' and (float(count) != 1 or float(total) != float(value)):
                raise ValueError('wrong duration population')
            observed[system, metric, float(value), json.loads(tags).get('model', '')] += 1
    expected = expected_facts()
    counts = Counter()
    for (system, metric, _, _), n in expected.items():
        counts[system, metric] += n
    dims = ['system_key', 'metric_id', 'model', 'gen_ai_token_type', 'statistic', 'window']
    raw = series('workbuddy_committed_window', dims)
    recorded = series('workbuddy_metric_window_value', dims)
    checks = {
        'denials': sorted(line for line in lines if line.startswith('denials '))
                   == [f'denials {s} {n} [401] [401] [401] [403]' for s in 'ab' for n in range(2)],
        'partial': sorted(map(int, re.findall(r'"dropped_data_points":\s*(\d+)', read('.collector'))))
                   == ([27] * 4 if extended_histograms else [18, 18, 27, 27]),
        'facts': observed == expected,
        'replay': read('before.prom') == read('after.prom'),
        'scrape_auth': lines.count('scrape denial 401') == 2,
        'up': series('up', []) == {(): 1},
        'admitted': series('workbuddy_committed_points_raw', dims[:2]) == dict(counts),
        'rule_totals': series('workbuddy_committed_points_rule', ['system_key']) == {('m1-a',):18, ('m1-b',):20},
        'no_raw': not series('workbuddy_dify_request_count_total', []) and not series('workbuddy_ai_agent_http_request_count_total', []),
        'rule_matches_scrape': bool(raw) and raw == recorded,
        'revocation': 'revoked workbuddy:metric:window_value []' in lines
                      and any(line.startswith('revoked up ') and "'0'" in line for line in lines),
        'recovery': any(line.startswith('restored workbuddy:committed:points ') and "'18'" in line and "'20'" in line for line in lines),
    }
    if extended_histograms:
        # Nine additional invalid points per A batch, over two encodings and two routes.
        reasons = Counter()
        for line in lines:
            parts = line.split('|')
            if len(parts) == 5 and parts[:2] == ['m1-a', 'gen_ai.client.operation.duration']:
                reasons[parts[2]] += int(parts[3])
        checks['histogram_reasons'] = reasons == {
            'INVALID_BUCKET_BOUND': 12, 'INVALID_BUCKET_COUNT': 8, 'INVALID_BUCKET_SHAPE': 4,
            'INVALID_HISTOGRAM_VALUE': 8, 'CLOCK_SKEW_NEGATIVE_DURATION': 4}
    wanted = {}
    for suffix in 'ab':
        system = 'm1-' + suffix
        wanted[system, 'REL-016', '', '', 'value', '5m'] = 4
        for model in [suffix + '0', suffix + '1']:
            wanted[system, 'RUN-011', model, 'input', 'value', '5m'] = 12
            wanted[system, 'RUN-012', model, 'output', 'value', '5m'] = 4
            for stat, value in [('count', 3), ('sum', 2500), ('value', 2500 / 3)]:
                wanted[system, 'RUN-005', model, '', stat, '5m'] = value
        data = json.loads(read(suffix + '-query.json'))
        checks[suffix + '_acl'] = suffix + ' cross 403' in lines
        checks[suffix + '_source'] = all(v['source'] == 'prometheus' for v in data.values())
        for metric, vals in {'RUN-011':[12,12], 'RUN-012':[4,4], 'REL-016':[4], 'RUN-005':[2500/3,2500/3]}.items():
            pts = data[metric]['points']
            checks[suffix + '_' + metric] = (len(pts) == len(vals) and all(
                p['systemKey'] == system and math.isclose(p['value'], v)
                and (metric != 'RUN-005' or (p['count'] == 3 and p['sum'] == 2500))
                for p, v in zip(pts, vals)))
    checks['window_values'] = all(k in recorded and math.isclose(recorded[k], v) for k, v in wanted.items())
    checks['no_extra'] = all(k in wanted or (k[4] in ('p50','p95','p99') and k[:4]+('value','5m') in wanted
                                              and k[1] == 'RUN-005' and k[-1] == '5m') for k in recorded)
    print(json.dumps(dict(observed=sum(observed.values()), missing=sum((expected-observed).values()),
                          extra=sum((observed-expected).values()), series=len(raw), checks=checks), sort_keys=True))
    return all(checks.values())


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('prefix', type=Path)
    parser.add_argument('--extended-histograms', action='store_true')
    args = parser.parse_args()
    raise SystemExit(0 if verify(args.prefix, args.extended_histograms) else 1)
