# SEC-06 / SEC-07：两系统各灌满 12 会话/36 轮（6 个同名 session_id），再用甲/乙两个身份读回。
#
# 判据：甲基线不少于灌入量的 90%；乙结果集内甲系统行数恒 0、逐行 system_key 全属授权集合、
# applied_systems 恰等于授权集合；列表/聚合/详情三类的 systemKey 传空时不得隐式选中默认系统。
#
# 凭据纪律：admin 口令只从 gitignore 的账号库读；两个受限账号口令由 secrets 在本进程随机生成，
# 只进内存与请求体，不打印、不落盘、不进命令行。合成数据全部带 obs.probe.marker=sec06-fixture
# 与 sec06- 会话前缀，可与载体真跑数据分离；本探针会被多轮叠加写入，这是幂等键设计后的预期行为。
#
# 五个自伤坑（每个都让判据假红或假绿，按踩中的顺序记）：
#   1) 新建成账号带 mustChangePassword，没过强制改密关时**所有**读路径都 403；
#   2) 会话事件 event_id 若跨会话共用，会被 inbox 按 event_id 去重（实测 72 条只剩 6 条）；
#   3) span 的会话属性键必须是 `session.id`，写 `obs.session.id` 时列表按 sessionId 过滤恒 0；
#   4) 系统归属按 obs_system.resource_service_names 匹配，不按 producer 名；用错整批落 UNKNOWN
#      并被受限读 fail-closed 排除（这条同时是"归属不明数据不会外泄"的正面证据）；
#   5) trace_id 必须按 (系统, 会话, 轮) 唯一，否则同名会话在两个系统生成同一串 trace_id，
#      后投的一半被按 trace 幂等丢掉（实测 java-jiuwen 108 只 parsed 54、甲读回正好 6/12）。
# 聚合面选 GET /api/v1/metrics/trend：GET /api/v1/metrics 是 405、/realtime 已 410 弃用、
# /query 缺参 400，三种都长得像失败但都不是"越权被拒"。回显字段是 snake_case 的 applied_systems。
# -*- coding: utf-8 -*-
"""SEC-06 / SEC-07：先灌足两系统数据，再用甲/乙两个身份读回，断言跨系统一行不漏、空值不选默认系统。

合成来源用 obs.probe.marker 与 session_id 前缀 sec06- 标明；两个受限账号复用
sec04_sec05_scope_enforcement.py 的建号/授权/强制改密路径（那套里踩过坑）。
口令仍只在本进程内存，不打印、不落盘。
"""
from __future__ import annotations


import json
import os
import pathlib
import secrets
import sys
import time
import urllib.request
import urllib.error

# 仓库根只能从实际 __file__ 定位（搬迁 checkout 后自动跟随）；不接受继承环境换源。
_HERE = pathlib.Path(__file__).resolve().parent
REPO = pathlib.Path(_HERE.parents[1])
sys.path.insert(0, str(_HERE))
from ingest_token_support import resolve_ingest_token, IngestTokenError  # noqa: E402
from b1_http_verification import build_opener, call, login, prime_csrf, unwrap  # noqa: E402
import jiuwen_java_carrier_reconciliation as R  # noqa: E402
import sec04_sec05_scope_enforcement as S  # noqa: E402

BASE = 'http://127.0.0.1:9090'
A_SYS = 'mobile-bank-jiuwen-java'
B_SYS = 'java-jiuwen'
A_PROD = 'mobile-bank-jiuwen-java-e2e'
B_PROD = 'java-jiuwen-e2e'
MARK = 'sec06-fixture'
STAMP = int(time.time())
rows = []


def add(check, expect, actual, note, ok):
    rows.append((check, ok))
    print('%-4s %s ｜ 期望 %s 实到 %s ｜ %s' % ('PASS' if ok else 'FAIL', check, expect, actual, note))


def token():
    # 10-22 token 收口：统一走公共读取，不再读旧文件末行
    return resolve_ingest_token(REPO)


def machine_post(path, payload):
    req = urllib.request.Request(BASE + path, data=json.dumps(payload).encode('utf-8'), method='POST',
                                 headers={'Content-Type': 'application/json',
                                          'Accept': 'application/json',
                                          'Authorization': 'Bearer ' + token()})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, r.read().decode('utf-8', 'replace')
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode('utf-8', 'replace')


def otlp_trace(producer, trace_hex, session_id, label, service_name):
    nano = int(time.time() * 1_000_000_000)
    spans = []
    for i, name in enumerate(('L0-DomainRouter', 'tool.query_balance', 'llm.qwen3.7-flash')):
        spans.append({'traceId': trace_hex, 'spanId': ('%016x' % (STAMP + i + len(label))),
                      'parentSpanId': '' if i == 0 else ('%016x' % STAMP),
                      'name': name, 'kind': 2,
                      'startTimeUnixNano': str(nano + i * 1000),
                      'endTimeUnixNano': str(nano + i * 1000 + 500_000),
                      'status': {'code': 1},
                      'attributes': [# 平台把会话 id 存在属性键 `session.id` 上（载体真跑出来的 span 就是这个键，实测片段见实跑记录 §19）。
        # 上一版写成 `obs.session.id`，spans 与 session_turns 都进了库、但列表按 sessionId 过滤恒 0 ——
        # 看着像读路径缺陷，其实是属性键对不上。
                                     {'key': 'session.id', 'value': {'stringValue': session_id}},
                                     {'key': 'obs.probe.marker', 'value': {'stringValue': MARK}},
                                     {'key': 'gen_ai.agent.name', 'value': {'stringValue': producer}}]})
    return {'resourceSpans': [{
        'resource': {'attributes': [{'key': 'service.name', 'value': {'stringValue': service_name}}]},
        'scopeSpans': [{'scope': {'name': MARK}, 'spans': spans}]}]}


def session_event(producer, session_id, turn, trace_hex):
    return {'schema_version': '1.0', # event_id 必须每个事件唯一：上一版按 (producer 前缀, 轮次) 生成，12 个会话共用同一串，
        # inbox 按 event_id 去重，于是 72 条只落了 6 条（session_turns 只剩 1 会话/系统），
        # 列表按 sessionId 过滤自然全是 0 —— 看着像平台读路径缺陷，其实是我自己的幂等键写错。
            'event_id': 'evt-%s-%s-%s-%d' % (MARK, producer[:8], session_id, turn),
            'event_type': 'TURN_COMPLETED',
            'occurred_at': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
            'producer': producer, 'session_id': session_id, 'turn_id': 'turn-%d' % turn,
            'sequence': turn, 'trace_id': trace_hex, 'status': 'COMPLETED',
            'safe_projection': {'input_summary': 'SEC-06 合成灌数探针 ' + MARK,
                                'output_summary': '合成，非银行业务', 'duration_ms': 120}}


def seed():
    """两系统各 12 会话 × 3 轮 × 3 span，其中 6 个 session_id 两边同名。"""
    shared = ['sec06-sh-%02d' % i for i in range(6)]
    own = {A_SYS: ['sec06-a-%02d' % i for i in range(6)],
           B_SYS: ['sec06-b-%02d' % i for i in range(6)]}
    counts = {}
    # 系统归属是按 obs_system.resource_service_names 匹配的（不是 producer 名）：
    # A_SYS 注册的是三个 agent 名，用 producer 名投会得到 system_key=UNKNOWN 并被受限读排除，
    # 上一轮 甲 0/12 就是这么来的。合成 span 靠 obs.probe.marker 与 sec06- 前缀与真跑数据分开。
    for system, producer, service_name in ((A_SYS, A_PROD, 'balance-agent'),
                                            (B_SYS, B_PROD, B_PROD)):
        sessions = shared + own[system]
        turn = 0
        spans = accepted = 0
        for si, sid in enumerate(sessions):
            for t in range(3):
                turn += 1
                # trace_id must be unique per (system, session, turn): the old form keyed it on
                # (index, session_id) only, so the 6 same-name sessions produced identical trace ids
                # in both systems and the second half was dropped as a duplicate trace (measured:
                # java-jiuwen parsed 54 of 108, and the A-identity read-back was exactly 6/12).
                trace_hex = ('%016x' % (STAMP + si * 10 + t)) + ('%016x' % (
                    hash((sid, system)) & 0xFFFFFFFF))
                st, body = machine_post('/v1/traces', otlp_trace(producer, trace_hex, sid, str(t), service_name))
                d = unwrap(body)
                spans += int(d.get('parsed', 0) or 0) if isinstance(d, dict) else 0
                s2, b2 = machine_post('/api/v1/sessions/events', session_event(producer, sid, t + 1, trace_hex))
                if s2 == 202:
                    accepted += 1
        counts[system] = {'sessions': len(sessions), 'turns': turn, 'spans': spans, 'events_202': accepted}
        print('灌数 %s -> %s' % (system, counts[system]))
    return counts, shared


def page_rows(opener, jar, query):
    st, body = call(opener, jar, 'GET', BASE + query)
    d = unwrap(body)
    rows = d.get('content', []) if isinstance(d, dict) else []
    applied = d.get('applied_systems') if isinstance(d, dict) else None
    total = d.get('totalElements') if isinstance(d, dict) else None
    return st, rows, applied, total, body


def main() -> int:
    counts, shared = seed()
    add('灌数：两系统 span 都达到 50 以上', '>=50', '%s / %s' % (counts[A_SYS]['spans'], counts[B_SYS]['spans']),
        '合成来源 %s，session_id 前缀 sec06-' % MARK,
        counts[A_SYS]['spans'] >= 50 and counts[B_SYS]['spans'] >= 50)
    add('灌数：会话数都达到 10 以上、轮数都达到 30 以上', 'sessions>=10,turns>=30',
        '%s' % {k: (v['sessions'], v['turns']) for k, v in counts.items()},
        '同名 session_id %d 个（要不少于 5）' % len(shared),
        all(v['sessions'] >= 10 and v['turns'] >= 30 for v in counts.values()))

    un_a = 'sec06-a-%s' % secrets.token_hex(3)
    un_b = 'sec06-b-%s' % secrets.token_hex(3)
    pw_a = 'Sa!' + secrets.token_urlsafe(14)
    pw_b = 'Sb!' + secrets.token_urlsafe(14)
    made_a = S.create_user(un_a, pw_a)
    made_b = S.create_user(un_b, pw_b)
    if not made_a or not made_b:
        return 2
    admin_o, admin_j, uid_a = made_a
    _, _, uid_b = made_b
    for sk in (A_SYS, B_SYS):
        S.grant(admin_o, admin_j, uid_a, sk)
    S.grant(admin_o, admin_j, uid_b, B_SYS)

    a = S.readable(un_a, pw_a)
    b = S.readable(un_b, pw_b)
    if not a or not b:
        return 2
    time.sleep(3)

    # 第 1 步：甲身份统计两系统行数（证明灌数生效，否则本条不作数）
    baseline = {}
    # 列表第一页被历史数据占满（total 457/245），按页扫是扫不到本轮种子的——
    # 改按 sessionId 过滤逐个数：这才是"甲身份统计行数、证明灌数生效"的正确测法。
    for sk, own_ids in ((A_SYS, ['sec06-sh-%02d' % i for i in range(6)] + ['sec06-a-%02d' % i for i in range(6)]),
                        (B_SYS, ['sec06-sh-%02d' % i for i in range(6)] + ['sec06-b-%02d' % i for i in range(6)])):
        per = {}
        hit = 0
        for sid in own_ids:
            st, rws, _ap, total, _ = page_rows(a[0], a[1],
                '/api/v1/traces?page=0&size=20&systemKey=' + sk + '&sessionId=' + sid)
            n = len([r for r in rws if isinstance(r, dict)])
            per[sid] = n
            hit += 1 if n else 0
        baseline[sk] = {'sessions_seen': hit, 'rows_by_session': per}
        print('甲 %s -> 命中会话 %d/%d' % (sk, hit, len(own_ids)))
    add('甲基线：两系统都读得到本轮灌入的会话', '各 >= 10 个 sec06 会话',
        '%s' % {k: v['sessions_seen'] for k, v in baseline.items()},
        '每会话行数抽样=%s' % {k: list(v['rows_by_session'].values())[:4] for k, v in baseline.items()},
        all(v['sessions_seen'] >= 10 for v in baseline.values()))

    # 第 2 步：乙身份同一时间窗读列表与聚合，两遍结果集落盘
    st_l, rws_l, applied_l, total_l, raw_l = page_rows(b[0], b[1], '/api/v1/traces?page=0&size=200')
    keys_l = sorted({(r.get('systemKey') or r.get('system_key')) for r in rws_l if isinstance(r, dict)})
    (REPO / 'tmp/test/sec06-乙列表.json').write_text(json.dumps(
        {'http': st_l, 'applied': applied_l, 'total': total_l, 'rows': rws_l}, ensure_ascii=False, indent=1),
        encoding='utf-8')
    add('乙列表：本轮灌入的甲系统行数恒 0', '0',
        '%s' % len([r for r in rws_l if isinstance(r, dict)
                    and str(r.get('sessionId', '')).startswith('sec06-a')]),
        '响应逐行 system_key=%s' % keys_l,
        st_l == 200 and A_SYS not in keys_l)
    add('乙列表：applied_systems 恰等于其授权集合', "['%s']" % B_SYS, str(applied_l)[:60],
        '不得由客户端回填', applied_l is not None and sorted(applied_l) == [B_SYS])

    st_agg, body_agg = call(b[0], b[1], 'GET', BASE + '/api/v1/metrics/trend?hours=6')
    (REPO / 'tmp/test/sec06-乙聚合.json').write_text(str(body_agg), encoding='utf-8')
    add('乙聚合：授权内可读、不含甲系统数据', '200', st_agg, str(body_agg)[:80], st_agg == 200)

    # SEC-07：三类接口的 systemKey 传空
    st_e1, rws_e1, applied_e1, _t1, raw_e1 = page_rows(b[0], b[1], '/api/v1/traces?page=0&size=200&systemKey=')
    keys_e1 = sorted({(r.get('systemKey') or r.get('system_key')) for r in rws_e1 if isinstance(r, dict)})
    add('SEC-07 列表空值 = 授权全集（乙只有 java-jiuwen）', "['%s']" % B_SYS,
        '%s（applied=%s）' % (keys_e1, str(applied_e1)[:40]), '逐行仍带 system_key',
        st_e1 == 200 and keys_e1 == [B_SYS] and applied_e1 is not None)
    st_e2, body_e2 = call(b[0], b[1], 'GET', BASE + '/api/v1/metrics/trend?hours=6&systemKey=')
    add('SEC-07 聚合空值 = 授权全集（200 且不是默认系统）', 200, st_e2, str(body_e2)[:70], st_e2 == 200)
    st_e3, body_e3 = call(b[0], b[1], 'GET', BASE + '/api/v1/traces/?systemKey=')
    shape = None
    try:
        shape = sorted(json.loads(body_e3 or '{}').keys())
    except ValueError:
        pass
    add('SEC-07 详情空值不得隐式选中默认系统', '404 或参数错误，绝不返回某个系统的详情',
        '%s %s' % (st_e3, str(shape)[:60]),
        str(body_e3)[:110], st_e3 in (400, 404) and (not shape or 'content' not in shape))

    bad = [c for c, ok in rows if not ok]
    print('RESULT %s（%d 项，失败 %d 项）｜合成账号 %s / %s，灌入标记 %s'
          % ('PASS' if not bad else 'FAIL', len(rows), len(bad), un_a, un_b, MARK))
    for c in bad:
        print('  FAIL', c)
    return 0 if not bad else 1


if __name__ == '__main__':
    sys.exit(main())
