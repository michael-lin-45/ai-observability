# -*- coding: utf-8 -*-
"""R3 A/B 可辨别样本投送：向 R3 库写两条 system_key 不同、值可区分的指标。

用 OTLP/HTTP JSON 直投（带本轮 Owned ingest token），不走 Collector。
A: service.name=mbank-demo      → RUN-017（gauge）值 111
B: service.name=credit-mall-lc  → RUN-017（gauge）值 222

投完用 /api/v1/metrics/query/batch 复核 A/B 是否可分。
"""
from __future__ import annotations

import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from http.cookiejar import CookieJar
from pathlib import Path

BASE = "http://127.0.0.1:19190"
RUN = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\run-20261023")
TOKEN = (RUN / "ingest-token.txt").read_text(encoding="utf-8").strip()
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3")
# U-OP-A 的当前密码：先试约定值，失败自动回退「约定值+T」（prepare 复用路径会重置）
OPA_PASS = os.environ.get("R3_OPA_PASSWORD") or ""
RUN_ID = os.environ.get("R3_RUN_ID") or ("run-" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S"))

opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
cj = CookieJar()
browser = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(cj))


def raw(method, path, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    h = dict(headers or {})
    if data:
        h.setdefault("Content-Type", "application/json")
    req = urllib.request.Request(BASE + path, data=data, method=method, headers=h)
    try:
        with opener.open(req, timeout=30) as r:
            return r.status, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")
    except Exception as e:
        return -1, str(e)


def xsrf():
    for c in cj:
        if c.name == "XSRF-TOKEN":
            return c.value
    return ""


def api(method, path, body=None, form=None):
    h = {}
    d = None
    if form is not None:
        d = urllib.parse.urlencode(form).encode()
        h["Content-Type"] = "application/x-www-form-urlencoded"
    elif body is not None:
        d = json.dumps(body).encode()
        h["Content-Type"] = "application/json"
    if method != "GET":
        t = xsrf()
        if t:
            h["X-XSRF-TOKEN"] = t
    req = urllib.request.Request(BASE + path, data=d, method=method, headers=h)
    try:
        with browser.open(req, timeout=30) as r:
            return r.status, json.loads(r.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode("utf-8", "replace"))
        except Exception:
            return e.code, None
    except Exception as e:
        return -1, str(e)


def otlp_metric(service_name: str, value: float):
    now_ns = int(time.time() * 1e9)
    return {
        "resourceMetrics": [{
            "resource": {"attributes": [
                {"key": "service.name", "value": {"stringValue": service_name}},
                {"key": "deployment.environment.name", "value": {"stringValue": "r3-fixture"}},
            ]},
            "scopeMetrics": [{
                "scope": {"name": "r3-fixture"},
                "metrics": [{
                    "name": "ai.agent.run.concurrency",
                    "unit": "1",
                    "gauge": {"dataPoints": [{
                        "asDouble": value,
                        "timeUnixNano": str(now_ns),
                        "startTimeUnixNano": str(now_ns),
                        "attributes": [{"key": "ai.metric.id", "value": {"stringValue": "RUN-017"}}],
                    }]},
                }],
            }],
        }]
    }


results = []


def rec(case, ok, detail):
    results.append({"case": case, "ok": ok, "detail": detail})
    print(("[PASS] " if ok else "[FAIL] ") + case + " — " + detail)


# 1) 投 A
s, body = raw("POST", "/v1/metrics", otlp_metric("mobile-ai-bank-agent", 111.0),
              {"Authorization": f"Bearer {TOKEN}"})
rec("R3-SAMPLE-01 post A(mbank-demo)", s in (200, 202), f"status={s} body={body[:80]}")

# 2) 投 B
s2, body2 = raw("POST", "/v1/metrics", otlp_metric("credit-mall-lc-agent", 222.0),
                {"Authorization": f"Bearer {TOKEN}"})
rec("R3-SAMPLE-02 post B(credit-mall-lc)", s2 in (200, 202), f"status={s2} body={body2[:80]}")

# 3) 登录 U-OP-A（A 范围 + 有 ACTION）；密码可能是约定值或约定值+T（prepare 重置过）
api("GET", "/api/v1/auth/csrf")
lc, lj = api("POST", "/api/v1/auth/login", form={"username": "r3-opa", "password": OPA_PASS})
if lc != 200:
    OPA_PASS = OPA_PASS + "T"
    lc, lj = api("POST", "/api/v1/auth/login", form={"username": "r3-opa", "password": OPA_PASS})
rec("R3-SAMPLE-03 login U-OP-A", lc == 200, f"status={lc}")

# 4) 查询 RUN-017：step 只接受 5m（源码 MetricsQueryController:249），窗口 ≤24h
import datetime as _dt
now = datetime.now(timezone.utc)
frm = (now - _dt.timedelta(hours=2)).replace(microsecond=0).isoformat().replace("+00:00", "Z")
to = (now + _dt.timedelta(minutes=5)).replace(microsecond=0).isoformat().replace("+00:00", "Z")

qc, qj = api("POST", "/api/v1/metrics/query/batch",
             body={"metricIds": ["RUN-017"], "from": frm, "to": to, "step": "5m"})

# 断言三件事：HTTP、业务 code、响应结构。错误响应禁止默认成空点。
body_code = qj.get("code") if isinstance(qj, dict) else None
data = qj.get("data") if isinstance(qj, dict) else None
entry = (data or {}).get("RUN-017") if isinstance(data, dict) else None
points = entry.get("points") if isinstance(entry, dict) else None

rec("R3-SAMPLE-04 query http", qc == 200, f"status={qc}")
rec("R3-SAMPLE-04b query business code", body_code == 0, f"code={body_code} message={qj.get('message') if isinstance(qj, dict) else '?'}")
rec("R3-SAMPLE-04c query structure", isinstance(data, dict) and isinstance(entry, dict) and isinstance(points, list),
    f"dataKeys={sorted(list(data.keys()))[:8] if isinstance(data, dict) else None} entryKeys={sorted(list(entry.keys()))[:8] if isinstance(entry, dict) else None}")
if body_code != 0 or not isinstance(points, list):
    # 错误响应必须显式失败，不能继续当「无点」处理
    rec("R3-SAMPLE-04d raw response", False,
        json.dumps({"from": frm, "to": to, "step": "5m", "body": qj}, ensure_ascii=False)[:400])
    (OUT / f"ab-samples-{RUN_ID}.json").write_text(json.dumps({
    "runId": RUN_ID,
        "posted": {"A": {"service": "mobile-ai-bank-agent", "value": 111.0},
                   "B": {"service": "credit-mall-lc-agent", "value": 222.0}},
        "query": {"from": frm, "to": to, "step": "5m", "http": qc, "code": body_code,
                  "raw": qj, "results": results},
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    fail = sum(1 for r in results if not r["ok"])
    print(f"\n合计 {len(results)} 项，失败 {fail} 项（查询失败，不再判隔离）")
    sys.exit(1)

# 保存完整脱敏响应（不含任何凭据）
vals, syskeys, sources = [], set(), []
for p in points:
    vals.append(p.get("value"))
    sk = p.get("systemKey") or (p.get("tags") or {}).get("system_key")
    if sk:
        syskeys.add(sk)
    if p.get("source"):
        sources.append(p.get("source"))

rec("R3-SAMPLE-05 A value distinguishable",
    any(v is not None and abs(float(v) - 111.0) < 0.001 for v in vals if v is not None),
    f"values={vals[:8]}")
rec("R3-SAMPLE-06 no B leak in A scope",
    "credit-mall-lc" not in syskeys,
    f"systemKeys={sorted(syskeys)}")

(OUT / "ab-samples.json").write_text(json.dumps({
    "posted": {"A": {"service": "mobile-ai-bank-agent", "value": 111.0},
               "B": {"service": "credit-mall-lc-agent", "value": 222.0}},
    "query": {"from": frm, "to": to, "step": "5m", "http": qc, "code": body_code,
              "pointsCount": len(points), "values": vals, "systemKeys": sorted(syskeys),
              "sources": sources[:8],
              "status": entry.get("status") if isinstance(entry, dict) else None,
              "sourceStates": entry.get("sourceStates") if isinstance(entry, dict) else None,
              "raw": qj},
    "results": results,
}, ensure_ascii=False, indent=2), encoding="utf-8")

fail = sum(1 for r in results if not r["ok"])
print(f"\n合计 {len(results)} 项，失败 {fail} 项")
sys.exit(0 if fail == 0 else 1)
