"""探测 funnel 切片的 displayName 与旧漏斗阶段名是否撞车（AIINS-P0-04 判据要避坑）。"""
import json
import urllib.request

API = 'http://127.0.0.1:9090/api/v1'
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def get(path):
    req = urllib.request.Request(API + path, headers={'Accept': 'application/json'})
    with OPENER.open(req, timeout=20) as r:
        return json.loads(r.read().decode('utf-8'))


def patch(path, body):
    req = urllib.request.Request(
        API + path, data=json.dumps(body).encode('utf-8'), method='PATCH',
        headers={'Content-Type': 'application/json', 'Accept': 'application/json'})
    with OPENER.open(req, timeout=20) as r:
        return json.loads(r.read().decode('utf-8'))


was = bool(get('/settings').get('data', {}).get('aiInsightsEnabled'))
if not was:
    patch('/settings', {'aiInsightsEnabled': True})

legacy = get('/ai/conversion-funnel').get('data') or {}
stages = [s.get('stage') for s in (legacy.get('stages') or [])]
print('旧漏斗阶段名 =', stages)

fd = (get('/ai/insights/v2/tabs/funnel?range=24h').get('data') or {}).get('metrics') or []
print('funnel 切片 displayName：')
names = []
for m in fd:
    names.append(m.get('displayName'))
    print('  ', m.get('metricId'), '|', m.get('displayName'))

print('-' * 80)
collide = [s for s in stages if any(s and s in (n or '') for n in names)]
print('与切片 displayName 撞车的阶段名 =', collide)

cov = (get('/ai/insights/v2/overview?range=24h').get('data') or {}).get('coverage') or []
print('BUS-002/003/007/008/009/012/017 在目录中的 displayName：')
for r in cov:
    if r.get('metricId') in ('BUS-002', 'BUS-003', 'BUS-007', 'BUS-008', 'BUS-009', 'BUS-012', 'BUS-017'):
        print('  ', r.get('metricId'), '|', r.get('displayName'), '|', r.get('queryStatus'))

if not was:
    patch('/settings', {'aiInsightsEnabled': False})
