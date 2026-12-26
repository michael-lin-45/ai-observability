"""Read-only verification of one closed interval and the latest 24-hour overview."""
import argparse
import json
import math
import urllib.parse
from datetime import datetime
from stack import login, system, base, w

FIRST22 = """USG-001 USG-002 USG-003 USG-006 USG-011 USG-014 USG-015 USG-016 USG-017
RUN-001 RUN-003 RUN-016 RUN-017 RUN-025 AGT-002
BUS-001 BUS-002 BUS-003 BUS-007 BUS-008 BUS-019 QLT-027""".split()


def verify(start, end):
    delta = datetime.fromisoformat(end) - datetime.fromisoformat(start)
    assert delta.total_seconds() > 0 and delta.total_seconds() % 300 == 0
    assert len(set(FIRST22)) == len(FIRST22) == 22
    client = login()

    def get(route, **params):
        url = base + '/api/v1/' + route + '?' + urllib.parse.urlencode(dict(systemKey=system, **params))
        with client.open(url, timeout=45) as response:
            return json.load(response)['data']

    result = {}
    for mid in FIRST22:
        data = get('metrics/query', metricId=mid, step='5m', **{'from':start, 'to':end})
        points = [p for p in data['points'] if p.get('value') is not None]
        assert all(math.isfinite(p['value']) and p.get('systemKey') in (None,system) for p in points)
        result[mid] = dict(status=data['status'], source=data['source'], points=[
            {key:p[key] for key in ('timestamp','value','count','sum','p95') if p.get(key) is not None}
            for p in points])
    overview = get('ai/insights/v2/overview', range='24h')
    assert overview['appliedSystems'] == [system]
    summary = overview['dataReadiness']
    coverage = {x['metricId']:x['queryStatus'] for x in overview['coverage']}
    return dict(systemKey=system, start=start, end=end, step='5m', metrics=result,
                overview=dict(generatedAt=overview['generatedAt'], window=summary['window'],
                              readiness={k:summary[k] for k in ('fresh','stale','noData','waiting','unavailable')},
                              coverage=coverage))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('start')
    parser.add_argument('end')
    parser.add_argument('--historical', action='store_true',
                        help='Allow explicitly stale samples. Do not require the live snapshot to cover the historical window.')
    args = parser.parse_args()
    report = verify(args.start,args.end)
    filename = 'first22-historical.json' if args.historical else 'first22.json'
    (w/filename).write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf8')
    allowed = {'FRESH','STALE'} if args.historical else {'FRESH'}
    failed = [k for k,d in report['metrics'].items() if d['status'] not in allowed or not d['points']]
    missing = [k for k in FIRST22 if report['overview']['coverage'].get(k)!='FRESH']
    print('query gaps',failed,'live overview not fresh',missing,report['overview']['readiness'])
    assert not failed and (args.historical or not missing)
