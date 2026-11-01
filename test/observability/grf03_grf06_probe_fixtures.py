# -*- coding: utf-8 -*-
"""GRF-03 / GRF-06 夹具灌数与 API 腿（合成计划 §5㉓(1) 的落地件）。

主人裁定原样：夹具**投递身份用现在的载体系统**（不另绑 ingest producer，也不给合成系统开
机器授权），每条必须带 `obs.probe.marker`，`graph.id` 一律 `grf-probe-` 前缀；签银行业务行时
把带这个标记的行排除；没有标记的投递不算夹具证据。页面那半等 8765 的前台登录窗口。

本件只做四件事，都是不依赖登录的那半：
  1) 以载体系统 `mobile-bank-jiuwen-java` 的已登记 service.name 投四份 OTLP 合成 trace：
     GRF-03 单顶层 GRAPH_RUN / GRF-03 双顶层 GRAPH_RUN / GRF-06 合法定义正控制 /
     GRF-06 非法 JSON 定义负例；
  2) 用 H2 复核这四批确实归到载体系统且带标记（没标记=夹具没投进去）；
  3) 用一个只授权载体系统的 VIEWER 账号走真实读路径 `GET /api/v1/traces/{traceId}`，
     把**平台真实返回的详情报文**存成 test/observability/fixtures/grf_probe_1017/*.json；
  4) 断言 API 腿：顶层 GRAPH_RUN 数 1 vs 2、合法定义可读回、非法定义被跳过且采集调用仍可见。

"1 个走内联定义、2 个才保持复合布局"这一句的判定不由本脚本自说自话：报文交给前端**现行函数**
`selectRunCanvas`（observability/frontend/src/components/trace-detail/tvdModel.js:693-712）判，
见 test/observability/grf_probe_canvas_judgment.mjs。DOM 与截图仍缺，整行保持 NOT_RUN。

属性形状注意（都是本仓实测踩过的坑，别再踩）：
  - OTLP/JSON 必须 lowerCamelCase，snake_case 会 HTTP 200 但 parsed=0；
  - 顶层 GRAPH_RUN 靠 `ai.span.kind=GRAPH_RUN` 归一（TraceQueryService.normalizeSpanKind:2537
    优先取上游显式声明的 ai.span.kind）；
  - trace_id 必须每条夹具唯一，否则同名会话下后投的那条会被当重复 trace 丢掉；
  - `graph.definition` 保持 < 8192 字符：只有超限正文才会被归档成 ref，小定义原样内联
    （§5⑱），本件要测的是内联解析分支，不是归档分支。
"""
from __future__ import annotations


import json
import os
import pathlib
import secrets
import subprocess
import sys
import time
import urllib.error
import urllib.request

# 仓库根只能从实际 __file__ 定位（搬迁 checkout 后自动跟随）；不接受继承环境换源。
_HERE = pathlib.Path(__file__).resolve().parent
REPO = pathlib.Path(_HERE.parents[1])
sys.path.insert(0, str(_HERE))
from ingest_token_support import resolve_ingest_token, IngestTokenError  # noqa: E402
from b1_http_verification import build_opener, call, login, prime_csrf, unwrap  # noqa: E402
import jiuwen_java_carrier_reconciliation as R  # noqa: E402

BASE = 'http://127.0.0.1:9090'
# 10-22 token 收口：旧文件常量已退役，读取统一走 resolve_ingest_token(REPO)
H2JAR = os.path.join(os.path.expanduser('~'), '.m2', 'repository', 'com', 'h2database', 'h2',
                     '2.3.232', 'h2-2.3.232.jar')
H2_URL = (str(REPO) + '/observability/backend/data/observability;'
          'MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE').replace('\\', '/')
H2_URL = 'jdbc:h2:file:' + H2_URL

CARRIER_SYSTEM = 'mobile-bank-jiuwen-java'
# 载体系统登记的就是这三个 service.name（obs_system.resource_service_names），
# 按主人裁定用"现在的载体系统"身份投递合成夹具。
CARRIER_SERVICE = 'intent-bank-router'
MARKER = 'grf-probe-1017'
STAMP = time.strftime('%y%m%d%H%M%S')
SUFFIX = secrets.token_hex(3)
FIXTURE_DIR = REPO / 'test' / 'observability' / 'fixtures' / 'grf_probe_1017'
READER = 'grf-read-%s' % SUFFIX

results = []


def add(check, expect, actual, note, ok):
    results.append(ok)
    print('%-4s %s ｜ 期望 %s 实到 %s ｜ %s' % ('PASS' if ok else 'FAIL', check, expect, actual, note))


def ingest_token():
    # 10-22 token 收口：统一走公共读取，不再读旧文件末行
    try:
        return resolve_ingest_token(REPO)
    except IngestTokenError as exc:
        raise SystemExit('RESULT BLOCKED（取不到 ingest token: %s）' % exc.code)


def machine_post(path, payload):
    req = urllib.request.Request(BASE + path, data=json.dumps(payload).encode('utf-8'), method='POST',
                                 headers={'Content-Type': 'application/json',
                                          'Accept': 'application/json',
                                          'Authorization': 'Bearer ' + ingest_token()})
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, resp.read().decode('utf-8', 'replace')
    except urllib.error.HTTPError as err:
        return err.code, err.read().decode('utf-8', 'replace')


def sql(statement):
    out = subprocess.run(['java', '-cp', H2JAR, 'org.h2.tools.Shell', '-url', H2_URL, '-user', 'sa',
                          '-sql', statement], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                         text=True, encoding='utf-8', errors='replace')
    text = out.stdout or ''
    rows = [ln.strip()[4:] for ln in text.splitlines() if ln.strip().startswith('RES=')]
    if not rows and ('Error' in text or out.returncode != 0):
        print('  !! H2 报错：%s' % ' / '.join(ln for ln in text.splitlines() if 'Error' in ln)[:300])
    return rows


def attr(key, value):
    return {'key': key, 'value': {'stringValue': value}}


def definition(graph_id, node_count):
    """合法内联定义：nodes 有唯一 id、edges 是数组（后端 requireDefinition 的同款形状）。
    刻意不写 system / graphId 字段，免得前端 inlineDefinitionMatches 去比对这两个键。"""
    nodes = [{'id': 'n%d' % i, 'label': 'grf-probe-%s-node%d' % (graph_id[-6:], i)}
             for i in range(1, node_count + 1)]
    edges = [{'from': 'n%d' % i, 'to': 'n%d' % (i + 1)} for i in range(1, node_count)]
    return json.dumps({'synthetic': True, 'probe': MARKER, 'nodes': nodes, 'edges': edges},
                      ensure_ascii=False)


MALFORMED_TAIL = 'grf-probe-broken-tail'


def malformed_definition():
    """故意半截 JSON：合法前缀 + 截断，模拟"定义正文写坏了"。"""
    return ('{"synthetic": true, "nodes": [{"id": "n1", "label": "一半"}, '
            + '{"id": "n2", "label": "' + MALFORMED_TAIL)


def span_payload(trace_hex, spans):
    return {'resourceSpans': [{
        'resource': {'attributes': [attr('service.name', CARRIER_SERVICE),
                                    attr('deployment.environment.name', 'carrier-local')]},
        'scopeSpans': [{'scope': {'name': MARKER}, 'spans': spans}]}]}


def make_span(trace_hex, span_hex, parent_hex, name, kind, extra, start_ns):
    attributes = [attr('session.id', 'grf-probe-%s' % STAMP),
                  attr('obs.probe.marker', MARKER),
                  attr('ai.span.kind', kind),
                  attr('gen_ai.agent.name', CARRIER_SERVICE)]
    for key, value in extra.items():
        attributes.append(attr(key, value))
    return {'traceId': trace_hex, 'spanId': span_hex, 'parentSpanId': parent_hex or '',
            'name': name, 'kind': 2,
            'startTimeUnixNano': str(start_ns), 'endTimeUnixNano': str(start_ns + 40_000_000),
            'status': {'code': 1}, 'attributes': attributes}


def hex_id(prefix, index):
    return ('%s%028x' % (prefix, int(STAMP) * 100 + index))[:32]


def build_fixtures():
    nano = int(time.time() * 1_000_000_000)
    fixtures = []

    # 1) GRF-03 单顶层 GRAPH_RUN
    t1 = hex_id('5bf0', 1)
    g1 = 'grf-probe-031-%s' % STAMP
    r1 = 'grf-probe-run-031-%s' % STAMP
    s1a = t1[:16]
    s1b = '%016x' % (int(STAMP) + 11)
    fixtures.append({
        'name': 'grf03-single-run', 'trace_id': t1, 'expect_runs': 1,
        'expect_definition': 'valid',
        'payload': span_payload(t1, [
            make_span(t1, s1a, None, 'graph.run.balance_probe', 'GRAPH_RUN',
                      {'graph.id': g1, 'graph.run.id': r1, 'graph.definition': definition(g1, 3)},
                      nano),
            make_span(t1, s1b, s1a, 'tool.query_balance_probe', 'GRAPH_NODE',
                      {'graph.id': g1, 'graph.run.id': r1, 'graph.node.id': 'n2'}, nano + 1_000_000)]),
    })

    # 2) GRF-03 双顶层 GRAPH_RUN（同一 trace 两个 graph.run.id，两个都无 GRAPH_RUN 父）
    t2 = hex_id('5bf0', 2)
    g2a = 'grf-probe-032a-%s' % STAMP
    g2b = 'grf-probe-032b-%s' % STAMP
    s2a = t2[:16]
    s2b = '%016x' % (int(STAMP) + 21)
    s2c = '%016x' % (int(STAMP) + 22)
    s2d = '%016x' % (int(STAMP) + 23)
    fixtures.append({
        'name': 'grf03-composite-runs', 'trace_id': t2, 'expect_runs': 2,
        'expect_definition': 'valid',
        'payload': span_payload(t2, [
            make_span(t2, s2a, None, 'graph.run.transfer_probe', 'GRAPH_RUN',
                      {'graph.id': g2a, 'graph.run.id': 'grf-probe-run-032a-%s' % STAMP,
                       'graph.definition': definition(g2a, 2)}, nano),
            make_span(t2, s2b, None, 'graph.run.statement_probe', 'GRAPH_RUN',
                      {'graph.id': g2b, 'graph.run.id': 'grf-probe-run-032b-%s' % STAMP,
                       'graph.definition': definition(g2b, 2)}, nano + 5_000_000),
            make_span(t2, s2c, s2a, 'tool.do_transfer_probe', 'GRAPH_NODE',
                      {'graph.id': g2a, 'graph.run.id': 'grf-probe-run-032a-%s' % STAMP,
                       'graph.node.id': 'n2'}, nano + 1_000_000),
            make_span(t2, s2d, s2b, 'tool.print_statement_probe', 'GRAPH_NODE',
                      {'graph.id': g2b, 'graph.run.id': 'grf-probe-run-032b-%s' % STAMP,
                       'graph.node.id': 'n2'}, nano + 6_000_000)]),
    })

    # 3) GRF-06 正控制：合法定义应能按详情接口读回
    t3 = hex_id('5bf0', 3)
    g3 = 'grf-probe-06v-%s' % STAMP
    s3a = t3[:16]
    fixtures.append({
        'name': 'grf06-valid-definition', 'trace_id': t3, 'expect_runs': 1,
        'expect_definition': 'valid',
        'payload': span_payload(t3, [
            make_span(t3, s3a, None, 'graph.run.valid_probe', 'GRAPH_RUN',
                      {'graph.id': g3, 'graph.run.id': 'grf-probe-run-06v-%s' % STAMP,
                       'graph.definition': definition(g3, 4)}, nano)]),
    })

    # 4) GRF-06 负例：非法 JSON 定义必须被跳过，采集调用仍可见（数据腿）
    t4 = hex_id('5bf0', 4)
    g4 = 'grf-probe-06b-%s' % STAMP
    s4a = t4[:16]
    s4b = '%016x' % (int(STAMP) + 41)
    fixtures.append({
        'name': 'grf06-malformed-definition', 'trace_id': t4, 'expect_runs': 1,
        'expect_definition': 'malformed', 'bad_definition': malformed_definition(),
        'payload': span_payload(t4, [
            make_span(t4, s4a, None, 'graph.run.broken_probe', 'GRAPH_RUN',
                      {'graph.id': g4, 'graph.run.id': 'grf-probe-run-06b-%s' % STAMP,
                       'graph.definition': malformed_definition()}, nano),
            make_span(t4, s4b, s4a, 'tool.probe_node', 'GRAPH_NODE',
                      {'graph.id': g4, 'graph.run.id': 'grf-probe-run-06b-%s' % STAMP,
                       'graph.node.id': 'n1'}, nano + 1_000_000)]),
    })
    return fixtures


def as_reader(username, first_password):
    """登录后必须过 mustChangePassword 这一关：新建账号没过这关时**所有**读路径都回 403
    （sec04 上一轮就是被这条坑成"谁都 403 像越权被拒"）。这是脚本坑，不是产品行为。"""
    second = first_password + '-Rq9'
    opener, jar = build_opener()
    status, body, used = login(opener, jar, BASE, username, [first_password])
    if status != 200:
        add('只读账号登录', 200, status, (body or '')[:120], False)
        return None
    me_status, me_body = call(opener, jar, 'GET', BASE + '/api/v1/auth/me')
    if bool(unwrap(me_body).get('mustChangePassword')):
        prime_csrf(opener, jar, BASE)
        change_status, change_body = call(opener, jar, 'POST', BASE + '/api/v1/auth/change-password',
                                          {'oldPassword': used, 'newPassword': second})
        if change_status != 200:
            add('只读账号强制改密', 200, change_status, (change_body or '')[:120], False)
            return None
        opener, jar = build_opener()
        status, body, used = login(opener, jar, BASE, username, [second])
        if status != 200:
            add('改密后重登', 200, status, (body or '')[:120], False)
            return None
    return opener, jar


def open_reader_session():
    """建一个只授权载体系统的 VIEWER，走真实读路径。口令运行时生成，不打印、不落盘。"""
    admin_pw = R.read_admin_password(REPO)
    if not admin_pw:
        return None
    rot = 'Grf!' + secrets.token_urlsafe(14)
    opener, jar = build_opener()
    status, body, used = login(opener, jar, BASE, 'jiuwen-admin', [admin_pw, admin_pw + '-Rot9!'])
    if status != 200:
        add('管理员登录', 200, status, '见会话输出', False)
        return None
    prime_csrf(opener, jar, BASE)
    status, body = call(opener, jar, 'POST', BASE + '/api/v1/security/users',
                        {'username': READER, 'displayName': 'GRF 夹具只读探针',
                         'password': rot, 'roles': ['VIEWER']})
    payload = unwrap(body)
    uid = payload.get('id') or payload.get('userId')
    if not uid:
        add('建只读账号', '200/有 id', '%s/%s' % (status, bool(uid)), (body or '')[:120], False)
        return None
    prime_csrf(opener, jar, BASE)
    status, body = call(opener, jar, 'POST', BASE + '/api/v1/admin/system-scope',
                        {'userId': uid, 'systemKey': CARRIER_SYSTEM})
    add('只读账号授权 %s' % CARRIER_SYSTEM, 200, status, 'uid=%s' % uid, status == 200)
    return as_reader(READER, rot)


def top_level_graph_runs(detail):
    """与前端 selectRunCanvas 同口径的"顶层 GRAPH_RUN"计数，只用于 API 腿自检；
    模式判定（composite / definition / collected）交给真实前端函数那件。"""
    spans = [s for s in detail.get('collectedSpans') or []
             if s.get('spanId') and not str(s['spanId']).startswith('virt:')]
    by_id = {s['spanId']: s for s in spans}
    def is_run(s):
        kind = str(s.get('spanKind') or (s.get('attributes') or {}).get('ai.span.kind') or '').upper()
        return kind in ('GRAPH_RUN', 'GRAPH')
    return len([s for s in spans if is_run(s)
                and not (s.get('parentSpanId') and is_run(by_id.get(s['parentSpanId'], {})))])


def main():
    FIXTURE_DIR.mkdir(parents=True, exist_ok=True)
    fixtures = build_fixtures()
    print('STAMP=%s marker=%s 投递身份=%s（service.name=%s）'
          % (STAMP, MARKER, CARRIER_SYSTEM, CARRIER_SERVICE))

    for fx in fixtures:
        status, body = machine_post('/v1/traces', fx['payload'])
        data = unwrap(body).get('data') if isinstance(unwrap(body), dict) else None
        parsed = (data or {}).get('parsed') if isinstance(data, dict) else unwrap(body).get('parsed')
        fx['posted'] = (status, parsed)
        print('  POST %-28s span=%d -> HTTP %s parsed=%s'
              % (fx['name'], len(fx['payload']['resourceSpans'][0]['scopeSpans'][0]['spans']),
                 status, parsed))
        time.sleep(1)

    time.sleep(9)  # 载体侧 BatchSpanProcessor 是 5-7s 窗口；合成直投是同步入库，这里留导出/落库余量
    for fx in fixtures:
        expect_spans = len(fx['payload']['resourceSpans'][0]['scopeSpans'][0]['spans'])
        got = sql("SELECT concat('RES=', coalesce(system_key,'NULL'), '~', count(*)) FROM spans "
                  "WHERE trace_id='%s' GROUP BY system_key" % fx['trace_id'])
        fx['db_rows'] = got
        marked = sql("SELECT concat('RES=', count(*)) FROM spans WHERE trace_id='%s' "
                     "AND attributes LIKE '%%%s%%'" % (fx['trace_id'], MARKER))
        fx['db_marked'] = marked[0] if marked else ''
        counts = {}
        for line in got:
            key, _, value = line.rpartition('~')
            counts[key] = int(value)
        attributed = counts.get(CARRIER_SYSTEM, 0)
        ok = (fx['posted'][0] == 200 and attributed == expect_spans and len(counts) == 1)
        add('%s 入库归属载体系统且带标记' % fx['name'], '%d 行 %s' % (expect_spans, CARRIER_SYSTEM),
            ' / '.join(got) + ' 标记行=' + fx['db_marked'],
            '没标记的投递不算夹具证据（§5㉓(1)）',
            ok and fx['db_marked'] == str(expect_spans))

    session = open_reader_session()
    if session is None:
        print('RESULT BLOCKED（读路径会话没建起来，API 腿未跑）')
        return 2
    opener, jar = session

    for fx in fixtures:
        status, body = call(opener, jar, 'GET', BASE + '/api/v1/traces/' + fx['trace_id'])
        detail = unwrap(body)
        fx['detail_status'] = status
        if status != 200 or not detail:
            add('%s 详情读取' % fx['name'], 200, status, (body or '')[:140], False)
            continue
        out = FIXTURE_DIR / ('%s.json' % fx['name'])
        out.write_text(json.dumps(detail, ensure_ascii=False, indent=1), encoding='utf-8')
        fx['detail'] = detail
        fx['fixture_path'] = str(out.relative_to(REPO)).replace('\\', '/')
        runs = top_level_graph_runs(detail)
        definition_text = detail.get('graphDefinition')
        add('%s 顶层 GRAPH_RUN 数' % fx['name'], fx['expect_runs'], runs,
            'collectedSpans=%d 条' % len(detail.get('collectedSpans') or []), runs == fx['expect_runs'])
        if fx['expect_definition'] == 'valid':
            parsed_def = None
            try:
                parsed_def = json.loads(definition_text) if definition_text else None
            except json.JSONDecodeError:
                parsed_def = None
            add('%s 合法定义可回读' % fx['name'], 'nodes 非空',
                'len=%s' % (len(parsed_def.get('nodes') or []) if parsed_def else 'null'),
                '详情接口 graphDefinition 字段',
                bool(parsed_def) and bool(parsed_def.get('nodes')))
        else:
            bad = fx['bad_definition']
            leaked = definition_text and (definition_text == bad or definition_text in bad
                                          or bad[:40] in (definition_text or ''))
            add('%s 非法定义被跳过（不得半截回读）' % fx['name'], 'graphDefinition 为空',
                repr(definition_text)[:60], '半截正文被当定义回读就是"半截图"的数据形态',
                not leaked and not definition_text)
            add('%s 非法定义下采集调用仍可见' % fx['name'], '>=2 条 span',
                len(detail.get('collectedSpans') or []), '跳过定义不得连带丢掉采集到的调用',
                len(detail.get('collectedSpans') or []) >= 2)

    print('\n夹具报文：%s（供 test/observability/grf_probe_canvas_judgment.mjs 按前端现行函数判定）'
          % FIXTURE_DIR)
    print('未证部分：8765 图视图 DOM 与截图（主人前台登录后补），GRF-03/06 整行仍 NOT_RUN；'
          'GRF-09 需要 /api/v1/graph-runs 结构化入口，本栈 ingest 机器授权范围为空，见 §5 遗留。')
    print('RESULT %s（PASS %d / FAIL %d）' % ('PASS' if all(results) else 'FAIL',
                                              sum(results), len(results) - sum(results)))
    return 0 if all(results) else 1


if __name__ == '__main__':
    sys.exit(main())
