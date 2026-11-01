#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""九格（3 正 6 负）live producer —— 1030 入库版。

历史问题：`nine_grid_judge.py` 只是判定器，产出 cells 的脚本从未入库，
所以 S2 窗口里「九格」这一门只能 NOT_RUN。本脚本补上 producer，判定仍由
`nine_grid_judge.py`（v2）负责，两者职责不混。

严格遵循 v2 合同（judge 会逐条驳）：
  正格：httpStatus 200/202、identity{column,value,scope:'exact'}、rawCount(int>=1)、
        rawQuery(可执行 SQL)、queryExit=0、payloadSha、exit=0
  负格：httpStatus 401、identity{column,value}、rawBaseline/rawAfter(int)、rawQuery、
        queryExit=0、payloadSha、baselineTakenAt<=sentAt、exit=0

关键设计（都是 1030 实测踩出来的）：
  * 投递打**后端**摄入入口（19090），不打 collector：collector 接收端不校验令牌
    （F-5 实测：无 token 也回 200），拿它做负格会得到假 401/假 200。
  * 六负格的身份与正格**不同**（judge 有跨格重复身份降级规则）。
  * 计数一律走 H2 外部连接执行**原始 SQL**，queryExit 取真实进程退出码，不猜。
    前提：后端库必须以 AUTO_SERVER=TRUE 起（window-backend-launch.py 已默认）。
  * 任一步失败如实记录，不重试到绿。

用法：
  python nine_grid_producer.py --backend http://127.0.0.1:19090 \
      --token-file tmp/test/releases/rel-20261028-170206-t13v2/obs-ingest-token.txt \
      --db-url "jdbc:h2:file:D:/GitHub/mobile-ai-bank-demo/tmp/test/h127/s2win;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE" \
      --h2-jar tmp/test/releases/rel-20261028-170206-t13v2/h2-2.3.232.jar \
      --out tmp/test/h127-1030/nine-grid-live-cells.json

退出码：0=九格全 PASS；1=有 FAIL；2=环境错误（缺 token/jar/连不上）。
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', '..'))
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
SIGNALS = ('traces', 'logs', 'metrics')
PATHS = {'traces': '/v1/traces', 'logs': '/v1/logs', 'metrics': '/v1/metrics'}
# 每个信号的「身份列」：与 schema.sql 实际列名一致（spans.operation_name / logs.message / metric_fact.metric_id）
IDENTITY_COLUMN = {'traces': 'operation_name', 'logs': 'message', 'metrics': 'metric_id'}
TABLE = {'traces': 'spans', 'logs': 'logs', 'metrics': 'metric_fact'}


def now_iso() -> str:
    return dt.datetime.now().astimezone().isoformat(timespec='seconds')


def new_hex(n: int) -> str:
    return os.urandom(n // 2).hex()


def resource(service_name: str) -> dict:
    return {'attributes': [
        {'key': 'service.name', 'value': {'stringValue': service_name}},
        {'key': 'deployment.environment', 'value': {'stringValue': 'demo'}},
    ]}


def build_payload(signal: str, identity: str, run_id: str, metric_id: str,
                  metric_unit: str = '{token}', cell_value: float = 3.0) -> dict:
    """干净载荷：不带 DIAG 的 forbidden attributes（那会被诊断投影抑制，落不进主表）。

    metrics 格额外给一个**本格唯一值**（cell_value）：metric_fact 只保留 catalog
    allowedTags/fixedTags，`nine.grid.run` 这类自定义属性不会落库，因此无法靠标记
    定位本格；改用 (metric_id, value) 唯一定位，避免"同窗别的样本让总数+1"被冒领。
    """
    now_ns = str(int(time.time() * 1_000_000_000))
    marker = {'key': 'nine.grid.run', 'value': {'stringValue': run_id}}
    if signal == 'traces':
        span = {
            'traceId': new_hex(32), 'spanId': new_hex(16),
            'name': identity, 'kind': 2,
            'startTimeUnixNano': now_ns, 'endTimeUnixNano': str(int(now_ns) + 2_000_000),
            'attributes': [marker],
            'status': {'code': 1},
        }
        return {'resourceSpans': [{'resource': resource('nine-grid-producer'),
                                   'scopeSpans': [{'scope': {'name': 'nine-grid', 'version': '1.0.0'},
                                                   'spans': [span]}]}]}
    if signal == 'logs':
        record = {
            'timeUnixNano': now_ns, 'severityNumber': 9, 'severityText': 'INFO',
            'traceId': new_hex(32), 'spanId': new_hex(16),
            'body': {'stringValue': identity},
            'attributes': [marker],
        }
        return {'resourceLogs': [{'resource': resource('nine-grid-producer'),
                                  'scopeLogs': [{'scope': {'name': 'nine-grid', 'version': '1.0.0'},
                                                 'logRecords': [record]}]}]}
    # metrics：legacy-default-v1 profile 里 `when_attr: ai.metric.id → use_attr_value`
    # 会把该属性值直接当 metricId，因此显式给一个目录内存在的 id（默认 RUN-011）。
    datapoint = {
        'attributes': [
            {'key': 'ai.metric.id', 'value': {'stringValue': metric_id}},
            # 目录固定标签：RUN-011 的 fixedTags 是 {gen_ai.token.type: input}，
            # 缺它会以 IllegalArgumentException 被 governed 校验丢弃（1030 实测日志：
            # "Dropped governed metric point metric=gen_ai.client.token.usage"）。
            {'key': 'gen_ai.token.type', 'value': {'stringValue': 'input'}},
            marker,
        ],
        'startTimeUnixNano': str(int(now_ns) - 60_000_000_000),
        'timeUnixNano': now_ns,
        'asDouble': cell_value,
    }
    return {'resourceMetrics': [{'resource': resource('nine-grid-producer'),
                                 'scopeMetrics': [{'scope': {'name': 'nine-grid', 'version': '1.0.0'},
                                                    'metrics': [{
                                                        'name': 'gen_ai.client.token.usage',
                                                        # 必须与目录单位一致：unitScale 只允许
                                                        # {token}→1（UCUM 无量纲注解），反过来
                                                        # 1→{token} 会抛 "Metric source unit cannot
                                                        # be normalized to catalog unit"。1030 实测。
                                                        'unit': metric_unit,
                                                        'sum': {'dataPoints': [datapoint],
                                                                'aggregationTemporality': 1,
                                                                'isMonotonic': True},
                                                    }]}]}]}


def post_otlp(backend: str, signal: str, payload: dict, token: str | None,
              timeout: int = 20) -> tuple[int | None, str]:
    body = json.dumps(payload).encode('utf-8')
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    request = urllib.request.Request(backend.rstrip('/') + PATHS[signal], data=body,
                                     headers=headers, method='POST')
    try:
        with OPENER.open(request, timeout=timeout) as resp:
            return resp.status, resp.read(400).decode('utf-8', 'replace')
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read(400).decode('utf-8', 'replace')
    except Exception as exc:  # noqa: BLE001
        return None, str(exc)


def h2_count(db_url: str, h2_jar: str, sql: str) -> tuple[int | None, int, str]:
    """执行原始 SQL，返回 (计数, 进程退出码, 输出尾)。queryExit 必须是真退出码。"""
    cmd = ['java', '-cp', h2_jar, 'org.h2.tools.Shell', '-url', db_url,
           '-user', 'sa', '-password', '', '-sql', sql]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=90,
                              env={**os.environ, 'NO_PROXY': '*'})
    except Exception as exc:  # noqa: BLE001
        return None, -1, str(exc)
    out = (proc.stdout or '') + (proc.stderr or '')
    value = None
    for line in out.splitlines():
        s = line.strip()
        if s.isdigit():
            value = int(s)
    exit_code = proc.returncode
    # h2 Shell 对 SQL 错误只打栈、退出码仍是 0 —— 必须自己判失败，否则
    # "查询报错"会被记成 queryExit=0 + count=None，判据里看不出是查询挂了。
    if value is None or 'Exception' in out or 'Syntax error' in out:
        exit_code = -1 if exit_code == 0 else exit_code
    return value, exit_code, out[-400:].replace('\n', ' | ')


def payload_sha(payload: dict) -> str:
    return hashlib.sha256(json.dumps(payload, sort_keys=True).encode('utf-8')).hexdigest()[:16]


def cell_value_for(run_id: str, cell: str) -> float:
    """本格唯一指标值（3.x），用于在 metric_fact 里唯一定位本格那一行。

    自定义属性不会落库（tags 只保留 catalog allowedTags/fixedTags），所以不能用
    `nine.grid.run` 标记定位；改用 (metric_id, value) 唯一键，避免同窗其他样本冒领。
    """
    h = hashlib.sha256(('%s|%s' % (run_id, cell)).encode('utf-8')).hexdigest()
    return round(3.0 + (int(h[:8], 16) % 900000) / 1e6, 6)


def parse_json(body: str):
    try:
        return json.loads(body)
    except Exception:  # noqa: BLE001
        return None


def json_ok(body: str) -> bool:
    """HTTP 200 不等于成功：正文必须是合法 JSON（复核反例：200 非 JSON 也放行）。"""
    return isinstance(parse_json(body), (dict, list))


def main() -> int:
    try:
        sys.stdout.reconfigure(line_buffering=True)
    except Exception:
        pass
    ap = argparse.ArgumentParser()
    ap.add_argument('--backend', default='http://127.0.0.1:19090')
    ap.add_argument('--token-file', required=True)
    ap.add_argument('--db-url', required=True)
    ap.add_argument('--h2-jar', required=True)
    ap.add_argument('--out', required=True)
    ap.add_argument('--run-id', default=time.strftime('ng-%Y%m%d-%H%M%S'))
    ap.add_argument('--metric-id', default='RUN-011')
    ap.add_argument('--metric-unit', default='{token}',
                    help='必须与目录 canonical unit 一致（RUN-011 为 {token}）')
    ap.add_argument('--settle-seconds', type=float, default=2.0,
                    help='投递后等待落库的时间（异步管道需要；不重试到绿）')
    args = ap.parse_args()

    if not os.path.isfile(args.token_file):
        print('[fail] token file missing: %s' % args.token_file)
        return 2
    if not os.path.isfile(args.h2_jar):
        print('[fail] h2 jar missing: %s' % args.h2_jar)
        return 2
    token = open(args.token_file, encoding='utf-8').read().strip()
    if not token:
        print('[fail] token file empty')
        return 2

    cells: dict[str, dict] = {}
    evidence: dict[str, dict] = {}
    prefix = 'ng-%s' % args.run_id

    for signal in SIGNALS:
        column = IDENTITY_COLUMN[signal]
        table = TABLE[signal]
        # ── 正格：正确令牌应落库，且能用本格身份精确数出来 ──
        identity = '%s-%s-pos' % (prefix, signal)
        cell_value = None
        if signal == 'metrics':
            # 自定义属性不落库（tags 只保留 allowedTags/fixedTags），故不能用标记定位本格。
            # 用 (metric_id, 唯一值) 定位：别的样本即使同窗加 1，也不会命中本格的值。
            cell_value = cell_value_for(args.run_id, 'metrics-pos')
            payload = build_payload(signal, identity, args.run_id, args.metric_id,
                                    args.metric_unit, cell_value=cell_value)
            count_sql = ('SELECT COUNT(*) AS CNT FROM metric_fact WHERE metric_id = \'%s\' '
                         'AND metric_value = %s' % (args.metric_id, repr(cell_value)))
            identity_value = '%s@%s' % (args.metric_id, repr(cell_value))
        else:
            payload = build_payload(signal, identity, args.run_id, args.metric_id, args.metric_unit)
            count_sql = 'SELECT COUNT(*) AS CNT FROM %s WHERE %s = \'%s\'' % (table, column, identity)
            identity_value = identity
        status, body = post_otlp(args.backend, signal, payload, token)
        time.sleep(args.settle_seconds)
        raw_count, qexit, qout = h2_count(args.db_url, args.h2_jar, count_sql)
        cell = {
            'httpStatus': status,
            'identity': {'column': column, 'value': identity_value,
                         'scope': 'persisted-row' if raw_count == 1 else 'unresolved'},
            'rawCount': raw_count if isinstance(raw_count, int) else -1,
            'rawQuery': count_sql,
            'queryExit': qexit,
            'payloadSha': payload_sha(payload),
            'sentAt': now_iso(),
            'responseJsonOk': json_ok(body),
            'exit': 0,
        }
        if cell_value is not None:
            # 附加身份核对：目录名与固定标签必须同时命中，才算"本格落库"
            extra = {}
            for key, sql in (
                    ('canonicalName',
                     'SELECT COUNT(*) AS CNT FROM metric_fact WHERE metric_id = \'%s\' '
                     'AND metric_value = %s AND canonical_name = \'gen_ai.client.token.usage\''
                     % (args.metric_id, repr(cell_value))),
                    ('fixedTag',
                     'SELECT COUNT(*) AS CNT FROM metric_fact WHERE metric_id = \'%s\' '
                     'AND metric_value = %s AND tags_json LIKE \'%%gen_ai.token.type%%input%%\''
                     % (args.metric_id, repr(cell_value)))):
                v, e2, o2 = h2_count(args.db_url, args.h2_jar, sql)
                extra[key] = {'count': v, 'queryExit': e2, 'sql': sql, 'output': o2}
            cell['identityChecks'] = extra
            cell['identity']['valueArgs'] = {'metricId': args.metric_id, 'value': cell_value}
            if any(x['count'] != 1 or x['queryExit'] != 0 for x in extra.values()):
                cell['identity']['scope'] = 'unresolved'
        cells['%s-pos' % signal] = cell
        evidence['%s-pos' % signal] = {'responseBody': body[:200], 'queryOutput': qout,
                                       'responseJson': parse_json(body)}
        print('[pos] %-7s http=%s rawCount=%s queryExit=%s scope=%s'
              % (signal, status, raw_count, qexit, cell['identity']['scope']))

        # ── 六负格：缺令牌 / 错令牌，必须 401 且库里计数不变 ──
        for variant in ('none', 'wrong'):
            neg_identity = '%s-%s-neg-%s' % (prefix, signal, variant)
            neg_payload = build_payload(signal, neg_identity, args.run_id, args.metric_id, args.metric_unit)
            if signal == 'metrics':
                # 负格身份必须与正格**不同**：judge 对跨格重复身份直接降 FAIL。
                # 复核 §4：用未登记合成 id 只能证明"这个 id 没落库"，证明不了治理边界；
                # 改为**登记 id + 唯一值**——401 下该值不应出现任何一行。
                neg_value_num = cell_value_for(args.run_id, '%s-neg-%s' % (signal, variant))
                neg_sql = ('SELECT COUNT(*) AS CNT FROM metric_fact WHERE metric_id = \'%s\' '
                           'AND metric_value = %s' % (args.metric_id, repr(neg_value_num)))
                neg_value = '%s@%s' % (args.metric_id, repr(neg_value_num))
                neg_payload = build_payload(signal, neg_identity, args.run_id, args.metric_id,
                                            args.metric_unit, cell_value=neg_value_num)
            else:
                neg_sql = 'SELECT COUNT(*) AS CNT FROM %s WHERE %s = \'%s\'' % (table, column, neg_identity)
                neg_value = neg_identity
            baseline, bq_exit, bq_out = h2_count(args.db_url, args.h2_jar, neg_sql)
            baseline_at = now_iso()
            bad_token = None if variant == 'none' else 'wrong-' + 'x' * 40
            neg_status, neg_body = post_otlp(args.backend, signal, neg_payload, bad_token)
            sent_at = now_iso()
            time.sleep(args.settle_seconds)
            after, aq_exit, aq_out = h2_count(args.db_url, args.h2_jar, neg_sql)
            cells['%s-neg-%s' % (signal, variant)] = {
                'httpStatus': neg_status,
                'identity': {'column': column, 'value': neg_value},
                'rawBaseline': baseline if isinstance(baseline, int) else -1,
                'rawAfter': after if isinstance(after, int) else -1,
                'rawQuery': neg_sql,
                # 两次查询都必须是 0；任一非零即把该值透出来，judge 会驳
                'queryExit': 0 if (bq_exit == 0 and aq_exit == 0) else (bq_exit or aq_exit),
                'payloadSha': payload_sha(neg_payload),
                'baselineTakenAt': baseline_at,
                'sentAt': sent_at,
                'exit': 0,
            }
            evidence['%s-neg-%s' % (signal, variant)] = {
                'responseBody': neg_body[:200], 'baselineOutput': bq_out, 'afterOutput': aq_out,
            }
            print('[neg] %-7s %-5s http=%s baseline=%s after=%s' % (signal, variant, neg_status, baseline, after))

    # 判定交给 v2 judge（同一份合同，不在这里重复实现）
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import nine_grid_judge  # noqa: E402

    verdicts, stats, problems = nine_grid_judge.judge(cells)
    doc = {
        'schemaVersion': 'nine-grid-cells/2',
        'runId': args.run_id,
        'generatedAt': now_iso(),
        'backend': args.backend,
        'dbUrl': args.db_url,
        'metricId': args.metric_id,
        'cells': cells,
        'evidence': evidence,
        'verdicts': verdicts,
        'stats': stats,
    }
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, 'w', encoding='utf-8') as fh:
        json.dump(doc, fh, ensure_ascii=False, indent=1)
    verdict_path = os.path.splitext(args.out)[0] + '-verdict.json'
    with open(verdict_path, 'w', encoding='utf-8') as fh:
        json.dump({'runId': args.run_id, 'stats': stats, 'verdicts': verdicts},
                  fh, ensure_ascii=False, indent=1)
    print('[verdict] PASS=%d FAIL=%d -> %s' % (stats['PASS'], stats['FAIL'], verdict_path))
    for name, rec in sorted(verdicts.items()):
        if rec['verdict'] != 'PASS':
            print('   FAIL %-16s %s' % (name, ','.join(rec['problems'])))
    return 0 if stats['FAIL'] == 0 else 1


if __name__ == '__main__':
    sys.exit(main())
