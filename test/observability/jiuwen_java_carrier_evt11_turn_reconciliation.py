#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""EVT-11（P0）三处对账：同一次批量的**回放轮数**、**会话事实行数**、**由 span 派生的轮数**必须各算各的且互不抄袭。

为什么单独做一个工具：这三处数字分属两条通道（会话事件通道 / trace-span 通道），
用页面看一眼就签会漏掉"两通道互抄"这种假一致。判据原文是"回放轮数等于会话事实行数"，
差分那半是"由 span 派生的数字不得被写回会话事实"。

通道与取数口径（全部只读）：
* 回放轮数：`GET /api/v1/sessions/{sid}?systemKey=&producer=` 的 `turnCount` 与 `turns` 长度（复合身份，裸 id 会 409）。
* 会话事实行数：`session_fact_events` 的行数（平台没有事件级读路径，只能按只读 SQL 数，
  与 `scripts/observability/restart-jiuwen-manual-stack.ps1:197` 用的是同一条 `org.h2.tools.Shell` 只读通道）。
* 由 span 派生的轮数：该会话所有 span 属性里 `cascade.turn_index` 的**不同取值个数**
  （写这个属性的是 `TurnIndexSpanProcessor:64`，只写在 chain 根上，所以它是"span 通道自己算出来的轮数"）。

跑法（载体与网关在跑；口令与 token 都从 gitignore 的文件读，不打印）：
    python -X utf8 test/observability/jiuwen_java_carrier_evt11_turn_reconciliation.py \
        --turns 30 --session evt11-<日期> --json-out tmp/test/jiuwen-matrix/evt11.json
只想重读不再打轮次：加 `--skip-turns`。

退出码：0 = 观察完成（**不等于签收**，判据要人看 verdicts）；2 = 前置不足（网关不通、H2 jar 找不到）。
"""

from __future__ import annotations

import argparse
import collections
import glob
import json
import os
import pathlib
import subprocess
import sys
import time
import urllib.parse

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import jiuwen_java_carrier_reconciliation as R          # noqa: E402
import jiuwen_java_carrier_matrix_scenarios as M        # noqa: E402

REPO = pathlib.Path(__file__).resolve().parents[2]


def h2_scalar(sql, jdbc_path):
    """用 org.h2.tools.Shell 只读数一个值。返回 (首行数据, 错误摘要)。

    H2 Shell 的**实测**输出形状是：表头一行、数据若干行、最后一行 `(N row, X ms)` ——
    **没有** `---` 分隔行（第一版按 `---` 切因此一条都没读到，只读到 None）。
    所以这里：首个非空行当表头丢掉，之后到 `(` 之前的行才是数据。
    """
    jars = sorted(glob.glob(str(pathlib.Path(os.environ.get('USERPROFILE', '~')) /
                               '.m2/repository/com/h2database/h2/*/h2-*.jar')))
    if not jars:
        return None, '本地 m2 没有 h2 jar'
    jar = jars[-1].replace('\\', '/')
    url = 'jdbc:h2:file:%s;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE' % jdbc_path
    proc = subprocess.run(['java', '-cp', jar, 'org.h2.tools.Shell', '-url', url,
                           '-user', 'sa', '-sql', sql],
                          capture_output=True, text=True, timeout=240)
    if proc.returncode != 0:
        return None, (proc.stdout + proc.stderr)[-200:]
    rows, seen_header = [], False
    for line in proc.stdout.splitlines():
        s = line.strip()
        if not s:
            continue
        if s.startswith('('):
            break
        if not seen_header:
            seen_header = True          # 表头那一行（如 COUNT(*)）丢掉
            continue
        rows.append(s)
    return (rows[0] if rows else None), ('' if rows else '查询没有返回数据行')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--gateway', default='http://127.0.0.1:18302/api/bank/chat')
    ap.add_argument('--base', default='http://127.0.0.1:9090')
    ap.add_argument('--session', required=True)
    ap.add_argument('--turns', type=int, default=30)
    ap.add_argument('--system', default='mobile-bank-jiuwen-java')
    ap.add_argument('--producer', default='mobile-bank-jiuwen-java-e2e')
    ap.add_argument('--h2-db', default='observability/backend/data/observability')
    ap.add_argument('--settle-sec', type=int, default=45)
    ap.add_argument('--skip-turns', action='store_true')
    ap.add_argument('--json-out', default='')
    args = ap.parse_args()

    out = {'session': args.session, 'inputs': args.turns}

    # 1) 打轮次：每轮要求恰一条终结事件，否则这批数据本身就不干净，后面的对账没有意义
    if not args.skip_turns:
        rounds = []
        for i in range(args.turns):
            events, at = M.post_turn(args.gateway, args.session, '查我的余额（EVT-11 第%d轮）' % (i + 1))
            term = [e.get('type') for e in events if e.get('type') in M.TERMINAL]
            rounds.append({'轮': i + 1, '终结': term, '秒': round(at, 2)})
            if (i + 1) % 10 == 0:
                print('  已打 %d/%d 轮' % (i + 1, args.turns))
        out['每轮终结事件'] = rounds
        out['每轮恰一条终态'] = all(len(r['终结']) == 1 for r in rounds)
        out['终结事件总数'] = sum(len(r['终结']) for r in rounds)
        time.sleep(args.settle_sec)

    opener, jar = R.build_opener()
    R.call(opener, jar, 'GET', args.base + '/api/v1/auth/csrf')
    pw = os.environ.get('OBS_ADMIN_PASSWORD') or R.read_admin_password(REPO)
    st, _ = R.call(opener, jar, 'POST', args.base + '/api/v1/auth/login',
                   {'username': os.environ.get('OBS_ADMIN_USERNAME', 'jiuwen-admin'), 'password': pw}, form=True)
    if st != 200:
        print('前置不足：平台登录失败 HTTP %s' % st)
        return 2

    # 2) 回放轮数（复合身份读，裸 id 会 409）
    q = '?systemKey=%s&producer=%s' % (urllib.parse.quote(args.system), urllib.parse.quote(args.producer))
    st, raw = R.call(opener, jar, 'GET', args.base + '/api/v1/sessions/' +
                     urllib.parse.quote(args.session) + q)
    detail = R.unwrap(raw)
    turns = detail.get('turns') or []
    out['回放'] = {'http': st, 'turnCount': detail.get('turnCount'), 'turns行数': len(turns),
                  'outcome分布': dict(collections.Counter(t.get('outcome') or t.get('status') for t in turns))}

    # 3) span 通道：本会话 trace 的 span 里 cascade.turn_index 的不同取值
    frm = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime(time.time() - 6 * 3600))
    tq = '?page=0&size=200&sessionId=%s&from=%s' % (urllib.parse.quote(args.session), frm)
    st, raw = R.call(opener, jar, 'GET', args.base + '/api/v1/traces' + tq)
    trace_rows = [r for r in (R.unwrap(raw).get('content') or [])
                  if r.get('sessionId') == args.session]
    turn_indexes, span_count, status_mix = set(), 0, collections.Counter()
    chain_roots, spans_per_trace = 0, collections.Counter()
    for tr in trace_rows[:40]:
        st2, raw2 = R.call(opener, jar, 'GET', args.base + '/api/v1/traces/' + tr['traceId'])
        for s in R.flatten_spans(R.unwrap(raw2)):
            if not isinstance(s, dict):
                continue
            span_count += 1
            spans_per_trace[tr['traceId']] += 1
            attrs = s.get('attributes') or {}
            status_mix[str(s.get('statusCode') or 'NONE')] += 1
            name = str(s.get('operationName') or '')
            if name.startswith('chain.'):
                chain_roots += 1
            idx = attrs.get('cascade.turn_index')
            if idx is not None:
                turn_indexes.add(str(idx))
    # 由 span 派生的轮数：`cascade.turn_index`（`TurnIndexSpanProcessor:64` 写在 chain 根上）**实测根本没到平台**，
    # 所以这一路只能退而数 chain 根 span 的条数。两者都写进结果，别只报一个看起来像结论的数。
    out['span通道'] = {'trace行数': len(trace_rows), 'span数(前40条trace展平)': span_count,
                       'cascade.turn_index不同取值': len(turn_indexes),
                       'chain根span数': chain_roots,
                       'span_status_mix': dict(status_mix),
                       '每条trace的span数': {k[:12]: v for k, v in spans_per_trace.items()}}

    # 4) 会话事实行数（只读 SQL：平台没有事件级读路径）。按**复合身份**数，不能只按 session_id ——
    #    第 10 行那种"两个系统同名 session_id"会被混着数进来（实测 row10 按裸 id 数是 3 行，
    #    其中 1 行属 mbank-demo）。
    sql = ("SELECT COUNT(*) FROM session_fact_events WHERE session_id='%s' AND producer='%s'"
           % (args.session, args.producer))
    jdbc_path = str(REPO / args.h2_db).replace('\\', '/')
    facts, err = h2_scalar(sql, jdbc_path)
    out['会话事实行数'] = facts
    out['会话事实行数口径'] = '按 (session_id, producer) 数，事件级'
    if err:
        out['会话事实行数读取错误'] = err
    distinct_turns, _ = h2_scalar(
        "SELECT COUNT(DISTINCT turn_id) FROM session_fact_events WHERE session_id='%s' AND producer='%s'"
        % (args.session, args.producer), jdbc_path)
    out['会话事实里不同turn_id数'] = distinct_turns

    # 5) 判定
    n_inputs = args.turns
    facts_n = int(facts) if (facts or '').isdigit() else None
    turn_n = detail.get('turnCount')
    span_turns = out['span通道']['cascade.turn_index不同取值']
    out['checks'] = {
        '回放轮数等于会话事实行数': (turn_n == facts_n),
        '回放轮数等于用户输入次数': (turn_n == n_inputs),
        '会话事实行数等于用户输入次数（事件级不翻倍）': (facts_n == n_inputs),
        '每轮恰一条终态（网关侧）': out.get('每轮恰一条终态', '本轮未重打'),
        'trace 行逐行带 systemKey': all(r.get('systemKey') for r in trace_rows),
    }
    out['差分那半怎么读'] = (
        '判据"由 span 派生的数字不得被写回会话事实"要的是**通道之间不互抄**，不是数字相等：'
        '本轮能给出的是三处数字的对照（回放轮数 %s / 会话事实行数 %s / span 通道 cascade.turn_index 不同取值 %s）。'
        '是否互抄必须有代码级证据（会话事实只由事件通道物化），本轮不下"互抄=0"的结论。'
        % (turn_n, facts_n, span_turns))
    out['判据读法'] = ('"回放轮数 = 会话事实行数"要求事实行数等于轮数；一个输入落多条事实，'
                       '即便轮数对得上，这一条也按不成立处理（事件级统计会被做成假数）')

    if args.json_out:
        p = pathlib.Path(args.json_out)
        p.parent.mkdir(parents=True, exist_ok=True)
        json.dump(out, open(p, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(json.dumps({k: out[k] for k in
                      ('session', 'inputs', '每轮恰一条终态', '终结事件总数', '回放', 'span通道',
                       '会话事实行数', 'checks') if k in out}, ensure_ascii=False, indent=1)[:2600])
    return 0


if __name__ == '__main__':
    sys.exit(main())
