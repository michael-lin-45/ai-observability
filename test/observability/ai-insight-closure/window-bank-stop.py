#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L6：银行侧 SDK 正常关闭 / flush 与尾批——**禁止"先杀再等"**。

判据（缺一不可，任一不成立即 FAIL，不做"默认通过"）：
  1. `POST /actuator/shutdown` 返回 200 —— 优雅停是被产品接受的，不是外部强杀；
  2. 进程在限时内自行退出（poll 到 pid 消失），期间没有 /F 强杀；
  3. 退出后 collector `otelcol_exporter_queue_size == 0`，且 `sent_spans` 相比
     "最后一轮业务之后、停机之前"的基线**有增量** —— 这就是关闭前冲出去的尾批；
  4. 本 run 的 `session_outbox` 里没有 PENDING/SENDING/DEAD —— 尾批里的会话事件也已送达。

历史教训：1031 在 win1 上先占用了 19090 做 Java 测试，银行仍向该端口投递，
被测试夹具的后端判 401，产生 25 条 DEAD。那次污染是**测试编排**造成的，
所以这里把 outbox 判据限定在**本 run 私有库**上，并显式打印每状态计数。

用法：
  python window-bank-stop.py --run-dir tmp/test/h127-1031-win2 \
      --telemetry http://127.0.0.1:18887/metrics --out <evidence>/l6-stop.json
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import sqlite3
import sys
import time
import urllib.error
import urllib.request

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', '..'))
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
SCHEMA = 'cp-layer-evidence/1'


def rel(p):
    return os.path.relpath(p, REPO).replace('\\', '/')


def now_iso():
    return dt.datetime.now().astimezone().isoformat(timespec='seconds')


def scrape(url):
    try:
        with OPENER.open(urllib.request.Request(url), timeout=20) as resp:
            return resp.status, resp.read(4_000_000).decode('utf-8', 'replace')
    except urllib.error.HTTPError as exc:
        return exc.code, ''
    except Exception as exc:  # noqa: BLE001
        return None, str(exc)


def pick(text, needles):
    found = {}
    for line in (text or '').splitlines():
        if not line or line.startswith('#'):
            continue
        for needle in needles:
            if line.startswith(needle):
                try:
                    found[needle] = float(line.rsplit(' ', 1)[-1])
                except ValueError:
                    found[needle] = None
                break
    return found


def windows_pid_alive(pid):
    """只用 tasklist 判定存活。

    严禁用 `os.kill(pid, 0)` 探测：在 Windows 上 os.kill 对非 CTRL_* 信号会走
    TerminateProcess —— 这个"探测"本身就会把被测进程杀掉，取证当场失真。
    tasklist 失败时**返回 True（当作可能还活着）**，宁可让判据失败也不误杀。
    """
    import subprocess
    if not pid:
        return False
    try:
        out = subprocess.run(['tasklist', '/FI', 'PID eq %d' % pid, '/NH'],
                             capture_output=True, text=True, timeout=20).stdout
    except Exception:  # noqa: BLE001
        return True
    return str(pid) in out and 'No tasks' not in out


def outbox_counts(db_path, workdir):
    """取一致快照后统计（银行进程退出前后都可用；WAL 由 backup API 处理）。"""
    if not os.path.isfile(db_path):
        return None, 'sqlite-missing'
    snap = os.path.join(workdir, 'outbox-snapshot-l6.db')
    try:
        src = sqlite3.connect('file:%s?mode=ro' % db_path.replace('\\', '/'), uri=True, timeout=10)
        dst = sqlite3.connect(snap)
        try:
            src.backup(dst)
        finally:
            dst.close()
            src.close()
        conn = sqlite3.connect(snap)
        try:
            rows = dict(conn.execute('SELECT status, COUNT(*) FROM session_outbox GROUP BY status'))
            total = conn.execute('SELECT COUNT(*) FROM session_outbox').fetchone()[0]
        finally:
            conn.close()
        return {'total': total, 'byStatus': rows}, None
    except Exception as exc:  # noqa: BLE001
        return None, '%s: %s' % (type(exc).__name__, exc)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--run-dir', required=True)
    ap.add_argument('--port', type=int, default=8080)
    ap.add_argument('--telemetry', default='http://127.0.0.1:18887/metrics')
    ap.add_argument('--wait-seconds', type=float, default=150.0)
    ap.add_argument('--out', default=None)
    a = ap.parse_args()

    run_dir = os.path.abspath(a.run_dir)
    ev_dir = os.path.join(run_dir, 'evidence')
    os.makedirs(ev_dir, exist_ok=True)
    out_path = a.out or os.path.join(ev_dir, 'l6-stop.json')
    plan_path = os.path.join(run_dir, 'bank', 'launch-plan.json')
    db_path = os.path.join(run_dir, 'bank', 'memory.db')
    log_path = os.path.join(run_dir, 'bank', 'bank-app.log')

    ev = {'schemaVersion': SCHEMA, 'layer': 'L6', 'runId': os.path.basename(run_dir),
          'takenAt': now_iso(), 'checks': {}, 'missingEvidence': []}

    if not os.path.isfile(plan_path):
        ev['verdict'] = 'BLOCKED'
        ev['missingEvidence'].append('launch-plan-missing')
        json.dump(ev, open(out_path, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
        print('[BLOCKED] launch-plan missing: %s' % rel(plan_path))
        return 2
    plan = json.load(open(plan_path, encoding='utf-8'))
    ev['checks']['plan'] = {'port': plan.get('port'), 'backendUrl': plan.get('backendUrl'),
                            'shutdownEndpoint': plan.get('shutdownEndpoint'),
                            'logPath': rel(log_path) if os.path.isfile(log_path) else None}
    if not plan.get('shutdownEndpoint'):
        ev['verdict'] = 'BLOCKED'
        ev['missingEvidence'].append('shutdown-endpoint-not-enabled')
        ev['note'] = ('启动时没带 --enable-shutdown：无法优雅停，'
                      '而"先杀再等"在本层是被禁止的取证方式')
        json.dump(ev, open(out_path, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
        print('[BLOCKED] shutdown endpoint not enabled in launch plan')
        return 2

    # 1) 停机前基线（"最后一轮业务之后"的 collector 计数）
    st, text = scrape(a.telemetry)
    base = pick(text, ['otelcol_exporter_sent_spans', 'otelcol_exporter_queue_size'])
    ev['checks']['baseline'] = {'httpStatus': st, 'samples': base}
    if st != 200:
        ev['missingEvidence'].append('telemetry:unreachable')

    # 2) 优雅停
    endpoint = plan['shutdownEndpoint']
    code, body = None, ''
    try:
        req = urllib.request.Request(endpoint, data=b'{}', method='POST',
                                     headers={'Content-Type': 'application/json'})
        with OPENER.open(req, timeout=30) as resp:
            code, body = resp.status, resp.read(400).decode('utf-8', 'replace')
    except urllib.error.HTTPError as exc:
        code, body = exc.code, exc.read(400).decode('utf-8', 'replace')
    except Exception as exc:  # noqa: BLE001
        body = '%s: %s' % (type(exc).__name__, exc)
    ev['checks']['shutdownRequest'] = {'endpoint': endpoint, 'httpStatus': code, 'bodyHead': body[:200]}
    if code != 200:
        ev['missingEvidence'].append('shutdown:not-200')

    # 3) 等进程自行退出（不强杀）
    pids = []
    ledger = os.path.join(run_dir, 'bank', 'pid-ledger.jsonl')
    if os.path.isfile(ledger):
        for line in open(ledger, encoding='utf-8'):
            line = line.strip()
            if not line:
                continue
            try:
                rec = json.loads(line)
            except Exception:  # noqa: BLE001
                continue
            for key in ('javaPid', 'pid'):
                if isinstance(rec.get(key), int):
                    pids.append(rec[key])
    exited = None
    deadline = time.time() + a.wait_seconds
    while time.time() < deadline:
        alive = [p for p in pids if windows_pid_alive(p)]
        if pids and not alive:
            exited = True
            break
        time.sleep(2)
    if exited is None:
        exited = bool(pids) and not any(windows_pid_alive(p) for p in pids)
    ev['checks']['process'] = {'pids': pids, 'exited': exited,
                               'forcedKill': False, 'forcedKillNote': '本脚本不含 /F 强杀路径'}
    if not exited:
        ev['missingEvidence'].append('process:not-exited')

    # 4) 停机后：尾批冲出去 + 队列排空
    st2, text2 = scrape(a.telemetry)
    after = pick(text2, ['otelcol_exporter_sent_spans', 'otelcol_exporter_queue_size',
                         'otelcol_exporter_send_failed_spans'])
    base_sent = base.get('otelcol_exporter_sent_spans')
    after_sent = after.get('otelcol_exporter_sent_spans')
    delta = None if (base_sent is None or after_sent is None) else after_sent - base_sent
    ev['checks']['tailBatch'] = {'httpStatus': st2, 'sentBefore': base_sent,
                                 'sentAfter': after_sent, 'sentDelta': delta,
                                 'queueAfter': after.get('otelcol_exporter_queue_size'),
                                 'sendFailedAfter': after.get('otelcol_exporter_send_failed_spans')}
    if delta is None:
        ev['missingEvidence'].append('tail-batch:not-measurable')
    elif delta <= 0:
        ev['missingEvidence'].append('tail-batch:no-increment-after-stop')
    if after.get('otelcol_exporter_queue_size') not in (0.0, 0):
        ev['missingEvidence'].append('tail-batch:queue-not-drained')

    # 5) 本 run 私有 outbox：尾批里的会话事件也必须已送达
    counts, err = outbox_counts(db_path, run_dir)
    ev['checks']['outbox'] = {'db': rel(db_path), 'counts': counts, 'error': err}
    if counts is None:
        ev['missingEvidence'].append('outbox:unreadable')
    else:
        bad = {k: v for k, v in (counts['byStatus'] or {}).items()
               if k in ('PENDING', 'SENDING', 'DEAD') and v}
        if bad:
            ev['missingEvidence'].append('outbox:undelivered:%s' % bad)

    ev['verdict'] = 'PASS' if not ev['missingEvidence'] else 'FAIL'
    json.dump(ev, open(out_path, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(json.dumps({'verdict': ev['verdict'], 'out': rel(out_path),
                      'shutdownHttp': code, 'exited': exited,
                      'sentDelta': delta, 'queueAfter': after.get('otelcol_exporter_queue_size'),
                      'outbox': (counts or {}).get('byStatus'),
                      'missing': ev['missingEvidence']}, ensure_ascii=False))
    return 0 if ev['verdict'] == 'PASS' else 1


if __name__ == '__main__':
    sys.exit(main())
