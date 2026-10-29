# -*- coding: utf-8 -*-
"""W1 返工投送（Q2，82§14.3 / RV24-04/05）。

与旧 post-w1-samples.py 的区别：
  1. 预固定投送账本：任何 POST 之前先把「本轮计划投送的每个样本」写盘（ledger），
     期望值由账本推出（GAUGE A=111→333 窗口最新、B=222；COUNTER DELTA A=7、B=901），
     不再查询后追加候选答案；
  2. 唯一已关闭桶：本轮自选新桶 [Tb, Tb+5m)，样本时间全部落在桶内，等桶真正关闭后再查；
  3. 每个计划样本恰好投一次，不重投同桶（崩溃后的不明提交按 82§14.3 不无条件重投）。

产物：w1run2/ledger-{runId}.json（投送前固定）+ ack-{runId}.json（逐次投送回执）。
"""
from __future__ import annotations

import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

BASE = os.environ.get("R3_BASE", "http://127.0.0.1:19190")
RUN = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\run-20261023")
TOKEN = (RUN / "ingest-token.txt").read_text(encoding="utf-8").strip()
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\w1\w1run2")
OUT.mkdir(parents=True, exist_ok=True)
RUN_ID = os.environ.get("R3_RUN_ID") or ("w1run2-" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S"))

SYSTEMS = {
    "A": {"system_key": "mbank-demo", "service_name": "mobile-ai-bank-agent"},
    "B": {"system_key": "credit-mall-lc", "service_name": "credit-mall-lc-agent"},
}
CANON = {"RUN-017": "ai.agent.run.concurrency", "AGT-001": "ai.agent.run.count"}


def ns(dt: datetime) -> str:
    return str(int(dt.timestamp() * 1_000_000_000))


def iso_z(dt: datetime) -> str:
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def otlp_point(value: float, t: datetime, metric_id: str, start: datetime | None = None) -> dict:
    p = {"asDouble": float(value), "timeUnixNano": ns(t),
         "attributes": [{"key": "ai.metric.id", "value": {"stringValue": metric_id}}]}
    if start is not None:
        p["startTimeUnixNano"] = ns(start)
    return p


def gauge_payload(service: str, run_id: str, metric_id: str, points: list[dict]) -> dict:
    return {"resourceMetrics": [{
        "resource": {"attributes": [
            {"key": "service.name", "value": {"stringValue": service}},
            {"key": "deployment.environment.name", "value": {"stringValue": "demo"}}]},
        "scopeMetrics": [{"scope": {"name": "w1run2-fixture", "version": run_id},
                          "metrics": [{"name": CANON[metric_id], "unit": "1",
                                       "gauge": {"dataPoints": points}}]}],
    }]}


def counter_payload(service: str, run_id: str, metric_id: str, points: list[dict]) -> dict:
    return {"resourceMetrics": [{
        "resource": {"attributes": [
            {"key": "service.name", "value": {"stringValue": service}},
            {"key": "deployment.environment.name", "value": {"stringValue": "demo"}}]},
        "scopeMetrics": [{"scope": {"name": "w1run2-fixture", "version": run_id},
                          "metrics": [{"name": CANON[metric_id], "unit": "1",
                                       "sum": {"dataPoints": points,
                                               "aggregationTemporality": 1,
                                               "isMonotonic": True}}]}],
    }]}


def post_otlp(payload: dict) -> tuple[int, object]:
    req = urllib.request.Request(BASE + "/v1/metrics", data=json.dumps(payload).encode(),
                                 method="POST", headers={
                                     "Content-Type": "application/json",
                                     "Authorization": f"Bearer {TOKEN}"})
    try:
        with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(req, timeout=30) as r:
            return r.status, r.read().decode("utf-8", "replace")[:200]
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")[:200]
    except Exception as e:
        return -1, str(e)


def main() -> int:
    now = datetime.now(timezone.utc)
    # 目标桶 [tb, te)：选「距 now+75s 之后的下一个 5 分钟边界」为 te，
    # 保证全部投送（含 now+30s 的更晚 GAUGE 样本）都在桶内且桶能在 ≤5 分钟内关闭。
    te = (now + timedelta(seconds=75)).replace(second=0, microsecond=0, tzinfo=timezone.utc)
    step = te.minute % 5
    te += timedelta(minutes=(5 - step) % 5)
    if te <= now + timedelta(seconds=75):
        te += timedelta(minutes=5)
    tb = te - timedelta(minutes=5)
    tA1 = now + timedelta(seconds=2)
    tB = now + timedelta(seconds=2)
    tBc = now + timedelta(seconds=3)
    tAc = now + timedelta(seconds=3)
    tA2 = now + timedelta(seconds=30)                  # 更晚的 GAUGE A 新值（仍在桶内）

    # ---------- 预固定账本（POST 之前写盘） ----------
    plan = [
        {"seq": 1, "at": iso_z(tA1), "system": "A", "metric": "RUN-017",
         "instrument": "GAUGE", "points": [{"t": iso_z(tA1), "value": 111.0}]},
        {"seq": 1, "at": iso_z(tB), "system": "B", "metric": "RUN-017",
         "instrument": "GAUGE", "points": [{"t": iso_z(tB), "value": 222.0}]},
        {"seq": 2, "at": iso_z(tBc), "system": "B", "metric": "AGT-001",
         "instrument": "COUNTER", "points": [{"t": iso_z(tb), "value": 0.0}, {"t": iso_z(tBc), "value": 901.0}],
         "expect_delta": 901.0},
        {"seq": 2, "at": iso_z(tAc), "system": "A", "metric": "AGT-001",
         "instrument": "COUNTER", "points": [{"t": iso_z(tb), "value": 0.0}, {"t": iso_z(tAc), "value": 7.0}],
         "expect_delta": 7.0},
        {"seq": 3, "at": iso_z(tA2), "system": "A", "metric": "RUN-017",
         "instrument": "GAUGE", "points": [{"t": iso_z(tA2), "value": 333.0}]},
    ]
    expected = {
        "bucket": {"from": iso_z(tb), "to": iso_z(te)},
        "RUN-017": {"A": {"points": [111.0, 333.0], "latest": 333.0},
                    "B": {"points": [222.0], "latest": 222.0}},
        "AGT-001": {"A": {"delta": 7.0}, "B": {"delta": 901.0}},
        "dedup_contract_note": "每个计划样本恰好投一次；同载荷不重投；期望值由本账本唯一推出（7 或 14 任选禁止）",
    }
    ledger = {"runId": RUN_ID, "writtenBeforeAnyPost": datetime.now(timezone.utc).isoformat(),
              "bucket": {"from": iso_z(tb), "to": iso_z(te)}, "plan": plan, "expected": expected}
    ledger_path = OUT / f"ledger-{RUN_ID}.json"
    ledger_path.write_text(json.dumps(ledger, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[ledger] pre-fixed -> {ledger_path}")

    # ---------- 等桶打开后按计划逐次投送（各恰好一次） ----------
    acks = []

    def wait_until(dt: datetime):
        while datetime.now(timezone.utc) < dt:
            time.sleep(1)

    def deliver(seq: int, payload: dict, tag: str):
        status, body = post_otlp(payload)
        acks.append({"seq": seq, "tag": tag, "status": status, "body": str(body)[:120],
                     "at": datetime.now(timezone.utc).isoformat()})
        print(f"[post] {tag} -> {status}")

    wait_until(now + timedelta(seconds=2))
    deliver(1, gauge_payload(SYSTEMS["A"]["service_name"], RUN_ID, "RUN-017",
                             [otlp_point(111.0, tA1, "RUN-017")]), "A GAUGE 111")
    deliver(1, gauge_payload(SYSTEMS["B"]["service_name"], RUN_ID, "RUN-017",
                             [otlp_point(222.0, tB, "RUN-017")]), "B GAUGE 222")
    deliver(2, counter_payload(SYSTEMS["B"]["service_name"], RUN_ID, "AGT-001",
                               [otlp_point(0.0, tb, "AGT-001", start=tb),
                                otlp_point(901.0, tBc, "AGT-001", start=tb)]), "B COUNTER 0->901")
    deliver(2, counter_payload(SYSTEMS["A"]["service_name"], RUN_ID, "AGT-001",
                               [otlp_point(0.0, tb, "AGT-001", start=tb),
                                otlp_point(7.0, tAc, "AGT-001", start=tb)]), "A COUNTER 0->7")
    wait_until(tA2)
    deliver(3, gauge_payload(SYSTEMS["A"]["service_name"], RUN_ID, "RUN-017",
                             [otlp_point(333.0, tA2, "RUN-017")]), "A GAUGE 333 (later)")

    (OUT / f"ack-{RUN_ID}.json").write_text(
        json.dumps({"runId": RUN_ID, "acks": acks}, ensure_ascii=False, indent=2), encoding="utf-8")

    ok_posts = all(a["status"] in (200, 202) for a in acks) and len(acks) == 5
    print(f"[posts] ok={ok_posts} ({len(acks)} acks)")

    # ---------- 等桶真正关闭再返回（查询由 verify2 执行） ----------
    wait_until(te + timedelta(seconds=3))
    print(f"[bucket] closed: [{iso_z(tb)}, {iso_z(te)}) +3s")
    return 0 if ok_posts else 1


if __name__ == "__main__":
    sys.exit(main())
