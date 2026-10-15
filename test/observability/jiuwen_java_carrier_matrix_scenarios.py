#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Jiuwen 高码载体 · 矩阵场景实跑器（第 2/4/5/9 行与"一次输入恰一条终态"的复检）。

为什么要有它（`AGENTS.md §1` 与 `§2` 的分工）：这几行的判据是**多轮 + 并发**的形状，
一次性的 curl 复跑不了、也留不下可比对的证据；放这里就是一份"下次还要跑"的自动化。

它打的是**网关**（与浏览器同一条 URL、同一份报文形状），所以判据用的是前端契约
`CHUNK / COMPLETE / INTERRUPTED / ERROR / THINK`，不是上游内部块名；平台侧的轮数与
span 归属用现成的登录/查询函数（`jiuwen_java_carrier_reconciliation`）核对。

场景（`--scenario`，`all` = 除并发外的全部）：
  turncount   一次用户输入 ⇒ 事件里恰一条终结态、平台会话 `turnCount` 恰为 1（P-46 的复检）
  clarify     同一 sessionId 连打三轮澄清/中断/续接（计划 §6 第 2 行）
  refuse      中断后回"取消"，看是否给出**真**拒办而不是 completed（第 5 行）
  toolfailure 一轮工具调用（配合外部停叶子，看失败有没有被洗成成功，第 4 行）
  concurrency 并发 N 会话 × M 轮，查跨会话串链（第 9 行，OJD-52 只记录踩没踩中）

跑法（载体与网关已在跑，端口表见手册 §2）：
  python test/observability/jiuwen_java_carrier_matrix_scenarios.py --scenario all
  python test/observability/jiuwen_java_carrier_matrix_scenarios.py --scenario concurrency \
      --sessions 20 --turns 3
退出码：0 = 观察完成（**不等于签收**，签收要人看 verdicts 与平台侧数字）；2 = 前置不足（网关不通等）。
证据：`--json-out` 落的 JSON 里每个场景都有事件序列、平台侧 trace/session 行与判定说明。
"""

from __future__ import annotations

import argparse
import collections
import concurrent.futures
import json
import pathlib
import sys
import time
import urllib.error
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import jiuwen_java_carrier_reconciliation as R          # noqa: E402  复用登录与查询

TERMINAL = ('COMPLETE', 'INTERRUPTED', 'ERROR')


def post_turn(gateway, sid, message, timeout=240):
    """打一轮，返回 (事件列表, 首个终结事件耗时)。事件是原样 dict。"""
    url = '%s?sessionId=%s' % (gateway, sid)
    body = json.dumps({'message': message, 'userId': 'matrix-scenario'}).encode('utf-8')
    req = urllib.request.Request(url, data=body, method='POST',
                                 headers={'Content-Type': 'application/json',
                                          'Accept': 'text/event-stream'})
    events = []
    t0 = time.time()
    terminal_at = None
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        for line in resp:
            s = line.decode('utf-8', 'replace').strip()
            if not s.startswith('data:'):
                continue
            payload = s[5:].strip()
            if payload == '[DONE]':
                continue
            try:
                ev = json.loads(payload)
            except ValueError:
                continue
            events.append(ev)
            if terminal_at is None and ev.get('type') in TERMINAL:
                terminal_at = round(time.time() - t0, 2)
    return events, terminal_at


def kinds(events):
    return [e.get('type') for e in events]


def text_of(events):
    return ''.join(e.get('content') or '' for e in events if e.get('type') == 'CHUNK')


def platform_view(base, session_id, hours=24, settle=0):
    """平台侧只看两件事：本会话几行 trace、会话行 turnCount 是不是等于用户输入次数。"""
    # 应答之后立刻查会撞上 BatchSpanProcessor 的批导出窗口（实测 5-7s），trace 行会假空
    if settle:
        time.sleep(settle)
    opener, jar = R.build_opener()
    R.call(opener, jar, 'GET', base + '/api/v1/auth/csrf')
    from datetime import datetime, timedelta
    import urllib.parse
    pw = R.read_admin_password(pathlib.Path(__file__).resolve().parents[2])
    st, _ = R.call(opener, jar, 'POST', base + '/api/v1/auth/login',
                   {'username': 'jiuwen-admin', 'password': pw}, form=True)
    if st != 200:
        return {'error': 'login_failed'}
    frm = (datetime.utcnow() - timedelta(hours=hours)).strftime('%Y-%m-%dT%H:%M:%SZ')
    q = '?page=0&size=100&sessionId=%s&from=%s' % (urllib.parse.quote(session_id), frm)
    st, raw = R.call(opener, jar, 'GET', base + '/api/v1/traces' + q)
    rows = R.unwrap(raw).get('content') or []
    traces = [{'traceId': r.get('traceId'), 'systemKey': r.get('systemKey'),
               'sessionId': r.get('sessionId'), 'spanCount': r.get('spanCount'),
               'statusCode': r.get('statusCode'), 'rootServiceName': r.get('rootServiceName')}
              for r in rows if session_id in (r.get('sessionId') or '')]
    detail = {}
    status_mix = collections.Counter()
    for t in traces[:4]:
        st, raw = R.call(opener, jar, 'GET', base + '/api/v1/traces/' + t['traceId'])
        payload = R.unwrap(raw)
        spans = R.flatten_spans(payload)
        # SpanNodeVO 的字段是 operationName（不是 name）；服务名只有 trace 级 rootServiceName，
        # 从 span 上凑 service 名会得到"永远为空"的假判据（见对账工具第 3 项合同测试）。
        names = sorted({s.get('operationName') for s in spans
                        if isinstance(s, dict) and s.get('operationName')})
        detail[t['traceId']] = names
        for s in spans:
            if isinstance(s, dict):
                status_mix[str(s.get('status') or s.get('statusCode') or 'NONE')] += 1
        t['rootServiceName'] = payload.get('rootServiceName')
        t['spanCount'] = payload.get('spanCount') or len(spans)
    st, raw = R.call(opener, jar, 'GET',
                     base + '/api/v1/sessions/' + urllib.parse.quote(session_id))
    sess = R.unwrap(raw)
    return {'traces': traces, 'span_names_by_trace': detail,
            'span_status_mix': dict(status_mix),
            'session': {'sessionId': sess.get('sessionId'), 'systemKey': sess.get('systemKey'),
                        'turnCount': sess.get('turnCount'), 'status': sess.get('status')},
            'turns': [{'turnNumber': t.get('turnNumber'), 'traceId': t.get('traceId'),
                       'status': t.get('status'), 'outcome': t.get('outcome'),
                       'question': t.get('params') if False else None}
                      for t in (sess.get('turns') or [])]}


def sc_turncount(args, out):
    sid = '%s-turncount' % args.prefix
    events, terminal_at = post_turn(args.entry_gateway, sid, '查我的余额')
    term = [e for e in events if e.get('type') in TERMINAL]
    verdict = {
        'session': sid, 'kinds_unique': sorted(set(kinds(events))),
        'terminal_events': kinds(term), 'terminal_at_sec': terminal_at,
        'answer_head': text_of(events)[:120],
    }
    verdict['platform'] = platform_view(args.base, sid, settle=args.settle_sec)
    tc = (verdict['platform'].get('session') or {}).get('turnCount')
    verdict['一次输入恰一条终态'] = (len(term) == 1 and tc == 1)
    out['turncount'] = verdict


def sc_clarify(args, out):
    sid = '%s-clarify' % args.prefix
    seq = ['我要转账', '给张三转100元', '确认']
    rounds = []
    for msg in seq:
        events, terminal_at = post_turn(args.entry_gateway, sid, msg)
        term = [e.get('type') for e in events if e.get('type') in TERMINAL]
        rounds.append({'user': msg, 'kinds': kinds(events), 'terminal': term,
                       'interrupted_question': next((e.get('question') for e in events
                                                     if e.get('type') == 'INTERRUPTED'), None),
                       'cards_on_terminal': bool(next((e.get('cards') for e in reversed(events)
                                                       if e.get('type') in TERMINAL), None)),
                       'answer_head': text_of(events)[:120], 'terminal_at_sec': terminal_at})
    verdict = {'session': sid, 'rounds': rounds,
               '用户输入次数': len(seq),
               'INTERRUPTED 轮数': sum(1 for r in rounds if 'INTERRUPTED' in r['terminal'])}
    verdict['platform'] = platform_view(args.base, sid, settle=args.settle_sec)
    verdict['轮数等于输入次数且每轮恰一条终态'] = (
        (verdict['platform'].get('session') or {}).get('turnCount') == len(seq)
        and all(len(r['terminal']) == 1 for r in rounds))
    out['clarify'] = verdict


def sc_refuse(args, out):
    sid = '%s-refuse' % args.prefix
    r1, _ = post_turn(args.entry_gateway, sid, '给张三转100元')
    r2, _ = post_turn(args.entry_gateway, sid, '取消')
    verdict = {
        'session': sid,
        '第1轮': {'kinds': kinds(r1),
                 'question': next((e.get('question') for e in r1 if e.get('type') == 'INTERRUPTED'), None)},
        '第2轮取消': {'kinds': kinds(r2), 'answer_head': text_of(r2)[:200],
                    'ERROR': [e for e in r2 if e.get('type') == 'ERROR'],
                    'COMPLETE': [e for e in r2 if e.get('type') == 'COMPLETE']},
    }
    verdict['平台'] = platform_view(args.base, sid, settle=args.settle_sec)
    out['refuse'] = verdict


def sc_toolfailure(args, out):
    sid = '%s-toolfailure' % args.prefix
    events, terminal_at = post_turn(args.entry_gateway, sid, '查我的余额')
    term = [e for e in events if e.get('type') in TERMINAL]
    verdict = {'session': sid, 'kinds': kinds(events), 'terminal': [e.get('type') for e in term],
               'outcomeReason': [e.get('outcomeReason') for e in term],
               'answer_head': text_of(events)[:200], 'terminal_at_sec': terminal_at}
    verdict['平台'] = platform_view(args.base, sid, settle=args.settle_sec)
    # 判据不吃"正文非空"这一口：应答里写着"服务暂时不可用"却仍是 COMPLETE + 全 OK 的 span，
    # 本身就是 SCT-04 要抓的形态（实测就是这样，见《阶段① 实跑记录》第 4 行）。
    mix = verdict['平台'].get('span_status_mix') or {}
    non_ok = {k: v for k, v in mix.items() if k not in ('OK', 'NONE', 'UNSET', '')}
    verdict['span_status_mix'] = mix
    verdict['失败没被洗成成功'] = bool(non_ok) or (
        bool(term) and term[0].get('type') != 'COMPLETE')
    out['toolfailure'] = verdict


def sc_sampling(args, out):
    """矩阵第 11 行（SCT-11 / EVT-14）：采样率置 0 跑 N 轮 —— Trace 侧必须空，会话回放必须还在。

    前置：入口要用 `runner -Only intent-bank-router -Keep -SampleRate 0` 起（这会把 span 全丢掉，
    会话事件那条腿不受采样影响，正是本行要差分的东西）。跑完记得把采样改回 1。
    反向断言按 I-4：Trace 空**不得**被渲染成"0 会话"或"0 延迟"—— 延迟类字段缺数就得出缺数标记，
    不能出一个看起来像实测的 0。
    """
    sid = '%s-sampling' % args.prefix
    rounds = []
    for i in range(args.turns):
        events, at = post_turn(args.entry_gateway, sid, '查我的余额（采样探针第%d轮）' % (i + 1))
        term = [e.get('type') for e in events if e.get('type') in TERMINAL]
        rounds.append({'轮': i + 1, '终结事件': term, '秒': at,
                       '正文头': text_of(events)[:80]})
    verdict = {'session': sid, 'rounds': rounds, '用户输入次数': args.turns}
    verdict['平台'] = platform_view(args.base, sid, settle=args.settle_sec)

    # 会话详情整份留着：延迟/首字类字段在"没有 trace"时到底是 null、缺键，还是出 0，只有原文能说清
    import urllib.parse as _up
    opener, jar = R.build_opener()
    R.call(opener, jar, 'GET', args.base + '/api/v1/auth/csrf')
    R.call(opener, jar, 'POST', args.base + '/api/v1/auth/login',
           {'username': 'jiuwen-admin', 'password': R.read_admin_password(
               pathlib.Path(__file__).resolve().parents[2])}, form=True)
    q = '?systemKey=%s&producer=%s' % (_up.quote(args.expect_system), _up.quote(args.expect_producer))
    st, raw = R.call(opener, jar, 'GET',
                     args.base + '/api/v1/sessions/' + _up.quote(sid) + q)
    detail = R.unwrap(raw)
    verdict['会话详情HTTP'] = st
    verdict['会话详情除turns'] = {k: v for k, v in detail.items()
                                if k not in ('turns', 'timeline', 'events')}
    lat = {k: v for k, v in verdict['会话详情除turns'].items()
           if 'uration' in k or 'ttft' in k.lower() or 'latency' in k.lower()}
    verdict['延迟类字段'] = lat
    verdict['字段里出了假 0'] = sorted(k for k, v in lat.items() if v == 0)

    turn_count = (verdict['平台'].get('session') or {}).get('turnCount')
    verdict['Trace 侧为空'] = not verdict['平台'].get('traces')
    verdict['会话仍有 %d 轮' % args.turns] = (turn_count == args.turns)
    verdict['每轮恰一条终态'] = all(len(r['终结事件']) == 1 for r in rounds)
    # 反向：Trace 空的时候，会话不能一起被判成"没有会话"，延迟也不能出 0
    verdict['未把空 Trace 渲染成 0 会话'] = bool(turn_count) if not verdict['平台'].get('traces') else False
    verdict['未把空 Trace 渲染成 0 延迟'] = not verdict['字段里出了假 0']
    out['sampling'] = verdict


def sc_concurrency(args, out):
    def one(sess_no):
        sid = '%s-c%02d' % (args.prefix, sess_no)
        got = []
        for turn in range(args.turns):
            try:
                events, _ = post_turn(args.leaf_gateway, sid, '查我的余额（并发第%d轮）' % (turn + 1))
                got.append(kinds([e for e in events if e.get('type') in TERMINAL]))
            except Exception as exc:                              # noqa: BLE001
                got.append(['EXC:%s' % type(exc).__name__])
        return sid, got

    t0 = time.time()
    results = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.sessions) as pool:
        for sid, got in pool.map(one, range(1, args.sessions + 1)):
            results[sid] = got
    wall = round(time.time() - t0, 1)

    opener, jar = R.build_opener()
    R.call(opener, jar, 'GET', args.base + '/api/v1/auth/csrf')
    R.call(opener, jar, 'POST', args.base + '/api/v1/auth/login',
           {'username': 'jiuwen-admin',
            'password': R.read_admin_password(pathlib.Path(__file__).resolve().parents[2])}, form=True)
    from datetime import datetime, timedelta
    import urllib.parse
    frm = (datetime.utcnow() - timedelta(hours=6)).strftime('%Y-%m-%dT%H:%M:%SZ')
    st, raw = R.call(opener, jar, 'GET',
                     args.base + '/api/v1/traces?page=0&size=500&from=' + frm)
    rows = R.unwrap(raw).get('content') or []
    by_trace = {}
    for r in rows:
        sid = r.get('sessionId')
        if sid and sid.startswith('%s-c' % args.prefix):
            by_trace.setdefault(r.get('traceId'), set()).add(sid)
    shared = {t: sorted(s) for t, s in by_trace.items() if len(s) > 1}
    per_session = {}
    for r in rows:
        sid = r.get('sessionId')
        if sid and sid.startswith('%s-c' % args.prefix):
            per_session.setdefault(sid, []).append(r.get('traceId'))
    verdict = {
        'sessions': args.sessions, 'turns_each': args.turns, 'wall_sec': wall,
        'terminal_mix': {sid: kinds for sid, kinds in results.items()},
        '会话数_平台有trace': len(per_session),
        '会话数_有应答': sum(1 for v in results.values() if any(k != 'EXC' for k in v)),
        '跨会话共用同一traceId的条数': len(shared),
        '串链样本': dict(list(shared.items())[:5]),
        '每会话trace行数分布': sorted(collections.Counter(
            len(v) for v in per_session.values()).items()),
    }
    out['concurrency'] = verdict


SCENARIOS = {
    'turncount': sc_turncount, 'clarify': sc_clarify, 'refuse': sc_refuse,
    'toolfailure': sc_toolfailure, 'concurrency': sc_concurrency, 'sampling': sc_sampling,
}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument('--base', default='http://127.0.0.1:9090')
    ap.add_argument('--entry-gateway', default='http://127.0.0.1:18302/api/bank/chat')
    ap.add_argument('--leaf-gateway', default='http://127.0.0.1:18300/api/bank/chat')
    ap.add_argument('--prefix', default='mx-1015')
    ap.add_argument('--scenario', default='all', choices=list(SCENARIOS) + ['all'])
    ap.add_argument('--expect-system', default='mobile-bank-jiuwen-java',
                    help='采样那行要用复合身份直读会话详情（裸 id 会 409）')
    ap.add_argument('--expect-producer', default='mobile-bank-jiuwen-java-e2e')
    ap.add_argument('--sessions', type=int, default=20)
    ap.add_argument('--turns', type=int, default=3)
    ap.add_argument('--settle-sec', type=int, default=12)
    ap.add_argument('--json-out', default='')
    args = ap.parse_args()

    for name, gw in (('entry', args.entry_gateway), ('leaf', args.leaf_gateway)):
        try:
            urllib.request.urlopen(urllib.request.Request(gw.replace('/api/bank/chat', '/healthz'),
                                                          method='GET'), timeout=5).read()
        except Exception:                                        # noqa: BLE001
            print('BLOCKED: %s 网关不通（%s）—— 先按手册把载体与网关起来' % (name, gw))
            return 2

    out = {}
    todo = list(SCENARIOS) if args.scenario == 'all' else [args.scenario]
    for name in todo:
        if name == 'concurrency' and args.scenario == 'all':
            continue                                             # all 不自动跑并发（贵且慢）
        print('=== 场景 %s' % name)
        SCENARIOS[name](args, out)
        print('   ', json.dumps(out[name], ensure_ascii=False)[:220])
    blob = json.dumps(out, ensure_ascii=False, indent=1)
    if args.json_out:
        pathlib.Path(args.json_out).parent.mkdir(parents=True, exist_ok=True)
        pathlib.Path(args.json_out).write_text(blob, encoding='utf-8')
        print('证据 JSON：%s' % args.json_out)
    else:
        print(blob[:1500])
    return 0


if __name__ == '__main__':
    sys.exit(main())
