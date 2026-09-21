"""探测 QLT-003/025/026 在 v2 overview coverage 里的真实字段（E2E AIINS-P0-01 判据要用）。"""
import json
import urllib.request

API = 'http://127.0.0.1:9090/api/v1'
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def get(path):
    req = urllib.request.Request(API + path, headers={'Accept': 'application/json'})
    with OPENER.open(req, timeout=30) as r:
        return json.loads(r.read().decode('utf-8'))


def patch(path, body):
    req = urllib.request.Request(
        API + path, data=json.dumps(body).encode('utf-8'), method='PATCH',
        headers={'Content-Type': 'application/json', 'Accept': 'application/json'})
    with OPENER.open(req, timeout=30) as r:
        return json.loads(r.read().decode('utf-8'))


was = bool(get('/settings').get('data', {}).get('aiInsightsEnabled'))
if not was:
    patch('/settings', {'aiInsightsEnabled': True})

body = get('/ai/insights/v2/overview?range=24h')
data = body.get('data') or {}
print('code =', body.get('code'), '| keys =', sorted(data.keys()))
cov = data.get('coverage')
print('coverage 条数 =', len(cov) if isinstance(cov, list) else cov)
if isinstance(cov, list) and cov:
    print('样例行：', json.dumps(cov[0], ensure_ascii=False, indent=1)[:1200])
for r in cov or []:
    if r.get('metricId') in ('QLT-003', 'QLT-025', 'QLT-026'):
        print('---', json.dumps(r, ensure_ascii=False))

print('=' * 90)
acc = get('/ai/insights/v2/tabs/accuracy?range=24h').get('data') or {}
print('accuracy 切片 metrics：')
for m in acc.get('metrics') or []:
    print('  ', m.get('metricId'), '| queryStatus=', m.get('queryStatus'),
          '| ruleId=', m.get('ruleId'), '| ruleStatus=', m.get('ruleStatus'),
          '| thresholdStatus=', m.get('thresholdStatus'))

if not was:
    patch('/settings', {'aiInsightsEnabled': False})
