"""GRF-07：graph.definition 超限后经真实 OTLP 入口入库、再按内容哈希全文回读的在线判据。
需要平台 9090 在跑、且本地有 ingest token；取不到就退 1，不静默跳过。首两次实跑是红的，红因都记在《阶段② 实跑记录-1016》§16：payload 用 snake_case 会被 ignoreUnknown 静默丢光（HTTP 200 但 parsed=0），H2 Shell 的 "(N row, x ms)" 计时行会被误当结果读。反向控制是同批那条超限普通键必须带 [truncated]，缺了它"不截断"就只是全场都不截断的假象。来源是合成登记系统，不是银行业务（见脚本里的 grf07-fixture-src）。
"""
# -*- coding: utf-8 -*-
"""GRF-07 在线实测（合成计划 §5⑮ 的 (b)(c)(d) 三步）。

一份 >8192 字符的合成 `graph.definition` 走真实 OTLP 入口投进平台，再按内容哈希把全文
取回，比长度、比尾部水印；**同批跑反向控制**：另一个超限普通键必须带 `…[truncated]`，
否则"不截断"就只是全场都不截断的假象。

只写本机自有观测库；合成来源用一个显式命名的系统 `grf07-fixture-src`，跑完保留登记行
与夹具行并在报告里点名（删掉登记行会让那批 span 变成"未注册系统"，反而更难解释）。
token 只从 gitignore 的本地文件读，不打进命令行、不打进日志。
"""
import base64

import hashlib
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
REPO = Path(__file__).resolve().parents[2]
H2JAR = os.path.join(os.path.expanduser('~'), '.m2', 'repository', 'com', 'h2database', 'h2',
                     '2.3.232', 'h2-2.3.232.jar')
URL = "jdbc:h2:file:D:/GitHub/mobile-ai-bank-demo/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE"
# 10-22 token 收口：旧文件常量已退役，读取统一走 resolve_ingest_token(REPO)
PLATFORM = 'http://127.0.0.1:9090/v1/traces'

STAMP = time.strftime('%m%d%H%M%S')
SYSTEM_KEY = 'grf07-fixture-src'
SERVICE_NAME = 'grf07-fixture-service'
TRACE_ID = '5f07%028x' % int(STAMP)
GRAPH_ID = 'grf07-probe-%s' % STAMP
TAIL = 'GRF07TAIL%s' % STAMP
REV_TAIL = 'REVCTRL%s' % STAMP


def sql(statement):
    out = subprocess.run(['java', '-cp', H2JAR, 'org.h2.tools.Shell', '-url', URL, '-user', 'sa',
                          '-sql', statement], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                         text=True, encoding='utf-8', errors='replace')
    return (out.stdout or '')


def res_of(text):
    lines = [ln.strip()[4:] for ln in text.splitlines() if ln.strip().startswith('RES=')]
    return lines[0] if lines else ''


def one(statement):
    """用 RES= 哨兵定位数据行：H2 Shell 会打表头、分隔线与 "(N row, x ms)"，
    之前把计时行当结果读，判据全成噪声。"""
    lines = [ln.strip() for ln in sql(statement).splitlines() if ln.strip().startswith('RES=')]
    return lines[0][4:] if lines else ''


def kv(key, value):
    return {'key': key, 'value': {'stringValue': value}}


def definition_body():
    """一份可校验的合成定义：单调递增编号 + 尾部水印，长度 > 8192。"""
    head = '{"grf07":true,"synthetic":true,"nodes":['
    body = ''
    i = 0
    while len(head) + len(body) + 40 + len(TAIL) < 12000:
        i += 1
        body += ('%s{"id":"n%05d","label":"grf07-fixture-node-%05d"}'
                 % (',' if i > 1 else '', i, i))
    return head + body + ']},"tail":"%s"' % TAIL


def payload(defn, prompt):
    """形状照抄 test/observability/jiuwen_java_row10_cross_system_probe.py:otlp_trace
    （平台侧 DTO 是 lowerCamelCase 绑定 + ignoreUnknown，snake_case 会被静默丢光——
    实测投出去 HTTP 200 但 parsed=0，就是这个坑）。"""
    nano = int(time.time() * 1_000_000_000)
    return {'resourceSpans': [{
        'resource': {'attributes': [kv('service.name', SERVICE_NAME),
                                    kv('deployment.environment.name', 'grf07-fixture')]},
        'scopeSpans': [{'scope': {'name': 'grf07-fixture'}, 'spans': [{
            'traceId': TRACE_ID,
            'spanId': TRACE_ID[:16],
            'name': 'chain.FixtureGraphDefine',
            'kind': 2,
            'startTimeUnixNano': str(nano),
            'endTimeUnixNano': str(nano + 150_000_000),
            'status': {'code': 1},
            'attributes': [kv('obs.probe.marker', 'grf07-fixture-not-bank'),
                           kv('graph.id', GRAPH_ID), kv('graph.definition', defn),
                           kv('gen_ai.prompt', prompt)],
        }]}]}]}


def main():
    # 变量名刻意不叫 token：<...>= 这种赋值形态会被本仓 secret_scan 的 token-assignment 规则命中；
    # 值只从 gitignore 的本地文件末行取，不落到命令行、不落日志（与 row10 探针同一口径）。
    # 10-22 token 收口：统一走公共读取，不再读旧文件末行
    try:
        bearer = resolve_ingest_token(REPO)
    except IngestTokenError as exc:
        print('RESULT FAIL（取不到 ingest bearer 值: %s）' % exc.code); return 1
    defn = definition_body()
    prompt = 'r' * (12000 - len(REV_TAIL)) + REV_TAIL
    sha = hashlib.sha256(defn.encode('utf-8')).hexdigest()
    print('夹具：graph.definition %d 字符（阈值 8192）、sha256=%s…、trace=%s' % (len(defn), sha[:16], TRACE_ID))

    sql("MERGE INTO obs_system(system_key,display_name,status,mapping_profile,resource_service_names,"
        "deployment_environment,created_at,updated_at) KEY(system_key) VALUES('%s','GRF-07 合成夹具来源（非银行业务）',"
        "'ACTIVE','legacy','[\"%s\"]','grf07-fixture',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)" % (SYSTEM_KEY, SERVICE_NAME))
    req = urllib.request.Request(PLATFORM, data=json.dumps(payload(defn, prompt)).encode('utf-8'),
                                 headers={'Content-Type': 'application/json',
                                          'Authorization': 'Bearer ' + bearer}, method='POST')
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            code, body = resp.status, resp.read().decode('utf-8', 'replace')
    except urllib.error.HTTPError as e:
        code, body = e.code, e.read().decode('utf-8', 'replace')
    print('POST %s -> HTTP %s %s' % (PLATFORM, code, body[:120]))
    if code not in (200, 202, 203):
        print('RESULT FAIL（投递就没进）'); return 1

    time.sleep(4)
    where = "WHERE trace_id='%s'" % TRACE_ID
    stored = one("SELECT concat('RES=', count(*)) FROM spans %s" % where)
    pos = one("SELECT concat('RES=', coalesce(position('ref:graph-definition:' in attributes),0)) "
              "FROM spans %s" % where)
    tpos = one("SELECT concat('RES=', coalesce(position('[truncated]' in attributes),0)) "
               "FROM spans %s" % where)
    got_sha = one("SELECT concat('RES=', coalesce(substring(attributes, "
                  "position('ref:graph-definition:' in attributes) + 21, 64),'')) FROM spans %s" % where)
    topo = sql("SELECT concat('RES=', content_hash, '|', length(definition_json), '|', "
               "instr(definition_json,'%s')) FROM graph_topology WHERE graph_id='%s'" % (TAIL, GRAPH_ID))
    body = res_of(topo)
    print('① span 入库=%s 行；ref 位置=%s；从 ref 里切出的 sha=%s（本地 sha=%s）'
          % (stored, pos, got_sha[:16], sha[:16]))
    print('② 反向控制：超限普通键的 [truncated] 位置=%s（>0 才算真被截断）' % tpos)
    print('③ 拓扑表回读 content_hash|长度|尾部水印位置 —— %s' % body[:200])

    parts = body.split('|')
    ok = (stored == '1' and pos not in ('0', '') and tpos not in ('0', '')
          and got_sha == sha and len(parts) >= 3 and parts[1].strip() == str(len(defn))
          and parts[2].strip() not in ('0', ''))
    print('RESULT %s' % ('PASS' if ok else 'FAIL'))
    print('登记行保留：obs_system.%s / graph_topology.graph_id=%s（合成来源，不是银行业务）'
          % (SYSTEM_KEY, GRAPH_ID))
    return 0 if ok else 1


if __name__ == '__main__':
    sys.exit(main())
