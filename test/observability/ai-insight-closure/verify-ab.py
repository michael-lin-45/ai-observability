# -*- coding: utf-8 -*-
# 【历史非入口】(详设82 §3.1) 本脚本为一次性诊断/临时验证，不属于 W0 正式验收入口。
# 不得作为并行验收入口复用；正式判定必须走 probe-scope.py + scope_contract.py。
"""R3 A/B 可分性复核：用宽窗口查 RUN-017，验证 A=111 可见、B=222 不可见。"""
from __future__ import annotations

import json
import os
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from http.cookiejar import CookieJar
from pathlib import Path

BASE = "http://127.0.0.1:19190"
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3")

cj = CookieJar()
op = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(cj))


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


results = []


def rec(case, ok, detail):
    results.append({"case": case, "ok": ok, "detail": detail})
    print(("[PASS] " if ok else "[FAIL] ") + case + " — " + detail)


# 登录 U-OP-A（A 范围 + 有 ACTION）
api("GET", "/api/v1/auth/csrf")
lc, _ = api("POST", "/api/v1/auth/login", form={"username": os.environ.get("R3_USER", ""), "password": os.environ.get("R3_PASSWORD", "")})
rec("R3-AB-01 login U-OP-A", lc == 200, f"status={lc}")
if lc != 200:
    raise SystemExit(1)

# 宽窗口：本地时间往前 6 小时 → 转 UTC
now_local = datetime.now()
frm = (now_local - timedelta(hours=6)).astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
to = (now_local + timedelta(hours=1)).astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
rec("R3-AB-02 window", True, f"{frm} .. {to}")

qc, qj = api("POST", "/api/v1/metrics/query/batch",
             body={"metricIds": ["RUN-017"], "from": frm, "to": to, "step": "1m"})
rec("R3-AB-03 query RUN-017", qc == 200, f"status={qc}")

vals, syskeys = [], set()
if isinstance(qj, dict):
    pts = ((qj.get("data") or {}).get("RUN-017") or {}).get("points") or []
    for p in pts:
        vals.append(p.get("value"))
        sk = p.get("systemKey") or (p.get("tags") or {}).get("system_key")
        if sk:
            syskeys.add(sk)

has_a = any(v is not None and abs(float(v) - 111.0) < 0.001 for v in vals if v is not None)
has_b = any(v is not None and abs(float(v) - 222.0) < 0.001 for v in vals if v is not None)
rec("R3-AB-04 A 样本可见(111)", has_a, f"values={[v for v in vals if v is not None][:10]}")
rec("R3-AB-05 B 样本不可见(222)", not has_b, f"hasB={has_b} systemKeys={sorted(syskeys)}")

(OUT / "ab-query.json").write_text(json.dumps({
    "window": {"from": frm, "to": to},
    "values": vals,
    "systemKeys": sorted(syskeys),
    "results": results,
}, ensure_ascii=False, indent=2), encoding="utf-8")

fail = sum(1 for r in results if not r["ok"])
print(f"\n合计 {len(results)} 项，失败 {fail} 项")
