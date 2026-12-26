"""Verify Package X same-window metrics (11 new + First 22), dictionary version, overview, and model-calls summary."""
import argparse
import json
import math
import urllib.parse
from datetime import datetime, timezone
from pathlib import Path

from stack import base, login, system, w
from verify_metrics import FIRST22

NEW11 = [
    'QLT-011',
    'RUN-006',
    'RUN-007',
    'RUN-008',
    'AGT-020',
    'QLT-024',
    'BUS-017',
    'QLT-021',
    'QLT-022',
    'QLT-023',
    'QLT-031',
]


def _get(client, route, **params):
    qs = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
    url = f'{base}/api/v1/{route}' + (f'?{qs}' if qs else '')
    with client.open(url, timeout=45) as response:
        payload = json.load(response)
    if payload.get('code') not in (0, 200, None):
        raise RuntimeError(f'{route} returned code={payload.get("code")} msg={payload.get("message")}')
    return payload.get('data')


def _query_metric(client, metric_id, start, end, step='5m'):
    data = _get(client, 'metrics/query', systemKey=system, metricId=metric_id,
                step=step, **{'from': start, 'to': end})
    raw_points = data.get('points') or []
    points = []
    for p in raw_points:
        val = p.get('value')
        if val is not None:
            assert math.isfinite(val), (metric_id, val)
            assert p.get('systemKey') in (None, system), (metric_id, p.get('systemKey'))
        row = {k: p[k] for k in ('timestamp', 'value', 'count', 'sum', 'p95', 'numerator', 'denominator', 'unit', 'tags')
               if p.get(k) is not None}
        if isinstance(row.get('tags'), dict):
            row['tags'] = {
                tk: tv for tk, tv in row['tags'].items()
                if tk not in ('process_command_line', 'process_executable_path', 'host_name',
                              'os_description', 'process_runtime_description', 'process_pid')
            }
        if val is not None or row.get('count') is not None or row.get('denominator') is not None:
            points.append(row)
    return {
        'metricId': metric_id,
        'status': data.get('status'),
        'source': data.get('source'),
        'unit': data.get('unit'),
        'reason': data.get('reason'),
        'pointCount': len(points),
        'totalRawPoints': len(raw_points),
        'points': points,
    }


def snapshot_feedback(start, end):
    """Lightweight read-only snapshot for F01/F02 between browser clicks."""
    client = login()
    out = {}
    for mid in ('QLT-021', 'QLT-022', 'QLT-023', 'QLT-031', 'BUS-017'):
        res = _query_metric(client, mid, start, end, step='5m')
        out[mid] = res
    return out


def verify_all(start, end, step='5m'):
    delta = datetime.fromisoformat(end) - datetime.fromisoformat(start)
    assert delta.total_seconds() > 0 and delta.total_seconds() % 300 == 0, (start, end)
    client = login()

    versions = _get(client, 'metric-dictionary/versions')
    active_version = None
    if isinstance(versions, list):
        for v in versions:
            if (v.get('state') or v.get('status')) == 'ACTIVE':
                active_version = {k: v.get(k) for k in ('version', 'status', 'sha256', 'contentHash', 'metricCount', 'activatedAt',
                    'versionCode', 'state', 'contentSha256', 'rowCount', 'publishedAt') if k in v}
                break
    elif isinstance(versions, dict):
        active_version = versions

    new11 = {mid: _query_metric(client, mid, start, end, step=step) for mid in NEW11}
    first22 = {mid: _query_metric(client, mid, start, end, step=step) for mid in FIRST22}

    overview = _get(client, 'ai/insights/v2/overview', systemKey=system, range='24h')
    assert overview.get('appliedSystems') == [system], overview.get('appliedSystems')
    summary = overview.get('dataReadiness') or {}
    coverage = {x['metricId']: x['queryStatus'] for x in (overview.get('coverage') or [])}

    aux_summary = {}
    for kind in ('ALL', 'GENERATION', 'EMBEDDING', 'RERANK', 'RECOMMENDATION'):
        data = _get(client, 'ai/model-calls/summary', systemKey=system, modelKind=kind,
                    **{'from': start, 'to': end})
        # Redact any prompt/response fields if ever present (defensive hygiene).
        aux_summary[kind] = {
            'dataScope': data.get('dataScope'),
            'truncated': data.get('truncated'),
            'all': data.get('all'),
            'groups': data.get('groups'),
            'gapCount': len(data.get('gaps') or []),
            'gaps': data.get('gaps'),
            'callCount': len(data.get('calls') or []),
            'callsSample': [
                {k: c.get(k) for k in (
                    'traceId', 'spanId', 'kind', 'model', 'version', 'operation',
                    'durationMs', 'attemptCount', 'retryCount', 'failed', 'degradedEmpty',
                    'outcome', 'statusCode', 'errorCode', 'usageState',
                    'inputTokens', 'outputTokens', 'totalTokens', 'unit',
                    'itemCount', 'candidateCount', 'resultCount',
                ) if c.get(k) is not None}
                for c in (data.get('calls') or [])[:20]
            ],
        }

    return {
        'systemKey': system,
        'window': {'from': start, 'to': end, 'step': step},
        'capturedAt': datetime.now(timezone.utc).isoformat(),
        'activeCatalog': active_version,
        'new11': new11,
        'first22': first22,
        'overview': {
            'generatedAt': overview.get('generatedAt'),
            'window': summary.get('window'),
            'readiness': {k: summary.get(k) for k in ('fresh', 'stale', 'noData', 'waiting', 'unavailable')},
            'new11Coverage': {mid: coverage.get(mid) for mid in NEW11},
            'first22Coverage': {mid: coverage.get(mid) for mid in FIRST22},
        },
        'modelCallsSummary': aux_summary,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('start')
    parser.add_argument('end')
    parser.add_argument('--out', type=Path, default=w / 'evidence-e2e' / 'card-b-metrics.json')
    parser.add_argument('--feedback-only', action='store_true')
    args = parser.parse_args()
    args.out.parent.mkdir(parents=True, exist_ok=True)
    if args.feedback_only:
        report = snapshot_feedback(args.start, args.end)
    else:
        report = verify_all(args.start, args.end)
    args.out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf8')
    if args.feedback_only:
        for k, v in report.items():
            last = v['points'][-1]['value'] if v['points'] else None
            print(f'{k}: status={v["status"]} source={v["source"]} latest={last}')
    else:
        print('ACTIVE catalog:', json.dumps(report['activeCatalog'], ensure_ascii=False))
        print('--- NEW 11 ---')
        for mid in NEW11:
            d = report['new11'][mid]
            last = d['points'][-1]['value'] if d['points'] else None
            print(f'  {mid}: status={d["status"]} source={d["source"]} pts={d["pointCount"]} latest={last} cov={report["overview"]["new11Coverage"].get(mid)}')
        print('--- FIRST 22 ---')
        f22_bad = [mid for mid in FIRST22 if report['first22'][mid]['status'] != 'FRESH' or not report['first22'][mid]['points']]
        print(f'  fresh={len(FIRST22) - len(f22_bad)}/{len(FIRST22)} bad={f22_bad}')
        print('--- MODEL CALLS ALL ---')
        all_info = report['modelCallsSummary']['ALL']
        print('  dataScope=', all_info['dataScope'], 'callCount=', all_info['callCount'], 'groups=', {k: (v or {}).get('logicalCalls') for k, v in (all_info['groups'] or {}).items()})


if __name__ == '__main__':
    main()
