# -*- coding: utf-8 -*-
"""诊断 dump：按上一轮已投送桶查询并保存原始响应（只读，不改库）。"""
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from http.cookiejar import CookieJar
from pathlib import Path

BASE = os.environ.get("R3_BASE", "http://127.0.0.1:19190")
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\w1\w1run2")
RUN_ID = os.environ["R3_RUN_ID"]
led = json.loads((OUT / f"ledger-{RUN_ID}.json").read_text(encoding="utf-8"))
frm, to = led["bucket"]["from"], led["bucket"]["to"]

cj = CookieJar()
op = urllib.request.build_opener(urllib.request.ProxyHandler({}),
                                 urllib.request.HTTPCookieProcessor(cj))


def xsrf():
    for c in cj:
        if c.name == "XSRF-TOKEN":
            return c.value
    return ""


def req(method, path, body=None, form=None):
    h, d = {}, None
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
    r = urllib.request.Request(BASE + path, data=d, method=method, headers=h)
    try:
        with op.open(r, timeout=30) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode("utf-8", "replace"))
        except Exception:
            return e.code, None


req("GET", "/api/v1/auth/csrf")
lc, _ = req("POST", "/api/v1/auth/login",
            form={"username": "r3-opa", "password": os.environ["R3_OPA_PASSWORD"]})
print("login", lc)
if lc != 200:
    lc2, _ = req("POST", "/api/v1/auth/login",
                 form={"username": "r3-opa", "password": os.environ["R3_OPA_PASSWORD"] + "T"})
    print("login fallback", lc2)
    if lc2 != 200:
        sys.exit(1)

body = {"metricIds": ["RUN-017", "AGT-001"], "from": frm, "to": to, "step": "5m", "systemKey": "mbank-demo"}
s, j = req("POST", "/api/v1/metrics/query/batch", body=body)
(OUT / "diag-A.json").write_text(json.dumps({"query": body, "http": s, "resp": j},
                                            ensure_ascii=False, indent=2), encoding="utf-8")
print("A query", s, "code=", (j or {}).get("code") if isinstance(j, dict) else "?")
data = (j or {}).get("data") if isinstance(j, dict) else None
if isinstance(data, dict):
    print("data keys:", list(data.keys()))
    for k, v in data.items():
        print(" ", k, "->", json.dumps(v, ensure_ascii=False)[:300])
else:
    print("data:", str(data)[:400])
