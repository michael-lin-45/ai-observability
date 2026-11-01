# -*- coding: utf-8 -*-
# 【历史非入口】(详设82 §3.1) 本脚本为一次性诊断/临时验证，不属于 W0 正式验收入口。
# 不得作为并行验收入口复用；正式判定必须走 probe-scope.py + scope_contract.py。
"""定位 UNKNOWN：查拒绝账本拿实际 serviceName，并用无歧义别名做对照投送。

不修改任何系统归属，只读取与投送样本。
"""
from __future__ import annotations

import json
import os
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime
from http.cookiejar import CookieJar
from pathlib import Path

BASE = "http://127.0.0.1:19190"
RUN = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\run-20261023")
TOKEN = (RUN / "ingest-token.txt").read_text(encoding="utf-8").strip()
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3")

cj = CookieJar()
op = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(cj))
raw_op = urllib.request.build_opener(urllib.request.ProxyHandler({}))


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
        with op.open(req, timeout=30) as r:
            return r.status, json.loads(r.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode("utf-8", "replace"))
        except Exception:
            return e.code, None
    except Exception as e:
        return -1, str(e)


def post_metric(service_name, value, extra_attrs=None):
    now_ns = int(time.time() * 1e9)
    attrs = [{"key": "service.name", "value": {"stringValue": service_name}}]
    for k, v in (extra_attrs or {}).items():
        attrs.append({"key": k, "value": {"stringValue": v}})
    payload = {"resourceMetrics": [{
        "resource": {"attributes": attrs},
        "scopeMetrics": [{"scope": {"name": "r3-diag"}, "metrics": [{
            "name": "ai.agent.run.concurrency", "unit": "1",
            "gauge": {"dataPoints": [{
                "asDouble": value, "timeUnixNano": str(now_ns), "startTimeUnixNano": str(now_ns),
                "attributes": [{"key": "ai.metric.id", "value": {"stringValue": "RUN-017"}}],
            }]},
        }]}],
    }]}
    req = urllib.request.Request(BASE + "/v1/metrics", data=json.dumps(payload).encode(),
                                 method="POST", headers={
                                     "Content-Type": "application/json",
                                     "Authorization": f"Bearer {TOKEN}",
                                 })
    try:
        with raw_op.open(req, timeout=30) as r:
            return r.status, json.loads(r.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")
    except Exception as e:
        return -1, str(e)


report = {}

# 1) 登录 admin
api("GET", "/api/v1/auth/csrf")
lc, _ = api("POST", "/api/v1/auth/login", form={"username": os.environ.get("R3_ADMIN_USER", ""), "password": os.environ.get("R3_ADMIN_PASSWORD", "")})
report["login"] = lc
print(f"[login] status={lc}")
if lc != 200:
    raise SystemExit(1)

# 2) 拒绝账本（拿实际服务名）
rc, rj = api("GET", "/api/v1/admin/metric-rejections?page=0&size=20")
report["rejectionsHttp"] = rc
rows = []
if isinstance(rj, dict):
    data = rj.get("data")
    if isinstance(data, dict):
        rows = data.get("content") or []
    elif isinstance(data, list):
        rows = data
report["rejections"] = [
    {"reason": r.get("reason"), "serviceName": r.get("serviceName"), "systemKey": r.get("systemKey"),
     "count": r.get("count") or r.get("occurrences")}
    for r in rows
]
print(f"[rejections] http={rc} rows={len(rows)}")
for r in report["rejections"][:8]:
    print("   ", r)

# 3) 对照投送：三个不同来源
tests = [
    ("jiuwenclaw", 301.0, None),                       # 登记项唯一，无歧义
    ("mobile-ai-bank-agent", 302.0, None),             # mbank-demo 的别名
    ("mobile-ai-bank-agent", 303.0, {"deployment.environment.name": "dev"}),  # 带 env
]
report["posts"] = []
for svc, val, extra in tests:
    s, body = post_metric(svc, val, extra)
    item = {"service": svc, "value": val, "extra": extra, "status": s,
            "body": body if isinstance(body, str) else json.dumps(body, ensure_ascii=False)[:120]}
    report["posts"].append(item)
    print(f"[post] {svc} +{extra} -> {s} {item['body'][:70]}")

# 4) 查 catalog 中的系统清单（确认目录内容）
sc, sj = api("GET", "/api/v1/source-capabilities")
report["sourceCapabilitiesHttp"] = sc
if isinstance(sj, dict):
    d = sj.get("data")
    report["systems"] = d if isinstance(d, (list, dict)) else None
print(f"[source-capabilities] http={sc}")

(OUT / "unknown-diagnosis.json").write_text(
    json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
print("\nwritten unknown-diagnosis.json")
