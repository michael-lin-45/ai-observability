"""探测 /invocations 旧 seed 台账的形状（用于把「seed 数字不得出现」写成数据驱动断言）。"""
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


for path in ('/invocations?category=all', '/invocations?category=mcp'):
    body = get(path)
    print('=' * 90)
    print(path, '| keys =', sorted(body.keys()))
    data = body.get('data')
    if isinstance(data, dict):
        data = data.get('records') or data.get('list') or data.get('rows') or data
    print('数据类型:', type(data).__name__, '| 条数:', len(data) if isinstance(data, list) else '—')
    if isinstance(data, list):
        for row in data[:12]:
            print('  ', json.dumps(row, ensure_ascii=False)[:220])
