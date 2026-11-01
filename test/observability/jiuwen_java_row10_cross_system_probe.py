#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""矩阵第 10 行（SCT-10）跨系统同名会话探针：两个**已登记**系统在同一个裸 sessionId 下各有一条链路，
看平台的 Trace 列表、会话回放与详情是否按复合身份（system_key + producer + session_id）分开。

载体那半边是**真跑**（过 chat 网关打入口，产生真 trace 与会话事件）。
对照那半边按主人 10-15 的口径**不拉起 8080**：用登记表里 `mbank-demo` 的 producer
`mobile-ai-bank-agent`（`obs_system_producer` 与 `obs_system.resource_service_names` 实测都登记了它）
灌一条 OTLP/JSON trace + 一条会话事件。这两条是**探针数据，不是该系统的业务真跑**，
证据与记录里都必须这样写明；判据只看"归属会不会互相污染"，不看它有没有业务量。

跑法（载体三服务与网关在跑，端口表见手册 §2；口令与 token 只从 gitignore 的文件读，不打印）：
    python -X utf8 test/observability/jiuwen_java_row10_cross_system_probe.py \
        --session row10-<日期> --json-out tmp/test/jiuwen-matrix/row10.json
只想重读不回灌：加 `--skip-ingest --skip-carrier-turn`。

退出码：0 = 观察完成（**不等于签收**，判据要人看 verdicts）；2 = 前置不足（token 缺失、网关不通）。
"""

from __future__ import annotations

import argparse
import collections
import json
import pathlib
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
# 10-22 token 收口：公共模块必须在 sys.path 调整之后导入；
# 仓库根从实际 __file__ 定位，不硬编码本机路径。
from ingest_token_support import resolve_ingest_token, IngestTokenError  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parents[2]

import jiuwen_java_carrier_reconciliation as R          # noqa: E402
import jiuwen_java_carrier_matrix_scenarios as M        # noqa: E402


def read_token(path):
    """10-22 token 收口：统一走公共读取；不再读旧文件末行。

    保留 --ingest-token-file 参数兼容，但只允许指向共享权威路径（禁止任意换源）。
    缺失返回空串，调用方按前置不足退出，绝不静默跳过。
    """
    try:
        return resolve_ingest_token(REPO, token_file=pathlib.Path(path) if path else None)
    except IngestTokenError:
        return ''


def otlp_trace(service_name, session_id, trace_hex, marker):
    """一条最小 OTLP/JSON trace：根 span 用 `L0-DomainRouter`（实测业务名单里的名字，
    不然列表按噪声过滤掉，判据会空转）。`obs.probe.marker` 标明这是探针。"""
    nano = int(time.time() * 1_000_000_000)
    return {
        "resourceSpans": [{
            "resource": {"attributes": [
                {"key": "service.name", "value": {"stringValue": service_name}}]},
            "scopeSpans": [{
                "scope": {"name": "row10-cross-system-probe"},
                "spans": [{
                    "traceId": trace_hex,
                    "spanId": trace_hex[:16],
                    "name": "L0-DomainRouter",
                    "kind": 2,
                    "startTimeUnixNano": str(nano),
                    "endTimeUnixNano": str(nano + 150_000_000),
                    "status": {"code": 1},
                    "attributes": [
                        {"key": "session.id", "value": {"stringValue": session_id}},
                        {"key": "obs.probe.marker", "value": {"stringValue": marker}},
                        {"key": "gen_ai.agent.name", "value": {"stringValue": service_name}}]}]}]}]}


def session_event(producer, session_id, event_id, trace_hex, marker):
    """一条 TURN_COMPLETED 会话事件。不带 graph_id/graph_run_id —— 没有真图定义就不编（本仓红线）。"""
    return {
        "schema_version": "1.0",
        "event_id": event_id,
        "event_type": "TURN_COMPLETED",
        "occurred_at": time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
        "producer": producer,
        "session_id": session_id,
        "turn_id": "turn-" + marker,
        "sequence": 1,
        "trace_id": trace_hex,
        "status": "COMPLETED",
        "safe_projection": {
            "input_summary": "第 10 行跨系统同名探针 " + marker,
            "output_summary": "探针数据，非该系统业务真跑",
            "duration_ms": 150}}


def post(base, path, token, payload):
    req = urllib.request.Request(base + path, data=json.dumps(payload).encode('utf-8'), method='POST',
                                 headers={'Content-Type': 'application/json',
                                          'Authorization': 'Bearer ' + token})
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, resp.read().decode('utf-8', 'replace')
    except urllib.error.HTTPError as err:
        return err.code, err.read().decode('utf-8', 'replace')


def admin_login(base):
    import os
    opener, jar = R.build_opener()
    R.call(opener, jar, 'GET', base + '/api/v1/auth/csrf')
    pw = os.environ.get('OBS_ADMIN_PASSWORD') or R.read_admin_password(pathlib.Path('.').resolve())
    st, _ = R.call(opener, jar, 'POST', base + '/api/v1/auth/login',
                   {'username': os.environ.get('OBS_ADMIN_USERNAME', 'jiuwen-admin'), 'password': pw},
                   form=True)
    if st != 200:
        raise SystemExit('平台登录失败 HTTP %s' % st)
    return opener, jar


def traces_of_session(opener, jar, base, sid, hours=6):
    frm = time.strftime('%Y-%m-%dT%H:%M:%SZ',
                        time.gmtime(time.time() - hours * 3600))
    q = '?page=0&size=100&sessionId=%s&from=%s' % (urllib.parse.quote(sid), frm)
    st, raw = R.call(opener, jar, 'GET', base + '/api/v1/traces' + q)
    rows = R.unwrap(raw).get('content') or []
    return st, [{'traceId': r.get('traceId'), 'systemKey': r.get('systemKey'),
                 'sessionId': r.get('sessionId'), 'spanCount': r.get('spanCount'),
                 'statusCode': r.get('statusCode'), 'rootServiceName': r.get('rootServiceName')}
                for r in rows if r.get('sessionId') == sid]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--base', default='http://127.0.0.1:9090')
    ap.add_argument('--session', required=True, help='两个系统共用的裸 sessionId')
    ap.add_argument('--carrier-gateway', default='http://127.0.0.1:18302/api/bank/chat')
    ap.add_argument('--carrier-system', default='mobile-bank-jiuwen-java')
    ap.add_argument('--carrier-producer', default='mobile-bank-jiuwen-java-e2e')
    ap.add_argument('--probe-system', default='mbank-demo')
    ap.add_argument('--probe-producer', default='mobile-ai-bank-agent',
                    help='登记表里属于 probe-system 的 producer；服务名同名，实测 obs_system 也登记了它')
    ap.add_argument('--ingest-token-file', default='observability/backend/data/obs-ingest-token.txt')
    ap.add_argument('--text', default='查我的余额')
    ap.add_argument('--settle-sec', type=int, default=40)
    ap.add_argument('--skip-carrier-turn', action='store_true')
    ap.add_argument('--skip-ingest', action='store_true')
    ap.add_argument('--json-out', default='')
    args = ap.parse_args()

    out = {'session': args.session, 'probe_label':
           '%s 那半边是按已登记 producer 灌入的探针数据，不是业务真跑' % args.probe_system}
    token = read_token(args.ingest_token_file)
    if not args.skip_ingest and not token:
        print('前置不足：缺 ingest token（%s）' % args.ingest_token_file)
        return 2

    # 1) 载体真跑一轮（真 trace + 真会话事件）
    if not args.skip_carrier_turn:
        try:
            events, at = M.post_turn(args.carrier_gateway, args.session, args.text)
        except Exception as exc:                                  # noqa: BLE001
            print('前置不足：载体会话打不通（%s）' % type(exc).__name__)
            return 2
        term = [e.get('type') for e in events if e.get('type') in M.TERMINAL]
        out['carrier_turn'] = {'terminal': term, 'sec': at, 'kinds': M.kinds(events)[:6]}

    # 2) 对照系统灌一条 trace + 一条会话事件（复合身份 = probe-system + probe-producer）
    marker = (args.session.replace('-', '') + 'mbank')[-12:]
    probe_trace_hex = ('f0' + marker.encode().hex()).ljust(32, '0')[:32]
    if not args.skip_ingest:
        st_t, body_t = post(args.base, '/v1/traces', token,
                            otlp_trace(args.probe_producer, args.session, probe_trace_hex, marker))
        parsed = R.unwrap(body_t).get('parsed')
        st_e, body_e = post(args.base, '/api/v1/sessions/events', token,
                            session_event(args.probe_producer, args.session, 'evt-' + marker,
                                          probe_trace_hex, marker))
        out['probe_ingest'] = {'trace_http': st_t, 'trace_parsed': parsed,
                               'event_http': st_e, 'event_status':
                                   str(R.unwrap(body_e).get('ingest_status', '')),
                               'trace_id': probe_trace_hex}
        print('灌入 %s：trace HTTP %s parsed=%s；会话事件 HTTP %s %s' % (
            args.probe_producer, st_t, parsed, st_e, out['probe_ingest']['event_status']))
        if st_t != 200 or st_e != 202:
            print('  灌入没被接受，后面的读回不用看（body 已截断）：%s / %s'
                  % (body_t[:160], body_e[:160]))
        time.sleep(args.settle_sec)

    # 3) 读回：列表、两个系统的会话详情、裸 id 详情
    opener, jar = admin_login(args.base)
    st, rows = traces_of_session(opener, jar, args.base, args.session)
    by_system = collections.Counter(r['systemKey'] for r in rows)
    ids_by_system = collections.defaultdict(set)
    for r in rows:
        ids_by_system[r['systemKey']].add(r['traceId'])
    out['trace_rows'] = rows
    out['按系统条数'] = dict(by_system)
    out['缺 systemKey 的行'] = sum(1 for r in rows if not r['systemKey'])
    out['UNKNOWN 归属的行'] = sum(1 for r in rows if (r['systemKey'] or '').upper() == 'UNKNOWN')
    out['两系统 traceId 相交'] = sorted(set(ids_by_system[args.carrier_system]) &
                                        set(ids_by_system[args.probe_system]))

    playback = {}
    for system, producer in ((args.carrier_system, args.carrier_producer),
                             (args.probe_system, args.probe_producer)):
        q = '?systemKey=%s&producer=%s' % (urllib.parse.quote(system), urllib.parse.quote(producer))
        s, raw = R.call(opener, jar, 'GET', args.base + '/api/v1/sessions/' +
                        urllib.parse.quote(args.session) + q)
        d = R.unwrap(raw)
        turns = [{'turnNumber': t.get('turnNumber'), 'traceId': t.get('traceId'),
                  'outcome': t.get('outcome')} for t in (d.get('turns') or [])]
        mine = ids_by_system.get(system, set())
        playback[system] = {'http': s, 'turnCount': d.get('turnCount'),
                            'systemKey': d.get('systemKey'), 'turns': turns,
                            'turns指向别的系统': [t['traceId'] for t in turns
                                                 if t['traceId'] and t['traceId'] not in mine]}
    out['回放'] = playback
    out['轮次合计'] = sum((v['turnCount'] or 0) for v in playback.values())
    out['两系统各自 turnCount'] = {k: v['turnCount'] for k, v in playback.items()}

    st_bare, raw_bare = R.call(opener, jar, 'GET',
                               args.base + '/api/v1/sessions/' + urllib.parse.quote(args.session))
    body = raw_bare.decode('utf-8', 'replace') if isinstance(raw_bare, bytes) else str(raw_bare)
    # 注意：R.unwrap 在有 data 时会直接返回 data，而 409 的 `code` 在**信封顶层**（data 是候选列表）。
    # 用 unwrap 读 code 会得到空串，把"确实是 409 AMBIGUOUS"误判成不符 —— 这是读数工具的坑，不是平台缺陷。
    try:
        envelope = json.loads(body)
    except json.JSONDecodeError:
        envelope = {}
    candidates = ((envelope.get('data') or {}).get('candidates') or []) if isinstance(
        envelope.get('data'), dict) else []
    out['裸 sessionId 详情'] = {'http': st_bare, 'code': str(envelope.get('code', ''))[:60],
                                '候选系统': [c.get('systemKey') for c in candidates]}

    # 4) 判定（只看归属与计数，不做业务结论）
    checks = {
        '两系统都有 trace 行': bool(by_system.get(args.carrier_system)) and bool(by_system.get(args.probe_system)),
        '链路未合并（traceId 不相交）': not out['两系统 traceId 相交'],
        '逐行带 systemKey 且无 UNKNOWN': out['缺 systemKey 的行'] == 0 and out['UNKNOWN 归属的行'] == 0,
        '两系统各自会话行都在': all(v['http'] == 200 for v in playback.values()),
        '回放不跨系统指 trace': all(not v['turns指向别的系统'] for v in playback.values()),
        '轮次不跨系统相加（各自独立计数）':
            all((v['turnCount'] or 0) <= 2 for v in playback.values()) and
            out['轮次合计'] == sum((v['turnCount'] or 0) for v in playback.values()),
        '裸 id 详情是 409 而非 500/并成一行':
            st_bare == 409 and 'AMBIGUOUS' in out['裸 sessionId 详情']['code'],
    }
    out['checks'] = checks
    if args.json_out:
        pathlib.Path(args.json_out).parent.mkdir(parents=True, exist_ok=True)
        json.dump(out, open(args.json_out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(json.dumps({'按系统条数': out['按系统条数'], 'checks': checks,
                      '两系统各自 turnCount': out['两系统各自 turnCount'],
                      '裸 sessionId 详情': out['裸 sessionId 详情']},
                     ensure_ascii=False, indent=1))
    return 0


if __name__ == '__main__':
    sys.exit(main())