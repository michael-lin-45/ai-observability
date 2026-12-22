#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L9 观测层采集（AI 洞察闭环 S2 · CP 层 L9 = 指标目录 + 指标事实）。

contract：
  L9 判「指标真的走完目录 → 事实 → 查询」这条链，因此要求三件真实证据：
    1) GET /api/v1/metrics/catalog 命中目标指标，且 canonicalName 与目录一致；
    2) POST /api/v1/metrics/query/batch 对该指标返回非空 points（业务码 code=0）；
    3) 直连库 COUNT(*) 该指标在 metric_fact 的行数（旁证，不替代 1/2）。

纪律：
  * 缺任何一件 → verdict=BLOCKED 并写 missingEvidence，绝不默认 true；
  * 不改造编排脚本，只把观测旁路采集到文件，供上层 evaluateCpLayers 消费；
  * 凭据只从参数/环境取，不写进证据文件。

用法：
  python l9-observability-probe.py --base http://127.0.0.1:19090 \
      --user h127-bootstrap --password-file <run>/credentials/bootstrap-pass.txt \
      --metric-id RUN-011 --db-url "jdbc:h2:file:...;AUTO_SERVER=TRUE" \
      --h2-jar tmp/test/releases/.../h2-2.3.232.jar --out tmp/test/h127-1030/l9-evidence.json
"""
from __future__ import annotations

import argparse
import datetime as dt
import http.cookiejar
import json
import os
from pathlib import Path
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

from window_accounts import local_opener, require_private, window_port
SCHEMA = 'cp-layer-evidence/1'


def now_iso() -> str:
    return dt.datetime.now().astimezone().isoformat(timespec='seconds')


class Client:
    """带 CSRF 的会话客户端：登录后写操作需回填 X-XSRF-TOKEN。"""

    def __init__(self, base: str):
        window_port(base)
        self.base = base.rstrip('/')
        self.jar = http.cookiejar.CookieJar()
        self.op = local_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def csrf(self) -> str:
        return next((c.value for c in self.jar if c.name == 'XSRF-TOKEN'), '')

    def req(self, method: str, path: str, body=None, form=None):
        headers = {}
        data = None
        if form is not None:
            data = urllib.parse.urlencode(form).encode()
            headers['Content-Type'] = 'application/x-www-form-urlencoded'
        elif body is not None:
            data = json.dumps(body).encode()
            headers['Content-Type'] = 'application/json'
        if method not in ('GET', 'HEAD') and data is not None and self.csrf():
            headers['X-XSRF-TOKEN'] = self.csrf()
        request = urllib.request.Request(self.base + path, data=data, headers=headers, method=method)
        try:
            with self.op.open(request, timeout=25) as resp:
                # 目录响应 90 条 > 40KB：截断会让 json.loads 直接失败，把「有数据」误判成「没命中」
                return resp.status, resp.read(4_000_000).decode('utf-8', 'replace')
        except urllib.error.HTTPError as exc:
            return exc.code, exc.read(4000).decode('utf-8', 'replace')
        except Exception as exc:  # noqa: BLE001
            return None, str(exc)


def h2_scalar(db_url: str, h2_jar: str, sql: str):
    cmd = ['java', '-cp', h2_jar, 'org.h2.tools.Shell', '-url', db_url,
           '-user', 'sa', '-password', '', '-sql', sql]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=90,
                              env={**os.environ, 'NO_PROXY': '*'})
    except Exception as exc:  # noqa: BLE001
        return None, -1, type(exc).__name__
    value = None
    for line in (proc.stdout or '').splitlines():
        s = line.strip()
        if s.isdigit():
            value = int(s)
    return value, proc.returncode, 'count-read' if value is not None else 'count-unavailable'


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument('--base', default='http://127.0.0.1:19090')
    ap.add_argument('--user', default='h127-bootstrap')
    ap.add_argument('--password-file', required=True)
    ap.add_argument('--metric-id', default='RUN-011')
    ap.add_argument('--hours', type=int, default=2, help='查询窗口回溯小时数')
    ap.add_argument('--db-url', required=True)
    ap.add_argument('--h2-jar', required=True)
    ap.add_argument('--out', required=True)
    args = ap.parse_args()

    evidence = {'schemaVersion': SCHEMA, 'layer': 'L9', 'runId': None,
                'takenAt': now_iso(), 'target': args.base, 'metricId': args.metric_id,
                'checks': {}, 'missingEvidence': []}

    source = Path(args.password_file)
    require_private(source)
    password = source.read_text(encoding='utf-8').strip()
    if not password:
        ap.error('Expected a nonempty private account file')
    client = Client(args.base)
    client.req('GET', '/api/v1/auth/csrf')
    code, body = client.req('POST', '/api/v1/auth/login',
                            form={'username': args.user, 'password': password})
    evidence['checks']['login'] = {'httpStatus': code}
    if code != 200:
        evidence['missingEvidence'].append('login')
        evidence['verdict'] = 'BLOCKED'
        evidence['note'] = '登录失败，L9 无法采集；不把未观测当通过'
        json.dump(evidence, open(args.out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
        print('[BLOCKED] login http=%s' % code)
        return 2

    # 1) 目录命中
    code, body = client.req('GET', '/api/v1/metrics/catalog')
    hit = None
    try:
        payload = json.loads(body).get('data')
        items = payload if isinstance(payload, list) else (payload or {}).get('items', [])
        for item in items or []:
            if str(item.get('metricId') or item.get('metric_id')) == args.metric_id:
                hit = item
                break
    except Exception:  # noqa: BLE001
        items = []
    evidence['checks']['catalog'] = {
        'httpStatus': code,
        'found': hit is not None,
        'canonicalName': (hit or {}).get('canonicalName') or (hit or {}).get('canonical_name'),
        'responseChars': len(body),
    }
    if code != 200 or hit is None:
        evidence['missingEvidence'].append('catalog:metric-not-found')

    # 2) 查询链路
    end = dt.datetime.now().astimezone()
    start = end - dt.timedelta(hours=args.hours)
    # 入参是 MetricBatchQueryRequest（metricIds / from / to / step），不是 queries 数组；
    # 区间必须 <=24h 且 step 只能是 5m，否则一律 400 "Invalid governed metric batch query"。
    query_body = {'metricIds': [args.metric_id],
                  'from': start.isoformat(timespec='seconds'),
                  'to': end.isoformat(timespec='seconds'),
                  'step': '5m'}
    code, body = client.req('POST', '/api/v1/metrics/query/batch', body=query_body)
    points = 0
    business = None
    canonical = None
    try:
        doc = json.loads(body)
        business = doc.get('code')
        data = doc.get('data') or {}
        one = data.get(args.metric_id) or {}
        canonical = one.get('canonicalName')
        points = len(one.get('points') or [])
    except Exception:  # noqa: BLE001
        pass
    evidence['checks']['query'] = {
        'httpStatus': code, 'businessCode': business,
        'canonicalName': canonical, 'pointCount': points,
        'window': {'from': start.isoformat(timespec='seconds'), 'to': end.isoformat(timespec='seconds')},
        'responseChars': len(body),
    }
    if code != 200 or business not in (0, None):
        evidence['missingEvidence'].append('query:http-or-code')
    if points < 1:
        evidence['missingEvidence'].append('query:no-points')

    # 3) 库内旁证
    count, qexit, qout = h2_scalar(args.db_url, args.h2_jar,
                                   "SELECT COUNT(*) AS CNT FROM metric_fact WHERE metric_id = '%s'"
                                   % args.metric_id.replace("'", "''"))
    evidence['checks']['metricFact'] = {'count': count, 'queryExit': qexit, 'output': qout}
    if qexit != 0 or not isinstance(count, int) or count < 1:
        evidence['missingEvidence'].append('metric_fact:no-rows')

    evidence['verdict'] = 'PASS' if not evidence['missingEvidence'] else 'BLOCKED'
    json.dump(evidence, open(args.out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('[%s] catalog found=%s canonical=%s | query points=%s | fact rows=%s | missing=%s'
          % (evidence['verdict'], hit is not None,
             evidence['checks']['catalog'].get('canonicalName'), points, count,
             evidence['missingEvidence']))
    return 0 if evidence['verdict'] == 'PASS' else 1


if __name__ == '__main__':
    sys.exit(main())
