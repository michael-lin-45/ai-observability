"""探测旧 /ai/conversion-funnel 的返回（用于重写 AIINS-P0-04 的判据）。"""
import json
import urllib.request

API = 'http://127.0.0.1:9090/api/v1'
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def get(path):
    req = urllib.request.Request(API + path, headers={'Accept': 'application/json'})
    try:
        with OPENER.open(req, timeout=20) as r:
            return json.loads(r.read().decode('utf-8'))
    except Exception as exc:  # noqa: BLE001
        return {'__error': str(exc)}


def patch(path, body):
    req = urllib.request.Request(
        API + path, data=json.dumps(body).encode('utf-8'), method='PATCH',
        headers={'Content-Type': 'application/json', 'Accept': 'application/json'})
    with OPENER.open(req, timeout=20) as r:
        return json.loads(r.read().decode('utf-8'))


was = bool(get('/settings').get('data', {}).get('aiInsightsEnabled'))
if not was:
    patch('/settings', {'aiInsightsEnabled': True})

body = get('/ai/conversion-funnel')
print('keys =', sorted(body.keys()))
data = body.get('data') or {}
print('data keys =', sorted(data.keys()))
print(json.dumps(data, ensure_ascii=False, indent=1)[:2500])

print('=' * 90)
f = get('/ai/insights/v2/tabs/funnel?range=24h')
fd = f.get('data') or {}
print('funnel 切片 keys =', sorted(fd.keys()))
print('dataReadiness =', json.dumps(fd.get('dataReadiness'), ensure_ascii=False)[:400])
for m in fd.get('metrics') or []:
    print('  ', m.get('metricId'), '| queryStatus=', m.get('queryStatus'),
          '| ruleId=', m.get('ruleId'), '| value=', m.get('value'), '| hasValue=', m.get('hasValue'))
print('dataBacklog =', json.dumps(fd.get('dataBacklog'), ensure_ascii=False)[:400])

if not was:
    patch('/settings', {'aiInsightsEnabled': False})
