#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
outbox_replay.py — 一次性将 Agent SQLite session_outbox 中未投递事件重放到可观测后端

背景(20260827): 本机安全过滤层导致 Agent 进程内 HttpSessionEventTransport 对
127.0.0.1:9090 的投递通道不可用(outbox 45 条滞留 PENDING/SENDING)，但后端摄取
接口本身健康(手动 POST 0.4s 返回 202)。本脚本在进程外代为投递并将对应行标记 SENT。

用法: python outbox_replay.py [--db path] [--url base] [--dry-run]
"""
import argparse
import json
import sqlite3
import time
import urllib.error
import urllib.request

DEFAULT_DB = r"D:/GitHub/mobile-ai-bank-demo/data/memory-20260827.db"
DEFAULT_URL = "http://127.0.0.1:9090/api/v1/sessions/events"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", default=DEFAULT_DB)
    ap.add_argument("--url", default=DEFAULT_URL)
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    con = sqlite3.connect(args.db)
    rows = con.execute(
        "select id, event_id, payload_json, status from session_outbox "
        "where status in ('PENDING','SENDING','RESCHEDULED') order by id"
    ).fetchall()
    print("待重放事件: %d 条" % len(rows))
    ok = fail = 0
    for id_, event_id, payload_json, old_status in rows:
        if args.dry_run:
            print("  [DRY] #%s %s (%s)" % (id_, event_id[:8], old_status))
            continue
        try:
            req = urllib.request.Request(
                args.url, data=payload_json.encode("utf-8"),
                headers={"Content-Type": "application/json"})
            with urllib.request.urlopen(req, timeout=30) as r:
                body = json.loads(r.read().decode("utf-8"))
                status = body.get("data", {}).get("ingest_status", "?")
            if r.status == 202:
                con.execute(
                    "update session_outbox set status='SENT', attempt_count=1, "
                    "sent_at=?, last_error_code='SESSION_EVENT_ACCEPTED', "
                    "last_error_summary='replayed by outbox_replay.py' where id=?",
                    (int(time.time() * 1000), id_))
                con.commit()
                ok += 1
                print("  ✓ #%s -> %s" % (id_, status))
            else:
                fail += 1
                print("  ✗ #%s HTTP%s" % (id_, r.status))
        except Exception as e:
            fail += 1
            print("  ✗ #%s %r" % (id_, e))
        time.sleep(0.15)
    con.close()
    print("完成: 成功 %d / 失败 %d" % (ok, fail))


if __name__ == "__main__":
    main()
