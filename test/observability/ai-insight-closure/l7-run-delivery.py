"""L7：本轮送达分账——只用**本 run 私有** SQLite 与**本次**后端库对账，不碰历史队列。

背景（五轮复核 §2）：上一轮把历史死信 `DEAD→ARCHIVED` 当成"已处置"来判 L7 PASS，
这是错的：
  * `ARCHIVED` 根本不在 `OutboxStatus` 状态机里（枚举 PENDING/SENDING/SENT/DEAD），
    改状态不等于送达；
  * 那条归档/回滚是**按 status 全表更新**，期间真实库又新增了 DEAD 行，全表操作会误伤；
  * 原快照缺 `payload_json/locked_by/locked_at`，不是完整行备份。

因此 L7 改成：**历史队列原样留证、本轮另账**。本脚本只回答一个问题——
"本轮银行写进 outbox 的事件，是否逐条真的落在平台库里"。

判据：
  1. 银行 SQLite 必须在 run 目录内（否则拒判，避免又读历史库）；
  2. outbox 逐行统计；`PENDING`/`SENDING` 非 0 ⇒ 未收敛；`DEAD` 逐条列证；
  3. 每条 `SENT` 必须在 `session_fact_events` 里按 `(producer, event_id)` 命中；
  4. 任何一条 SENT 未落库 ⇒ FAIL（不允许用"总数差不多"抵消）；
  5. 判完把 outbox 副本 + 后端事件清单的 sha256 写进证据，便于事后复核。

用法：
    python l7-run-delivery.py --run-dir tmp/test/h127-1031-win1 \
        --h2-jar ~/.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar
"""
import argparse
import csv
import io
import json
import os
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, '..', '..', '..'))


def rel(p):
    return os.path.relpath(p, REPO).replace('\\', '/')


def sha256(p):
    import hashlib
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for c in iter(lambda: f.read(1 << 20), b''):
            h.update(c)
    return h.hexdigest()


def inside(path, root):
    p = os.path.normcase(os.path.abspath(path))
    r = os.path.normcase(os.path.abspath(root))
    return p == r or p.startswith(r + os.sep)


def copy_sqlite(src, dst):
    """在线复制：源库可能被银行进程以 WAL 持有，用 backup API 取一致快照。"""
    s = sqlite3.connect('file:%s?mode=ro' % src.replace('\\', '/'), uri=True, timeout=10)
    d = sqlite3.connect(dst)
    try:
        s.backup(d)
    finally:
        d.close()
        s.close()


def backend_events(h2_jar, db_file, out_csv):
    url = ('jdbc:h2:file:%s;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
           % db_file.replace('\\', '/'))
    sql = ("CALL CSVWRITE('%s', 'SELECT producer, event_id FROM session_fact_events')"
           % out_csv.replace('\\', '/'))
    p = subprocess.run(['java', '-cp', h2_jar, 'org.h2.tools.Shell',
                        '-url', url, '-user', 'sa', '-password', '', '-sql', sql],
                       capture_output=True, text=True, timeout=180)
    if p.returncode != 0 or not os.path.isfile(out_csv):
        return None, (p.stdout or '')[-400:] + (p.stderr or '')[-400:]
    rows = set()
    with io.open(out_csv, encoding='utf-8', errors='replace', newline='') as fh:
        for r in csv.reader(fh):
            if len(r) >= 2 and r[0] and r[1]:
                rows.add((r[0], r[1]))
    return rows, None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--run-dir', required=True)
    ap.add_argument('--h2-jar', required=True)
    ap.add_argument('--out', default=None)
    ap.add_argument('--limit-list', type=int, default=50)
    a = ap.parse_args()

    run_dir = os.path.abspath(a.run_dir)
    ev_dir = os.path.join(run_dir, 'evidence')
    os.makedirs(ev_dir, exist_ok=True)
    out_path = a.out or os.path.join(ev_dir, 'l7-run-delivery.json')
    manifest = json.load(open(os.path.join(run_dir, 'run-manifest.json'), encoding='utf-8'))
    sqlite_path = os.path.join(REPO, manifest['bank']['sqlite'])
    db_name = manifest['backend']['dbName']
    db_file = os.path.join(REPO, manifest['backend']['dbDir'], db_name)

    problems = []
    result = {'runId': manifest.get('runId'), 'judgedAt': time.strftime('%Y-%m-%dT%H:%M:%S%z'),
              'bankSqlite': rel(sqlite_path), 'backendDb': rel(db_file),
              'historyUntouched': True}

    if not os.path.isfile(sqlite_path):
        problems.append('bank-sqlite-missing:%s' % rel(sqlite_path))
    elif not inside(sqlite_path, run_dir):
        problems.append('bank-sqlite-not-in-run-dir')
    if not os.path.isfile(db_file) and not os.path.isfile(db_file + '.mv.db'):
        problems.append('backend-db-missing:%s' % rel(db_file))
    if problems:
        result.update(verdict='FAIL', problems=problems)
        io.open(out_path, 'w', encoding='utf-8', newline='\n').write(
            json.dumps(result, ensure_ascii=False, indent=2) + '\n')
        print(json.dumps(result, ensure_ascii=False))
        return 3

    snap = os.path.join(ev_dir, 'l7-outbox-snapshot.db')
    copy_sqlite(sqlite_path, snap)
    result['outboxSnapshot'] = {'path': rel(snap), 'sha256': sha256(snap)}

    conn = sqlite3.connect(snap)
    conn.row_factory = sqlite3.Row
    rows = [dict(r) for r in conn.execute('select * from session_outbox order by id')]
    conn.close()
    result['outboxTotal'] = len(rows)
    result['columns'] = sorted(rows[0].keys()) if rows else []

    by_status = {}
    for r in rows:
        by_status[r['status']] = by_status.get(r['status'], 0) + 1
    result['byStatus'] = by_status

    events, err = backend_events(a.h2_jar, db_file, os.path.join(ev_dir, 'l7-backend-events.csv'))
    if err is not None:
        result.update(verdict='FAIL', problems=['backend-event-query-failed:%s' % err])
        io.open(out_path, 'w', encoding='utf-8', newline='\n').write(
            json.dumps(result, ensure_ascii=False, indent=2) + '\n')
        print(json.dumps(result, ensure_ascii=False))
        return 3
    result['backendEventCount'] = len(events)
    result['backendEventCsv'] = {'path': rel(os.path.join(ev_dir, 'l7-backend-events.csv')),
                                 'sha256': sha256(os.path.join(ev_dir, 'l7-backend-events.csv'))}

    sent = [r for r in rows if r['status'] == 'SENT']
    missing = [{'id': r['id'], 'producer': r['producer'], 'eventId': r['event_id'],
                'sessionId': r['session_id'], 'sequenceNo': r['sequence_no']}
               for r in sent if (r['producer'], r['event_id']) not in events]
    dead = [{'id': r['id'], 'producer': r['producer'], 'eventId': r['event_id'],
             'attemptCount': r.get('attempt_count'), 'lastErrorCode': r.get('last_error_code')}
            for r in rows if r['status'] == 'DEAD']
    unsettled = [{'id': r['id'], 'status': r['status'], 'eventId': r['event_id']}
                 for r in rows if r['status'] in ('PENDING', 'SENDING')]

    result['delivery'] = {'sentTotal': len(sent), 'persisted': len(sent) - len(missing),
                          'missing': len(missing)}
    result['missingSample'] = missing[:a.limit_list]
    result['deadRows'] = dead[:a.limit_list]
    result['unsettledRows'] = unsettled[:a.limit_list]

    if missing:
        problems.append('sent-but-not-persisted:%d' % len(missing))
    if dead:
        problems.append('dead-rows:%d' % len(dead))
    if unsettled:
        problems.append('unsettled:%d' % len(unsettled))
    if len(sent) == 0:
        # 真空不等于通过：本轮没有事件，就证明不了送达链路
        problems.append('no-sent-event-this-run')

    result['verdict'] = 'PASS' if not problems else 'FAIL'
    result['problems'] = problems
    result['note'] = ('历史队列未查询、未改动；本判定只覆盖本 run 目录内的 SQLite 与本 run 的后端库。')
    io.open(out_path, 'w', encoding='utf-8', newline='\n').write(
        json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({'verdict': result['verdict'], 'runId': result['runId'],
                      'outboxTotal': result['outboxTotal'], 'byStatus': result['byStatus'],
                      'delivery': result['delivery'], 'problems': result['problems'],
                      'out': rel(out_path)}, ensure_ascii=False, indent=1))
    return 0 if not problems else 1


if __name__ == '__main__':
    sys.exit(main())
