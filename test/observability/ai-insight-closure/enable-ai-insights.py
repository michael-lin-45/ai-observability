# -*- coding: utf-8 -*-
"""W3 前置：经真实 Settings API 开启 aiInsightsEnabled（内存态，Owned 夹具库）。"""
from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from http.cookiejar import CookieJar

BASE = os.environ.get("R3_BASE", "http://127.0.0.1:19190")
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
lc, _ = api("POST", "/api/v1/auth/login",
            form={"username": os.environ.get("R3_ADMIN_USER", ""),
                  "password": os.environ.get("R3_ADMIN_PASSWORD", "")})
print("login", lc)
if lc != 200:
    print("需要 R3_ADMIN_USER / R3_ADMIN_PASSWORD")
    sys.exit(1)

s0, d0 = api("GET", "/api/v1/settings")
print("before:", (d0 or {}).get("data", {}).get("aiInsightsEnabled"))

s1, d1 = api("PATCH", "/api/v1/settings", body={"aiInsightsEnabled": True})
after = (d1 or {}).get("data", {}).get("aiInsightsEnabled")
print("patch", s1, "after:", after)
sys.exit(0 if (s1 == 200 and after is True) else 1)
