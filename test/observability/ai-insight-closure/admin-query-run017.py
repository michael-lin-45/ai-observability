# -*- coding: utf-8 -*-
# 【历史非入口】(详设82 §3.1) 本脚本为一次性诊断/临时验证，不属于 W0 正式验收入口。
# 不得作为并行验收入口复用；正式判定必须走 probe-scope.py + scope_contract.py。
"""用 admin 查 RUN-017 的归属，验证样本是否仍落 UNKNOWN。"""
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


api("GET", "/api/v1/auth/csrf")
lc, lj = api("POST", "/api/v1/auth/login", form={"username": os.environ.get("R3_ADMIN_USER", ""), "password": os.environ.get("R3_ADMIN_PASSWORD", "")})
print("login", lc, (lj or {}).get("code"))
if lc != 200:
    raise SystemExit(1)

me = api("GET", "/api/v1/auth/me")[1] or {}
print("readable =", (me.get("data") or {}).get("readableSystemKeys"))

now = datetime.now()
frm = (now - timedelta(hours=8)).astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
to = (now + timedelta(hours=2)).astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
print("window", frm, "..", to)

s, d = api("POST", "/api/v1/metrics/query/batch",
           body={"metricIds": ["RUN-017"], "from": frm, "to": to, "step": "1m"})
print("query", s)
pts = ((d or {}).get("data") or {}).get("RUN-017", {}).get("points") or []
print("points", len(pts))
seen = []
for p in pts[:20]:
    sk = p.get("systemKey") or (p.get("tags") or {}).get("system_key")
    seen.append({"value": p.get("value"), "systemKey": sk, "timestamp": p.get("timestamp")})
    print("  val=", p.get("value"), "sys=", sk, "ts=", p.get("timestamp"))

(OUT / "admin-run017.json").write_text(json.dumps({
    "window": {"from": frm, "to": to}, "http": s, "points": seen,
}, ensure_ascii=False, indent=2), encoding="utf-8")
