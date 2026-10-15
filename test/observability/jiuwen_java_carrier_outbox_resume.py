#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""矩阵第 12 行（SCT-12）崩溃重启续投：核对**本地 outbox** 与**平台会话事实**两边是否对得上。

机制（读 `SessionEventOutbox.java` 实测，不猜）：SQLite 表 `session_event_outbox`
（`event_id` 主键、`UNIQUE(session_id, sequence_no)`、状态 PENDING / IN_FLIGHT / SENT、
`attempt`、`lease_until`、`last_error`），启动时把 `IN_FLIGHT` 且租约过期的行放回 `PENDING` ——
这就是"崩溃没丢、重启续投"的落点。投递成功才 `SENT`，失败退避重试。

跑法（配合 runner 的 `-OutboxDir` 复用同一份库、`-BackendPort` 指向死端口制造"未 ACK"）：
    # ① 死端口起入口，打几轮（事件全留在这份库里）
    pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 \
        -Only intent-bank-router -Keep -BackendPort 18999 -OutboxDir tmp/test/jiuwen-outbox-sct12
    python -X utf8 test/observability/jiuwen_java_carrier_outbox_resume.py --session <sid> --expect-turns 3
    # ② 停进程（模拟崩溃），再用同一份库 + 真端口起回，然后复核
    python -X utf8 test/observability/jiuwen_java_carrier_outbox_resume.py \\
        --session <sid> --expect-turns 3 --expect-sent

只读，不改任何数据。退出码 0 = 观察完成（**不等于签收**）；2 = 前置不足（库或会话找不到）。
"""

from __future__ import annotations

import argparse
import json
import pathlib
import sqlite3
import sys
import urllib.parse

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import jiuwen_java_carrier_reconciliation as R          # noqa: E402

STATUSES = ('PENDING', 'IN_FLIGHT', 'SENT', 'FAILED')


def outbox_rows(db_path, session_id):
    """读 outbox。进程还活着也能读（WAL），但只做 SELECT，绝不写。"""
    con = sqlite3.connect('file:%s?mode=ro' % db_path.replace('\\', '/'), uri=True)
    try:
        cur = con.execute(
            'SELECT event_id, sequence_no, status, attempt, COALESCE(last_error, "") '
            'FROM session_event_outbox WHERE session_id = ? ORDER BY sequence_no', (session_id,))
        return [{'eventId': r[0], 'seq': r[1], 'status': r[2], 'attempt': r[3], 'lastError': r[4]}
                for r in cur.fetchall()]
    finally:
        con.close()


def platform_facts(base, session_id, system_key, producer):
    """按复合身份读平台会话事实：轮数、每条 turn 的序号与 traceId。"""
    import os
    opener, jar = R.build_opener()
    R.call(opener, jar, 'GET', base + '/api/v1/auth/csrf')
    pw = os.environ.get('OBS_ADMIN_PASSWORD') or R.read_admin_password(pathlib.Path('.').resolve())
    st, _ = R.call(opener, jar, 'POST', base + '/api/v1/auth/login',
                   {'username': os.environ.get('OBS_ADMIN_USERNAME', 'jiuwen-admin'),
                    'password': pw}, form=True)
    if st != 200:
        return {'http': st, 'turnCount': None, 'turns': []}
    q = '?systemKey=%s&producer=%s' % (urllib.parse.quote(system_key), urllib.parse.quote(producer))
    st, raw = R.call(opener, jar, 'GET', base + '/api/v1/sessions/' + urllib.parse.quote(session_id) + q)
    d = R.unwrap(raw)
    turns = [{'turnNumber': t.get('turnNumber'), 'traceId': t.get('traceId'),
              'outcome': t.get('outcome'), 'eventIds': t.get('eventIds')}
             for t in (d.get('turns') or [])]
    return {'http': st, 'turnCount': d.get('turnCount'), 'status': d.get('status'), 'turns': turns}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--db', default='tmp/test/jiuwen-outbox-sct12/intent-bank-router.db')
    ap.add_argument('--session', required=True)
    ap.add_argument('--expect-turns', type=int, required=True)
    ap.add_argument('--base', default='http://127.0.0.1:9090')
    ap.add_argument('--system', default='mobile-bank-jiuwen-java')
    ap.add_argument('--producer', default='mobile-bank-jiuwen-java-e2e')
    ap.add_argument('--expect-sent', action='store_true', help='续投之后要求 outbox 全 SENT')
    ap.add_argument('--json-out', default='')
    args = ap.parse_args()

    db = pathlib.Path(args.db)
    if not db.exists():
        print('前置不足：找不到 outbox 库 %s' % db)
        return 2
    rows = outbox_rows(str(db), args.session)
    facts = platform_facts(args.base, args.session, args.system, args.producer)

    seqs = [r['seq'] for r in rows]
    status_mix = {s: sum(1 for r in rows if r['status'] == s) for s in STATUSES
                  if any(r['status'] == s for r in rows)}
    verdict = {
        'session': args.session, 'outbox_rows': len(rows), 'outbox_status_mix': status_mix,
        'outbox_seq': seqs,
        'seq 连续无洞': seqs == list(range(1, len(rows) + 1)),
        'event_id 无重复': len({r['eventId'] for r in rows}) == len(rows),
        '平台 HTTP': facts['http'], '平台 turnCount': facts['turnCount'],
        '平台轮次数': len(facts['turns']),
        '轮数等于输入次数': facts['turnCount'] == args.expect_turns,
        '平台没有重复轮': len({t['turnNumber'] for t in facts['turns']}) == len(facts['turns']),
        '每条 turn 都有 traceId': all(t['traceId'] for t in facts['turns']),
        'outbox 行数与平台轮数一致': len(rows) == (facts['turnCount'] or -1),
    }
    if args.expect_sent:
        verdict['续投完成（全 SENT）'] = status_mix.get('SENT', 0) == len(rows) and len(rows) > 0
        verdict['仍在重试的行'] = [r for r in rows if r['status'] != 'SENT'][:3]
    verdict['样例 outbox 行'] = rows[:4]
    verdict['平台 turns'] = facts['turns'][:6]

    if args.json_out:
        pathlib.Path(args.json_out).parent.mkdir(parents=True, exist_ok=True)
        json.dump(verdict, open(args.json_out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(json.dumps(verdict, ensure_ascii=False, indent=1)[:2400])
    return 0


if __name__ == '__main__':
    sys.exit(main())
