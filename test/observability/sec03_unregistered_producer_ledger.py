# -*- coding: utf-8 -*-
"""SEC-03 未登记 producer 归属判据（合成计划 §5㉓(3)(4) 的落地件）。

判据（主人 10-17 04:05 裁定原样）：
  1) 未登记 producer 的行落 system_key='UNKNOWN'；
  2) 已登记三系统 mobile-bank-jiuwen-java / mbank-demo / java-jiuwen 的行数增量全为 0；
  3) 刷盘之后 obs_metric_rejection 里 reason='UNREGISTERED_SYSTEM' 的 count_value **合计**
     增加量等于投递批次数（合计要数全部行，不许取首行）；
  4) 事件路对未登记 producer 返回 202 是合意的，只要落库身份仍是 UNKNOWN——
     202 不写进失败条件，也不把接口改成 4xx；
  5) 反向（I-1）：未登记名故意取已登记名的前缀形态，平台不得按前缀猜成演示系统。

批次定义与代码对齐（所以"批次数"这个单位是有依据的，不是凑的）：
  - OTLP traces：MetricRejectionLedger.record 在 OtlpParserService.resolutionFor 里调，
    粒度是**每个 resourceSpans 一次**（:588-593 循环），不是每个 span 一次 ⇒ 一份带 3 个
    span 的批次只记 1 次，这正好也是本件要证的计数口径；
  - 会话事件：SessionEventIngestService.stampSystem 在受理路径里调（:235），
    每个**被受理的事件**一次 ⇒ 每批只放 1 个事件，使"批次"与"记账次数"同为 1。
  所以 5 个 HTTP 批次 ⇒ 期望台账增量恰为 5。

台账是内存累加 + 定时刷盘（MetricRejectionLedger:118，observability.rejection.flush-interval
默认 PT30S）：本件先空等一个刷盘周期把既有 pending 落干净，再取基线，否则把"上一轮还没刷"
的存量算进我的增量里，会得到一条假 FAIL。

合成行一律带 obs.probe.marker=sec03-fixture；token 只从 gitignore 的本地文件读，
不打进命令行、不打进日志、不打印。
"""
from __future__ import annotations


import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from ingest_token_support import resolve_ingest_token, IngestTokenError  # noqa: E402

# 仓库根只能从实际 __file__ 定位（搬迁 checkout 后自动跟随）；不接受继承环境换源。
REPO = Path(__file__).resolve().parents[2].as_posix()
BASE = 'http://127.0.0.1:9090'
# 10-22 token 收口：旧文件常量已退役，读取统一走 resolve_ingest_token(REPO)
H2JAR = os.path.join(os.path.expanduser('~'), '.m2', 'repository', 'com', 'h2database', 'h2',
                     '2.3.232', 'h2-2.3.232.jar')
H2_URL = ('jdbc:h2:file:' + REPO + '/observability/backend/data/observability;'
          'MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE')

MARK = 'sec03-fixture'
STAMP = time.strftime('%y%m%d%H%M%S')
REGISTERED = ('mobile-bank-jiuwen-java', 'mbank-demo', 'java-jiuwen')

# 两个未登记 service.name：一个中性，一个故意取已登记服务名（mbank-demo 注册的是
# mobile-bank-demo / mobile-ai-bank-agent）的前缀形态，用来打"按前缀猜"这条反向。
NEUTRAL_SVC = 'sec03-unreg-svc-' + STAMP
PREFIX_SVC = 'mobile-bank-demo-unreg-svc-' + STAMP
NEUTRAL_PROD = 'sec03-unreg-prod-' + STAMP
PREFIX_PROD = 'mobile-ai-bank-agent-unreg-prod-' + STAMP

TRACE_IDS = ['5ec0%028x' % (int(STAMP) + i) for i in range(3)]
SESSION_IDS = ['sec03-%s-%d' % (STAMP, i) for i in (0, 1, 2)]

results = []


def add(check, expect, actual, ok, note=''):
    results.append(ok)
    print('%-4s %s ｜ 期望 %s 实到 %s %s' % ('PASS' if ok else 'FAIL', check, expect, actual, note))


def ingest_token():
    # 10-22 token 收口：统一走公共读取，不再读旧文件末行
    try:
        return resolve_ingest_token(REPO)
    except IngestTokenError as exc:
        raise SystemExit('RESULT BLOCKED（取不到 ingest token: %s）' % exc.code)


def sql(statement):
    out = subprocess.run(['java', '-cp', H2JAR, 'org.h2.tools.Shell', '-url', H2_URL, '-user', 'sa',
                          '-sql', statement], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                         text=True, encoding='utf-8', errors='replace')
    text = out.stdout or ''
    rows = [ln.strip()[4:] for ln in text.splitlines() if ln.strip().startswith('RES=')]
    if not rows and ('Error' in text or out.returncode != 0):
        print('  !! H2 报错：%s' % ' / '.join(ln for ln in text.splitlines() if 'Error' in ln)[:300])
    return rows


def ledger():
    """台账全部行（不取首行）：返回 {source_metric_name: count_value}。"""
    table = {}
    for line in sql("SELECT concat('RES=', source_metric_name, '~', count_value) "
                    "FROM obs_metric_rejection WHERE reason='UNREGISTERED_SYSTEM'"):
        name, _, value = line.rpartition('~')
        table[name] = int(value)
    return table


def system_rows(table):
    rows = {}
    for line in sql("SELECT concat('RES=', system_key, '~', count(*)) FROM %s GROUP BY system_key" % table):
        key, _, value = line.rpartition('~')
        rows[key or 'NULL'] = int(value)
    return rows


def post(path, payload):
    body = json.dumps(payload).encode('utf-8')
    req = urllib.request.Request(BASE + path, data=body, method='POST',
                                 headers={'Content-Type': 'application/json',
                                          'Accept': 'application/json',
                                          'Authorization': 'Bearer ' + ingest_token()})
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, resp.read().decode('utf-8', 'replace')
    except urllib.error.HTTPError as err:
        return err.code, err.read().decode('utf-8', 'replace')


def attr(key, value):
    return {'key': key, 'value': {'stringValue': value}}


def trace_payload(service_name, trace_hex, span_count):
    """lowerCamelCase 形状（照抄 test/observability/jiuwen_java_row10_cross_system_probe.py:otlp_trace）：
    平台 DTO 按 camelCase 绑定 + ignoreUnknown，snake_case 会 HTTP 200 但 parsed=0。"""
    nano = int(time.time() * 1_000_000_000)
    spans = []
    for i in range(span_count):
        spans.append({'traceId': trace_hex,
                      'spanId': '%016x' % (int(STAMP) + i + 7000),
                      'parentSpanId': '' if i == 0 else '%016x' % (int(STAMP) + 7000),
                      'name': 'chain.Sec03UnregisteredProbe' if i == 0 else 'tool.probe_%d' % i,
                      'kind': 2,
                      'startTimeUnixNano': str(nano + i * 1_000_000),
                      'endTimeUnixNano': str(nano + i * 1_000_000 + 500_000),
                      'status': {'code': 1},
                      'attributes': [attr('session.id', SESSION_IDS[0]),
                                     attr('obs.probe.marker', MARK),
                                     attr('gen_ai.agent.name', service_name)]})
    return {'resourceSpans': [{'resource': {'attributes': [attr('service.name', service_name)]},
                               'scopeSpans': [{'scope': {'name': MARK}, 'spans': spans}]}]}


def event_payload(producer, session_id, turn, trace_hex, index):
    # event_id 是 inbox 的幂等键：两条事件的 turn 都是 1，若键只按 turn 生成就会第二条撞
    # 第一条（DUPLICATE 直接返回、走不到 stampSystem），台账会少记一次变成假 FAIL。
    return {'schema_version': '1.0',
            'event_id': 'evt-%s-%s-%d-%d' % (MARK, STAMP, index, turn),
            'event_type': 'TURN_COMPLETED',
            'occurred_at': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
            'producer': producer, 'session_id': session_id, 'turn_id': 'turn-%d' % turn,
            'sequence': turn, 'trace_id': trace_hex, 'status': 'COMPLETED',
            'safe_projection': {'input_summary': 'SEC-03 未登记 producer 探针 ' + MARK,
                                'output_summary': '合成，非银行业务', 'duration_ms': 90}}


def wait_flush(seconds, label):
    print('  … 等台账刷盘 %ds（%s）' % (seconds, label))
    time.sleep(seconds)


def main():
    print('STAMP=%s marker=%s' % (STAMP, MARK))
    print('未登记 service.name：中性 %s / 前缀形态 %s' % (NEUTRAL_SVC, PREFIX_SVC))
    print('未登记 producer    ：中性 %s / 前缀形态 %s' % (NEUTRAL_PROD, PREFIX_PROD))

    # 先空等一个刷盘周期，把上一轮遗留的 pending 落干净，再取基线（§5㉓(4)）。
    wait_flush(35, '清存量')
    base_ledger = ledger()
    base_total = sum(base_ledger.values())
    base_spans = system_rows('spans')
    base_facts = system_rows('session_fact_events')
    print('基线：台账合计 %d（%d 行）；spans %s；session_fact_events %s'
          % (base_total, len(base_ledger),
             {k: base_spans.get(k, 0) for k in REGISTERED},
             {k: base_facts.get(k, 0) for k in REGISTERED}))

    batches = []
    code, body = post('/v1/traces', trace_payload(NEUTRAL_SVC, TRACE_IDS[0], 3))
    batches.append(('traces 批次1（1 resourceSpans × 3 span，中性名）', code, body))
    code, body = post('/v1/traces', trace_payload(PREFIX_SVC, TRACE_IDS[1], 1))
    batches.append(('traces 批次2（前缀形态名）', code, body))
    code, body = post('/v1/traces', trace_payload(NEUTRAL_SVC, TRACE_IDS[2], 1))
    batches.append(('traces 批次3（中性名再投一批）', code, body))
    code, body = post('/api/v1/sessions/events',
                      event_payload(NEUTRAL_PROD, SESSION_IDS[1], 1, TRACE_IDS[0], 4))
    batches.append(('会话事件批次4（中性 producer）', code, body))
    code, body = post('/api/v1/sessions/events',
                      event_payload(PREFIX_PROD, SESSION_IDS[2], 1, TRACE_IDS[1], 5))
    batches.append(('会话事件批次5（前缀形态 producer）', code, body))

    for label, code, body in batches:
        print('  POST %-42s -> HTTP %s %s' % (label, code, body[:90].replace('\n', ' ')))

    expect_batches = len(batches)
    ok_codes = all(c in (200, 202, 203) for _, c, _ in batches)
    add('投递全部被接受（202 对 UNKNOWN 是合意的，不作失败条件）', '全部 2xx',
        ','.join(str(c) for _, c, _ in batches), ok_codes)

    # 刷盘：轮询到增量连续两次不变，最长 120s（fixedDelay PT30S，不是一次性定时）。
    total = None
    stable = 0
    previous = None
    for _ in range(24):
        wait_flush(10, '轮询增量')
        after = ledger()
        total = sum(after.values())
        delta = total - base_total
        print('  … 台账合计 %d（基线 %d，增量 %d）' % (total, base_total, delta))
        if previous is not None and delta == previous:
            stable += 1
            if stable >= 1 and delta >= expect_batches:
                break
        else:
            stable = 0
        previous = delta
    after = ledger()
    total = sum(after.values())
    delta = total - base_total

    add('刷盘后 reason=UNREGISTERED_SYSTEM 的 count_value 合计增量 == 批次数（数全部行）',
        expect_batches, delta, delta == expect_batches)

    moved = {name: after.get(name, 0) - base_ledger.get(name, 0) for name in after}
    moved = {name: value for name, value in moved.items() if value}
    mine = {name: value for name, value in moved.items()
            if name in (NEUTRAL_SVC, PREFIX_SVC, NEUTRAL_PROD, PREFIX_PROD)}
    print('  增量明细（按 source_metric_name）：全部 %s / 本次探针 %s' % (moved, mine))
    add('增量全部来自本次四个未登记名（无并发噪声混入）', expect_batches,
        sum(mine.values()), sum(mine.values()) == expect_batches and moved == mine,
        '；每个未登记名的记账次数 %s' % mine)
    add('记账粒度是批次/资源而不是 span（中性名 2 批共 4 个 span，只记 2 次）', '2',
        mine.get(NEUTRAL_SVC, 0), mine.get(NEUTRAL_SVC, 0) == 2,
        '；批次1 一个 resourceSpans 带 3 个 span，批次3 带 1 个，合计应记 2 次')

    # 落库身份
    placeholders = ','.join("'%s'" % t for t in TRACE_IDS)
    span_rows = sql("SELECT concat('RES=', coalesce(system_key,'NULL'), '~', count(*)) FROM spans "
                    "WHERE trace_id IN (%s) GROUP BY system_key" % placeholders)
    span_map = {line.rpartition('~')[0]: int(line.rpartition('~')[2]) for line in span_rows}
    print('  探针 span 归属 %s（期望 5 条全在 UNKNOWN）' % span_map)
    add('探针 span 全部落 system_key=UNKNOWN', "{'UNKNOWN': 5}", span_map,
        span_map == {'UNKNOWN': 5})

    fact_rows = sql("SELECT concat('RES=', coalesce(system_key,'NULL'), '~', count(*)) "
                    "FROM session_fact_events WHERE producer IN ('%s','%s') GROUP BY system_key"
                    % (NEUTRAL_PROD, PREFIX_PROD))
    fact_map = {line.rpartition('~')[0]: int(line.rpartition('~')[2]) for line in fact_rows}
    print('  探针会话事实归属 %s（期望 2 条全在 UNKNOWN）' % fact_map)
    add('探针会话事件全部落 system_key=UNKNOWN', "{'UNKNOWN': 2}", fact_map,
        fact_map == {'UNKNOWN': 2})

    after_spans = system_rows('spans')
    after_facts = system_rows('session_fact_events')
    span_deltas = {k: after_spans.get(k, 0) - base_spans.get(k, 0) for k in REGISTERED}
    fact_deltas = {k: after_facts.get(k, 0) - base_facts.get(k, 0) for k in REGISTERED}
    print('  三已登记系统增量 spans %s / session_fact_events %s' % (span_deltas, fact_deltas))
    add('差分：三已登记系统 spans 行数增量为 0', '{0,0,0}', span_deltas,
        all(value == 0 for value in span_deltas.values()))
    add('差分：三已登记系统会话事件行数增量为 0（含前缀形态不得猜成 mbank-demo）', '{0,0,0}',
        fact_deltas, all(value == 0 for value in fact_deltas.values()))

    leaked = sql("SELECT concat('RES=', count(*)) FROM spans "
                 "WHERE attributes LIKE '%%%s%%' AND coalesce(system_key,'') <> 'UNKNOWN'" % MARK)
    add('反向：带探针标记的 span 没有一条被归到别的系统', '0', leaked[0] if leaked else '读取失败',
        leaked == ['0'])

    print('\nRESULT %s（PASS %d / FAIL %d）' % (
        'PASS' if all(results) else 'FAIL', sum(results), len(results) - sum(results)))
    return 0 if all(results) else 1


if __name__ == '__main__':
    sys.exit(main())
