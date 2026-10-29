# -*- coding: utf-8 -*-
"""W1 固定数据夹具投送（详设82 §4.2）。

评价点：UTC 的 T = 已关闭 5 分钟边界；样本时间 = T 前 1 秒（纳秒显式记录）。
参数腿：
  RUN-017 GAUGE   A=111 / B=222   （既有切片回归；窗口取最新值）
  AGT-001 COUNTER A=7   / B=901   （计数语义；投 0→N 两点让后端算 DELTA）
投送按 service.name 走已登记别名：
  A = mobile-ai-bank-agent (mbank-demo)
  B = credit-mall-lc-agent (credit-mall-lc)
产物：投送清单 + oracle.json（含纳秒、指标元数据、期望值），供 probe/汇总消费。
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
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\w1")
OUT.mkdir(parents=True, exist_ok=True)
RUN_ID = os.environ.get("R3_RUN_ID") or ("w1-" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S"))

SYSTEMS = {
    "A": {"system_key": "mbank-demo", "service_name": "mobile-ai-bank-agent"},
    "B": {"system_key": "credit-mall-lc", "service_name": "credit-mall-lc-agent"},
}

METRICS = {
    "RUN-017": {"canonical": "ai.agent.run.concurrency", "instrument": "GAUGE",
                "temporality": "none", "unit": "1",
                "values": {"A": [111.0], "B": [222.0]}},
    "AGT-001": {"canonical": "ai.agent.run.count", "instrument": "COUNTER",
                "temporality": "delta", "unit": "1",
                "values": {"A": [0.0, 7.0], "B": [0.0, 901.0]}},  # 0→N 让后端算 DELTA
}


def iso_z(dt: datetime) -> str:
    return dt.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"


def ns(dt: datetime) -> str:
    return str(int(dt.timestamp() * 1_000_000_000))


def build_payload(service_name: str, series: list[dict]) -> dict:
    """series: [{name, unit, points:[{t: datetime, value, attrs}]}]"""
    return {"resourceMetrics": [{
        "resource": {"attributes": [
            {"key": "service.name", "value": {"stringValue": service_name}},
            {"key": "deployment.environment.name", "value": {"stringValue": "demo"}},
        ]},
        "scopeMetrics": [{"scope": {"name": "w1-fixture", "version": RUN_ID},
                          "metrics": [{
                              "name": s["name"],
                              "unit": s["unit"],
                              **({"gauge": {"dataPoints": s["otlp_points"]}} if s["instrument"] == "GAUGE"
                                 else {"sum": {"dataPoints": s["otlp_points"],
                                               "aggregationTemporality": 1,  # DELTA
                                               "isMonotonic": True}}),
                          } for s in series]}],
    }]}


def post_otlp(payload: dict):
    req = urllib.request.Request(BASE + "/v1/metrics", data=json.dumps(payload).encode(),
                                 method="POST", headers={
                                     "Content-Type": "application/json",
                                     "Authorization": f"Bearer {TOKEN}"})
    try:
        with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(req, timeout=30) as r:
            return r.status, json.loads(r.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")
    except Exception as e:
        return -1, str(e)


def main() -> int:
    now = datetime.now(timezone.utc)
    # 已关闭的 5 分钟评价点：对齐到分钟并回退一个完整窗口
    T = (now.replace(second=0, microsecond=0) - timedelta(minutes=5))
    sample_ts = T - timedelta(seconds=1)          # 样本时间 = T 前 1 秒
    counter_prev = T - timedelta(minutes=5)       # COUNTER 基线点（上一窗口同相位）

    manifest = {
        "runId": RUN_ID,
        "postedAt": iso_z(now),
        "evaluationPoint": {"T": iso_z(T), "rule": "UTC 已关闭 5 分钟评价点"},
        "sampleTime": {"ts": iso_z(sample_ts), "ns": ns(sample_ts), "rule": "T 前 1 秒"},
        "counterBaseline": {"ts": iso_z(counter_prev), "ns": ns(counter_prev)},
        "systems": SYSTEMS,
        "metrics": {k: {kk: vv for kk, vv in v.items()} for k, v in METRICS.items()},
        "posts": [],
    }

    for sys_key, sysinfo in SYSTEMS.items():
        series = []
        for mid, meta in METRICS.items():
            pts = []
            values = meta["values"][sys_key]
            if meta["instrument"] == "GAUGE":
                for v in values:  # GAUGE 每值一个点（同 series 取窗口最新）
                    pts.append({"t": sample_ts, "value": v})
            else:  # COUNTER：基线 0 → N（DELTA = N）
                pts.append({"t": counter_prev, "value": values[0]})
                pts.append({"t": sample_ts, "value": values[-1]})
            otlp_points = [{
                "asDouble": float(p["value"]),
                "timeUnixNano": ns(p["t"]),
                "startTimeUnixNano": ns(counter_prev) if meta["instrument"] == "COUNTER" else ns(p["t"]),
                "attributes": [{"key": "ai.metric.id", "value": {"stringValue": mid}}],
            } for p in pts]
            series.append({"name": meta["canonical"], "unit": meta["unit"],
                           "instrument": meta["instrument"], "otlp_points": otlp_points,
                           "values": values})

        status, body = post_otlp(build_payload(sysinfo["service_name"], series))
        manifest["posts"].append({"system": sys_key, "service": sysinfo["service_name"],
                                  "status": status, "body": body})
        print(f"[post] {sys_key} ({sysinfo['service_name']}) -> {status} {str(body)[:80]}")

    # oracle：供 probe / 汇总消费（不做隐式期望）
    oracle = {
        "runId": RUN_ID,
        "window": {"step": "5m"},
        "metrics": {},
    }
    for mid, meta in METRICS.items():
        oracle["metrics"][mid] = {
            "canonical": meta["canonical"], "instrument": meta["instrument"],
            "unit": meta["unit"], "temporality": meta["temporality"],
            "per_system": {k: {"values": meta["values"][k],
                               "note": ("窗口最新值" if meta["instrument"] == "GAUGE"
                                        else "DELTA=末点-基线")} for k in SYSTEMS},
        }
    # 校验和：A=7 + B=901 = 908 只作为对已核对两组点的校验和，不要求 API 返回合并 908
    oracle["checksum_note"] = "AGT-001 A(7)+B(901)=908 仅为人工校验和；全集响应按 system_key 保留 series，不要求 API 返回合并值"

    (OUT / f"oracle-{RUN_ID}.json").write_text(
        json.dumps({"manifest": manifest, "oracle": oracle}, ensure_ascii=False, indent=2),
        encoding="utf-8")
    print(f"\nwritten oracle-{RUN_ID}.json")
    fail = [p for p in manifest["posts"] if p["status"] not in (200, 202)]
    return 0 if not fail else 1


if __name__ == "__main__":
    sys.exit(main())
