# -*- coding: utf-8 -*-
"""W1 前置核查：目录里 RUN-017 / AGT-001 的 instrument/temporality/window 支持。"""
from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from http.cookiejar import CookieJar
from pathlib import Path

BASE = os.environ.get("R3_BASE", "http://127.0.0.1:19190")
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
lc, lj = api("POST", "/api/v1/auth/login",
             form={"username": os.environ.get("R3_ADMIN_USER", ""),
                   "password": os.environ.get("R3_ADMIN_PASSWORD", "")})
print("login", lc)
if lc != 200:
    print("需要 R3_ADMIN_USER / R3_ADMIN_PASSWORD")
    sys.exit(1)

s, d = api("GET", "/api/v1/metrics/catalog")
print("catalog", s)
items = []
if isinstance(d, dict):
    data = d.get("data")
    if isinstance(data, dict):
        items = data.get("entries") or data.get("content") or data.get("metrics") or []
    elif isinstance(data, list):
        items = data

report = {"catalogHttp": s, "count": len(items), "targets": {}}
for it in items:
    mid = it.get("metricId") or it.get("id") or ""
    if mid in ("RUN-017", "AGT-001"):
        report["targets"][mid] = it
        print(f"--- {mid} ---")
        print(json.dumps(it, ensure_ascii=False, indent=2)[:600])

if not report["targets"]:
    # 打前 3 条样本帮助定位字段名
    print("未命中目标；目录样本：")
    for it in items[:3]:
        print(json.dumps(it, ensure_ascii=False)[:200])

(OUT / "catalog-check.json").write_text(
    json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
print("written catalog-check.json")
