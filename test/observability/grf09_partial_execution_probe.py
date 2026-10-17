"""GRF-09「定义 6 节点、执行记录只覆盖 4 个」夹具与 API 腿（详设 79 §13、用例 GRF-09）。

为什么要有这一件：GRF-09 的判据是**缺数不伪装**——定义里有 6 个节点、执行记录只覆盖 4 个时，
页面与接口都必须把缺的那 2 个标成"未知"，**不得**由定义推定成"未执行"，也不得由时间顺序补齐。
10-17 复核把阻塞点钉死在机器授权（`OBS_INGEST_SYSTEMS` 允许列表为空 ⇒ `IngestSystemGuard` 一律 403），
主人批准只加载体系统一个键后，这一件才跑得起来。

结构（按主人 10-17 批复）：
- 投递身份 = 现在的载体系统 `mobile-bank-jiuwen-java`（`obs_system` 已登记，service.name=intent-bank-router）；
- **不带** `grf07-fixture-src`，所以拿别的 systemKey 投必须被守卫拒（第 4 条反控制就是它）；
- 每条合成数据都带 `obs.probe.marker`，没标记的投递不算夹具证据。

判据逐条独立，不按族放水：
1 拓扑投递 200 + created=true + revision=1 + contentHash 是 64 位十六进制；
2 同一定义重投 created=false、revision 不变、`graph_topology` 仍只 1 行（幂等，不靠"看起来没涨"）；
3 4 条执行记录投递后 `graph_run_binding`=1 行、`graph_run_execution`=4 行（**数全部行**，不取首行）；
4 守卫反控制：允许列表外的 systemKey 投递必须 403 `INGEST_SYSTEM_DENIED`，且不落库；
5 trace 关联：OTLP span 带 `graph.run.id` 后，详情接口 `businessRuns` 恰好 1 条、归属载体系统；
6 主判据：6 个节点里 4 个 `OBSERVED`、2 个 `UNKNOWN`，且**不出现第三种状态**；
7 反向：缺记录的 2 个节点 state 字面必须是 `UNKNOWN`（不得是 NOT_EXECUTED/未执行），
  `executions` 仍只 4 条（不得由定义补出第 5、6 条执行记录）；
8 差分控制：给同一 runId 追加第 5 条执行记录后重读，必须变成 5 OBSERVED / 1 UNKNOWN
  ⇒ 证明状态跟着执行记录走，而不是硬编码或从定义推定。

未证部分（不签收整行）：动态路径页面的 DOM 与截图要 8765 前台登录（主人做），本件只到接口与库侧。

用法::

    python -X utf8 test/observability/grf09_partial_execution_probe.py
"""
from __future__ import annotations

import json
import os
import pathlib
import re
import secrets
import sys
import time

REPO = pathlib.Path(r'D:/GitHub/mobile-ai-bank-demo')
sys.path.insert(0, str(REPO / 'test' / 'observability'))
from grf03_grf06_probe_fixtures import (  # noqa: E402
    BASE, CARRIER_SERVICE, CARRIER_SYSTEM, add, as_reader, attr,
    hex_id, machine_post, results, sql,
)
from b1_http_verification import build_opener, call, login, prime_csrf, unwrap  # noqa: E402
import jiuwen_java_carrier_reconciliation as R  # noqa: E402

MARKER = 'grf09-probe-1017'
STAMP = time.strftime('%y%m%d%H%M%S')
SUFFIX = secrets.token_hex(3)
GRAPH_ID = 'grf-probe-09-%s' % STAMP
RUN_ID = 'grf-probe-run-09-%s' % STAMP
NODE_COUNT = 6
EXECUTED = ['n1', 'n2', 'n3', 'n4']
READER = 'grf09-read-%s' % SUFFIX
# 反控制用的、**不在**允许列表里的已登记系统键（只验证"被拒且不留痕"，不指望它落库）
DENIED_SYSTEM = 'native-jiuwen'


def topo_definition():
    """6 节点定义：requireDefinition 要 nodes 唯一 id + edges 数组。正文里带 marker 与 synthetic 标记。"""
    nodes = [{'id': 'n%d' % i, 'label': 'grf09-node-%d' % i} for i in range(1, NODE_COUNT + 1)]
    edges = [{'from': 'n%d' % i, 'to': 'n%d' % (i + 1)} for i in range(1, NODE_COUNT)]
    return {'synthetic': True, 'probe': MARKER, 'graphId': GRAPH_ID, 'nodes': nodes, 'edges': edges}


def post_topology(definition):
    return machine_post('/api/v1/graph-topologies', {
        'systemKey': CARRIER_SYSTEM, 'graphId': GRAPH_ID,
        'source': 'workflow_snapshot', 'difyWorkflowVersion': 'grf09-probe-v1',
        'definition': definition})


def post_run(content_hash, executions):
    return machine_post('/api/v1/graph-runs', {
        'systemKey': CARRIER_SYSTEM, 'graphId': GRAPH_ID, 'runId': RUN_ID,
        'contentHash': content_hash, 'difyWorkflowVersion': 'grf09-probe-v1',
        'finishedAt': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
        'totalSteps': len(executions), 'executions': executions})


def row_count(table, where):
    """数**全部**行：聚合出一条 count，再用 RES= 前缀读回整数。
    上一版在这里踩过坑——把 `len(rows)` 当行数，聚合查询永远只返回 1 行，判据会空转成假绿。"""
    rows = sql("SELECT concat('RES=', count(*)) FROM %s WHERE %s" % (table, where))
    if not rows:
        return -1
    try:
        return int(rows[0])
    except ValueError:
        print('  !! %s 行数读数不是整数：%r' % (table, rows[:3]))
        return -1


def node_states(detail):
    runs = detail.get('businessRuns') or []
    if not runs:
        return None, None, None
    run = runs[0]
    nodes = run.get('nodes') or []
    return run, nodes, [(n.get('nodeId'), n.get('state')) for n in nodes]


def trace_payload(trace_hex, run_id, start_ns):
    """一条 GRAPH_RUN span + 4 条 GRAPH_NODE span，都带 graph.run.id 与探针标记。
    注意平台 json 入口只认 lowerCamelCase + 枚举编号（79 §13 实测口径）。"""
    spans = [{'traceId': trace_hex, 'spanId': trace_hex[:16], 'parentSpanId': '',
              'name': 'graph.run.grf09_probe', 'kind': 2,
              'startTimeUnixNano': str(start_ns), 'endTimeUnixNano': str(start_ns + 80_000_000),
              'status': {'code': 1},
              'attributes': [attr('session.id', 'grf09-probe-%s' % STAMP),
                             attr('obs.probe.marker', MARKER),
                             attr('ai.span.kind', 'GRAPH_RUN'),
                             attr('gen_ai.agent.name', CARRIER_SERVICE),
                             attr('graph.id', GRAPH_ID),
                             attr('graph.run.id', run_id)]}]
    for idx, node in enumerate(EXECUTED):
        spans.append({'traceId': trace_hex, 'spanId': '%016x' % (int(STAMP) + 200 + idx),
                      'parentSpanId': trace_hex[:16], 'name': 'tool.grf09_node_%s' % node, 'kind': 2,
                      'startTimeUnixNano': str(start_ns + 1_000_000 * (idx + 1)),
                      'endTimeUnixNano': str(start_ns + 20_000_000 * (idx + 1)),
                      'status': {'code': 1},
                      'attributes': [attr('session.id', 'grf09-probe-%s' % STAMP),
                                     attr('obs.probe.marker', MARKER),
                                     attr('ai.span.kind', 'GRAPH_NODE'),
                                     attr('gen_ai.agent.name', CARRIER_SERVICE),
                                     attr('graph.id', GRAPH_ID),
                                     attr('graph.run.id', run_id),
                                     attr('graph.node.id', node)]})
    return {'resourceSpans': [{
        'resource': {'attributes': [attr('service.name', CARRIER_SERVICE),
                                    attr('deployment.environment.name', 'carrier-local')]},
        'scopeSpans': [{'scope': {'name': MARKER}, 'spans': spans}]}]}


def read_business_run(opener, jar, trace_id):
    status, body = call(opener, jar, 'GET', BASE + '/api/v1/traces/' + trace_id)
    if status != 200:
        return None, status
    return unwrap(body), status


def main():
    print('STAMP=%s marker=%s 投递身份=%s（service.name=%s）graph=%s run=%s'
          % (STAMP, MARKER, CARRIER_SYSTEM, CARRIER_SERVICE, GRAPH_ID, RUN_ID))

    # ① 拓扑投递
    status, body = post_topology(topo_definition())
    payload = unwrap(body) if status == 200 else {}
    content_hash = payload.get('contentHash') or ''
    revision = payload.get('revision')
    created = payload.get('created')
    add('①拓扑投递（6 节点定义）', '200 且 created=true',
        '%s/%s' % (status, created), (body or '')[:140],
        status == 200 and created is True)
    hash_ok = bool(re.fullmatch(r'[0-9a-f]{64}', content_hash or ''))
    add('①contentHash 形状', '64 位十六进制', content_hash[:16] + '…' if content_hash else '空',
        'run 提交要靠它命中拓扑', hash_ok)
    add('①revision', 1, revision, '首个版本', revision == 1)

    # ② 幂等重投
    status2, body2 = post_topology(topo_definition())
    payload2 = unwrap(body2) if status2 == 200 else {}
    topo_rows = row_count('graph_topology', "graph_id='%s'" % GRAPH_ID)
    add('②同定义重投不建新版本', 'created=false 且 revision=1',
        '%s/%s/%s' % (status2, payload2.get('created'), payload2.get('revision')),
        '幂等键是 (systemKey, graphId, contentHash)',
        status2 == 200 and payload2.get('created') is False and payload2.get('revision') == 1)
    add('②graph_topology 行数', '1 行', '%d 行' % topo_rows,
        '数全部行，不取首行', topo_rows == 1)

    # ③ 4 条执行记录
    executions = [{'executionId': 'grf09-e%d' % (i + 1), 'nodeId': EXECUTED[i],
                   'predecessorNodeId': (EXECUTED[i - 1] if i else None), 'index': i}
                  for i in range(len(EXECUTED))]
    status3, body3 = post_run(content_hash, executions)
    add('③4 条执行记录投递', '200 accepted', '%s/%s' % (status3, unwrap(body3).get('accepted')),
        (body3 or '')[:140], status3 == 200 and unwrap(body3).get('accepted') is True)
    binding_rows = row_count('graph_run_binding', "run_id='%s'" % RUN_ID)
    exec_rows = row_count('graph_run_execution', "run_id='%s'" % RUN_ID)
    add('③graph_run_binding 行数', '1 行', '%d 行' % binding_rows, '按 run_id 精确命中本轮',
        binding_rows == 1)
    add('③graph_run_execution 行数', '4 行', '%d 行' % exec_rows, '覆盖 n1..n4，缺 n5/n6',
        exec_rows == 4)

    # ④ 守卫反控制：允许列表外的 systemKey 必须被拒且不落库
    denied_status, denied_body = machine_post('/api/v1/graph-topologies', {
        'systemKey': DENIED_SYSTEM, 'graphId': 'grf-probe-09-denied-%s' % STAMP,
        'source': 'workflow_snapshot', 'definition': topo_definition()})
    denied_code = (unwrap(denied_body) or {}).get('code')
    denied_rows = row_count('graph_topology', "graph_id='grf-probe-09-denied-%s'" % STAMP)
    add('④允许列表外 systemKey 被守卫拒绝', '403 INGEST_SYSTEM_DENIED',
        '%s/%s' % (denied_status, denied_code),
        '主人批复：只加载体系统一个键，不把 %s 加进允许列表' % DENIED_SYSTEM,
        denied_status == 403 and denied_code == 'INGEST_SYSTEM_DENIED')
    add('④被拒投递不留痕', '0 行', '%d 行' % denied_rows,
        'fail-closed 的代价必须是零写入', denied_rows == 0)

    # ⑤ trace 关联
    trace_id = hex_id('5cf9', 7)
    nano = int(time.time() * 1_000_000_000)
    t_status, t_body = machine_post('/v1/traces', trace_payload(trace_id, RUN_ID, nano))
    t_parsed = (unwrap(t_body) or {}).get('parsed')
    marked = row_count('spans', "trace_id='%s' AND attributes LIKE '%%%s%%'" % (trace_id, MARKER))
    attributed = row_count('spans', "trace_id='%s' AND system_key='%s'" % (trace_id, CARRIER_SYSTEM))
    add('⑤span 入库归属载体系统且带标记', '各 5 行',
        '归属 %s / 标记 %s（HTTP %s parsed=%s）' % (attributed, marked, t_status, t_parsed),
        '没标记的投递不算夹具证据',
        t_status == 200 and attributed == 5 and marked == 5)

    # 只读账号（口令运行时生成，不打印、不落盘）
    admin_pw = R.read_admin_password(REPO)
    if not admin_pw:
        print('RESULT BLOCKED（取不到管理员口令，读路径未跑）')
        return 2
    rot = 'Grf09!' + secrets.token_urlsafe(14)
    opener, jar = build_opener()
    status, body, used = login(opener, jar, BASE, 'jiuwen-admin', [admin_pw, admin_pw + '-Rot9!'])
    if status != 200:
        add('管理员登录', 200, status, '口令不打印', False)
        return 2
    prime_csrf(opener, jar, BASE)
    status, body = call(opener, jar, 'POST', BASE + '/api/v1/security/users',
                        {'username': READER, 'displayName': 'GRF-09 只读探针',
                         'password': rot, 'roles': ['VIEWER']})
    uid = (unwrap(body) or {}).get('id') or (unwrap(body) or {}).get('userId')
    add('建只读账号', '200/有 id', '%s/%s' % (status, bool(uid)), (body or '')[:120], bool(uid))
    if not uid:
        return 2
    prime_csrf(opener, jar, BASE)
    status, body = call(opener, jar, 'POST', BASE + '/api/v1/admin/system-scope',
                        {'userId': uid, 'systemKey': CARRIER_SYSTEM})
    add('只读账号授权 %s' % CARRIER_SYSTEM, 200, status, 'uid=%s' % uid, status == 200)
    session = as_reader(READER, rot)
    if session is None:
        return 2
    opener, jar = session

    detail, d_status = read_business_run(opener, jar, trace_id)
    add('详情读取', 200, d_status, 'trace %s' % trace_id[:12], d_status == 200 and bool(detail))
    if not detail:
        return 2
    out = REPO / 'test' / 'observability' / 'fixtures' / 'grf_probe_1017' / ('grf09-4of6-detail.json')
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(detail, ensure_ascii=False, indent=1), encoding='utf-8')
    run, nodes, pairs = node_states(detail)
    ref = (run or {}).get('definitionRef') or {}
    add('⑤businessRuns 恰好 1 条且归属载体系统', '1 条 %s' % CARRIER_SYSTEM,
        '%s 条 %s' % (len(detail.get('businessRuns') or []), (run or {}).get('systemKey')),
        '定义引用 revision=%s hash=%s…' % (ref.get('revision'), (ref.get('contentHash') or '')[:12]),
        run is not None and run.get('systemKey') == CARRIER_SYSTEM)

    observed = [p for p in (pairs or []) if p[1] == 'OBSERVED']
    unknown = [p for p in (pairs or []) if p[1] == 'UNKNOWN']
    others = [p for p in (pairs or []) if p[1] not in ('OBSERVED', 'UNKNOWN')]
    add('⑥节点总数', '%d 个' % NODE_COUNT, len(nodes or []),
        '定义里 6 个节点全部进视图', len(nodes or []) == NODE_COUNT)
    add('⑥有执行证据的节点', '4 个 OBSERVED', '%d 个：%s' % (len(observed), [p[0] for p in observed]),
        '执行记录覆盖 n1..n4', [p[0] for p in observed] == EXECUTED)
    add('⑥缺记录的节点标未知', '2 个 UNKNOWN', '%d 个：%s' % (len(unknown), [p[0] for p in unknown]),
        '主判据：缺数不伪装', [p[0] for p in unknown] == ['n5', 'n6'])
    add('⑥不出现第三种状态', '0 个', '%d 个 %s' % (len(others), others),
        '出现 NOT_EXECUTED/未执行就是由定义推定', len(others) == 0)
    add('⑦不得由定义补执行记录', 'executions 4 条',
        len((run or {}).get('executions') or []), '第 5、6 个节点没有执行记录，视图也不许造',
        len((run or {}).get('executions') or []) == 4)

    # ⑧ 差分控制：追加第 5 条执行记录后必须变 5/1
    if os.environ.get('GRF09_SKIP_MERGE_CONTROL'):
        print('跳过 ⑧ 差分控制（GRF09_SKIP_MERGE_CONTROL）⇒ 本轮 run 保持 4/6 状态，'
              '给页面腿当"6 节点、4 有证据、2 未知"的现场样本；trace=%s' % trace_id)
        print('TRACE_ID=%s' % trace_id)
        print('RESULT %s（PASS %d / FAIL %d）' % ('PASS' if all(results) else 'FAIL',
                                                  sum(results), len(results) - sum(results)))
        return 0 if all(results) else 1
    five = executions + [{'executionId': 'grf09-e5', 'nodeId': 'n5',
                          'predecessorNodeId': 'n4', 'index': 4}]
    s5, b5 = post_run(content_hash, five)
    add('⑧追加执行记录投递', '200 accepted', '%s/%s' % (s5, unwrap(b5).get('accepted')),
        '同一 runId 的合并不许整批拒收', s5 == 200 and unwrap(b5).get('accepted') is True)
    exec_rows5 = row_count('graph_run_execution', "run_id='%s'" % RUN_ID)
    detail2, d2 = read_business_run(opener, jar, trace_id)
    run2, nodes2, pairs2 = node_states(detail2 or {})
    obs2 = [p[0] for p in (pairs2 or []) if p[1] == 'OBSERVED']
    unk2 = [p[0] for p in (pairs2 or []) if p[1] == 'UNKNOWN']
    add('⑧视图跟着执行记录变', '5 OBSERVED / 1 UNKNOWN',
        '%d / %d（%s ｜ %s）' % (len(obs2), len(unk2), obs2, unk2),
        '执行行数=%s，视图节点=%d 个' % (exec_rows5, len(nodes2 or [])),
        obs2 == EXECUTED + ['n5'] and unk2 == ['n6'] and exec_rows5 == 5)

    print('\n详情报文：%s' % str(out.relative_to(REPO)).replace('\\', '/'))
    print('未证部分：动态路径页面的 DOM 与截图要 8765 前台登录（主人做）⇒ GRF-09 整行仍 NOT_RUN，'
          '本件只把"6 节点/4 执行/2 未知"的接口与库侧钉住。')
    print('RESULT %s（PASS %d / FAIL %d）' % ('PASS' if all(results) else 'FAIL',
                                              sum(results), len(results) - sum(results)))
    return 0 if all(results) else 1


if __name__ == '__main__':
    sys.exit(main())
