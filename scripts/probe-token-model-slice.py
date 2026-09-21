"""现场探测：token 切片里 RUN-011/RUN-012 到底带不带 model 标签。

用途：定性 E2E `P2-3 模型切片不得当总量` 里 `data-row-count` 期望 0 / 实得 1 的口径冲突。
绕代理（本机 Clash 会把 127.0.0.1 也劫持成 10061 假失败）。
"""
import json
import urllib.request

API = 'http://127.0.0.1:9090/api/v1'
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def get(path):
    req = urllib.request.Request(API + path, headers={'Accept': 'application/json'})
    with OPENER.open(req, timeout=30) as r:
        return json.loads(r.read().decode('utf-8'))


def patch(path, body):
    data = json.dumps(body).encode('utf-8')
    req = urllib.request.Request(
        API + path, data=data, method='PATCH',
        headers={'Content-Type': 'application/json', 'Accept': 'application/json'})
    with OPENER.open(req, timeout=30) as r:
        return json.loads(r.read().decode('utf-8'))


try:
    st = get('/settings')
    was = bool(st.get('data', {}).get('aiInsightsEnabled'))
except Exception as exc:  # noqa: BLE001
    print('后端不可达：', exc)
    raise SystemExit(1)

print('aiInsightsEnabled(原) =', was)
if not was:
    print('打开开关:', patch('/settings', {'aiInsightsEnabled': True}).get('data'))

body = get('/ai/insights/v2/tabs/token?range=24h')
print('code =', body.get('code'), '| message =', body.get('message'))
data = body.get('data') or {}
print('snapshotId =', data.get('snapshotId'))
print('dataReadiness =', json.dumps(data.get('dataReadiness'), ensure_ascii=False))
print('metrics 共', len(data.get('metrics') or []), '行')
print('-' * 100)

tok = []
for m in data.get('metrics') or []:
    mid = m.get('metricId')
    sc = m.get('scope') or {}
    mark = '  <== RUN-011/012' if mid in ('RUN-011', 'RUN-012') else ''
    print('%-8s ruleId=%-22s scopeKeys=%s model=%r%s' % (
        mid, m.get('ruleId'), sorted(sc.keys()), sc.get('model'), mark))
    if mid in ('RUN-011', 'RUN-012'):
        tok.append(m)

with_model = [m for m in tok if (m.get('scope') or {}).get('model') is not None]
print('-' * 100)
print('RUN-011/012 行数 =', len(tok), '| 其中带 model =', len(with_model))
print('去重模型集合 =', sorted({m['scope']['model'] for m in with_model}))
print('按实现（modelMatrix 含 SLICELESS 兜底）会渲染的行数 =',
      len({(m.get('scope') or {}).get('model') or '（未带 model 标签）' for m in tok}))
print('按用例（只数带 model 的去重模型数）期望的行数 =', len({m['scope']['model'] for m in with_model}))

if not was:
    print('还原开关:', patch('/settings', {'aiInsightsEnabled': False}).get('data'))
