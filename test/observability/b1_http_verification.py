#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""B1 的 HTTP 级实跑验证：对着真的在跑的后端验状态码与授权回显。

只证明"接口在真实进程里的行为"，不证明浏览器体验；跑不动的项一律写 BLOCKED，
不许拿组件级绿灯抵 E2E。用法：先起后端，再
    python test/observability/b1_http_verification.py --base http://127.0.0.1:8099 \
        --username <bootstrap-admin> --password-env OBS_E2E_ADMIN_PASSWORD
"""

from __future__ import annotations

import argparse
import http.cookiejar
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

CSRF_HEADER = "X-XSRF-TOKEN"


def build_opener():
    jar = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    return opener, jar


def csrf_of(jar):
    for cookie in jar:
        if cookie.name in ("XSRF-TOKEN", "XSRF_TOKEN", "_csrf"):
            return cookie.value
    return None


def call(opener, jar, method, url, body=None, form=False, extra_headers=None):
    headers = {"Accept": "application/json"}
    token = csrf_of(jar)
    if token:
        headers[CSRF_HEADER] = token
    if extra_headers:
        headers.update(extra_headers)
    data = None
    if body is not None:
        if form:
            data = urllib.parse.urlencode(body).encode()
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        else:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
    request = urllib.request.Request(url, data=data, method=method, headers=headers)
    try:
        with opener.open(request, timeout=25) as response:
            raw = response.read().decode("utf-8", "replace")
            return response.status, raw
    except urllib.error.HTTPError as error:
        raw = error.read().decode("utf-8", "replace")
        return error.code, raw


def wait_for_health(opener, base, seconds=120):
    deadline = time.time() + seconds
    last = None
    while time.time() < deadline:
        try:
            # 任何 HTTP 响应都说明端口在监听；401 恰恰证明鉴权链已生效
            status, body = call(opener, http.cookiejar.CookieJar(), "GET", base + "/api/v1/health")
            last = (status, body[:120])
            if isinstance(status, int):
                return last
        except Exception as exc:  # 启动期连接被拒是常态
            last = ("exception", str(exc)[:120])
        time.sleep(2)
    raise SystemExit("BLOCKED 后端健康检查超时：%s" % (last,))


def prime_csrf(opener, jar, base):
    """新 cookie jar 里没有 XSRF-TOKEN，直接 POST 会被 CsrfFilter 判 403 CSRF_INVALID。"""
    call(opener, jar, "GET", base + "/api/v1/auth/csrf")
    return csrf_of(jar)


def unwrap(raw):
    try:
        payload = json.loads(raw) if raw.strip().startswith(("{", "[")) else {}
    except json.JSONDecodeError:
        payload = {}
    if isinstance(payload, dict):
        data = payload.get("data")
        if isinstance(data, dict):
            return data
        if isinstance(data, list):
            return {"content": data}
        return payload
    return {}


def run_check(results, opener, jar, base, method, path, expected, note, assertion=None):
    status, raw = call(opener, jar, method, base + path)
    payload = unwrap(raw)
    ok, detail = (True, note) if assertion is None else assertion(payload)
    verdict = "PASS" if (status == expected and ok) else "FAIL"
    results.append({"check": "%s %s" % (method, path), "expect": expected, "actual": status,
                    "note": detail, "body": raw[:200], "verdict": verdict})
    return payload


def login(opener, jar, base, username, candidates):
    """按候选口令依次登录：改密之后的重跑只有轮换口令可用。"""
    status, body = None, ""
    for candidate in candidates:
        if not candidate:
            continue
        prime_csrf(opener, jar, base)
        status, body = call(opener, jar, "POST", base + "/api/v1/auth/login",
                            {"username": username, "password": candidate}, form=True)
        if status == 200:
            return status, body, candidate
    return status, body, None


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:8080")
    parser.add_argument("--username", required=True)
    parser.add_argument("--password-env", default="OBS_E2E_ADMIN_PASSWORD")
    parser.add_argument("--rotated-password-env", default="OBS_E2E_ADMIN_ROTATED_PASSWORD")
    parser.add_argument("--out", default="tmp/test/b1-http-verification.json")
    args = parser.parse_args()

    password = os.environ.get(args.password_env)
    if not password:
        print("BLOCKED 环境变量 %s 未设置，不能凭空登录" % args.password_env)
        return 2

    opener, jar = build_opener()
    wait_for_health(opener, args.base)

    # 先撞一次未鉴权，确认 401 是真的（不是被前端藏起来）
    anon, anon_body = call(build_opener()[0], http.cookiejar.CookieJar(), "GET", args.base + "/api/v1/logs")
    results = [{"check": "anonymous logs request is refused", "expect": "401",
                "actual": anon, "body": anon_body[:160],
                "verdict": "PASS" if anon == 401 else "FAIL"}]

    rotated = os.environ.get(args.rotated_password_env)
    login_status, login_body, used_password = login(
        opener, jar, args.base, args.username, [password, rotated])
    results.append({"check": "bootstrap admin can log in", "expect": "200", "actual": login_status,
                    "body": login_body[:200], "verdict": "PASS" if login_status == 200 else "FAIL"})
    if login_status != 200:
        return finish(results, args.out, 2)

    # 首次登录的引导账号带 mustChangePassword，MustChangePasswordFilter 会挡住所有数据接口。
    # 这是设计门禁而不是缺陷，所以先把它钉成一条断言，再完成改密后才是可读状态。
    me_status, me_body = call(opener, jar, "GET", args.base + "/api/v1/auth/me")
    must_change = bool(unwrap(me_body).get("mustChangePassword"))
    if must_change:
        run_check(results, opener, jar, args.base, "GET", "/api/v1/logs?page=0&size=1", 403,
                  "未改口令的引导账号不得读到数据（MustChangePasswordFilter）")
        if not rotated:
            print("BLOCKED 该账号要求首次改密，但未设置 %s，无法进入可读状态"
                  % args.rotated_password_env)
            return finish(results, args.out, 2)
        change_status, change_body = call(
            opener, jar, "POST", args.base + "/api/v1/auth/change-password",
            {"oldPassword": used_password, "newPassword": rotated})
        results.append({"check": "POST /api/v1/auth/change-password", "expect": 200,
                        "actual": change_status, "body": change_body[:200],
                        "note": "改密会失效旧会话，成功后必须重新登录",
                        "verdict": "PASS" if change_status == 200 else "FAIL"})
        if change_status != 200:
            return finish(results, args.out, 2)
        opener, jar = build_opener()
        relogin_status, relogin_body, _ = login(opener, jar, args.base, args.username, [rotated])
        results.append({"check": "re-login with rotated password", "expect": "200",
                        "actual": relogin_status, "body": relogin_body[:200],
                        "verdict": "PASS" if relogin_status == 200 else "FAIL"})
        if relogin_status != 200:
            return finish(results, args.out, 2)
        me_status, me_body = call(opener, jar, "GET", args.base + "/api/v1/auth/me")
        results.append({"check": "GET /api/v1/auth/me after change", "expect": "200",
                        "actual": me_status,
                        "body": me_body[:200],
                        "note": "改密后 mustChangePassword 必须为 false",
                        "verdict": "PASS" if me_status == 200
                        and not bool(unwrap(me_body).get("mustChangePassword")) else "FAIL"})

    def page_shape(payload):
        systems = payload.get("applied_systems")
        if not isinstance(systems, list):
            return False, "响应缺少 applied_systems 数组，调用方无法判断读了哪些系统"
        rows = payload.get("content") or payload.get("rows") or []
        missing = [row for row in rows if isinstance(row, dict) and not row.get("systemKey")]
        if missing:
            return False, "列表行必须自带 system_key（发现 %d 行缺失）" % len(missing)
        return True, "applied_systems=%s，行数=%d，逐行 system_key 齐备" % (systems, len(rows))

    run_check(results, opener, jar, args.base, "GET", "/api/v1/logs?page=0&size=5", 200,
              "日志列表可读且回显授权范围", page_shape)
    run_check(results, opener, jar, args.base, "GET", "/api/v1/traces?page=0&size=5", 200,
              "链路列表可读且回显授权范围", page_shape)
    run_check(results, opener, jar, args.base, "GET", "/api/v1/sessions?page=0&size=5", 200,
              "会话列表可读且回显授权范围", page_shape)
    run_check(results, opener, jar, args.base, "GET", "/api/v1/metrics/catalog?page=0&size=3", 200,
              "指标目录可读")
    run_check(results, opener, jar, args.base, "GET", "/api/v1/logs?systemKey=ghost-system", 403,
              "越权 systemKey 必须是真实 HTTP 403，不是 200 错误体")
    run_check(results, opener, jar, args.base, "GET", "/api/v1/traces?systemKey=ghost-system", 403,
              "链路列表越权 systemKey 必须是真实 HTTP 403")
    run_check(results, opener, jar, args.base, "GET", "/api/v1/sessions?systemKey=ghost-system", 403,
              "会话列表越权 systemKey 必须是真实 HTTP 403")
    run_check(results, opener, jar, args.base, "GET",
              "/api/v1/traces/00000000000000000000000000000000", 404,
              "未知 trace 详情必须是真实 HTTP 404")
    run_check(results, opener, jar, args.base, "GET",
              "/api/v1/sessions/definitely-not-a-session", 404,
              "未知会话详情必须是真实 HTTP 404（与越权同形，不泄露存在性）")

    return finish(results, args.out, 0)


def finish(results, out_path, exit_code):
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as handle:
        json.dump(results, handle, ensure_ascii=False, indent=1)
    failures = [row for row in results if row["verdict"] != "PASS"]
    for row in results:
        print("%-5s %-58s expect=%-4s actual=%-4s %s"
              % (row["verdict"], row["check"][:58], row["expect"], row["actual"], row.get("note", "")))
    print("合计 %d 项，失败 %d 项；证据：%s" % (len(results), len(failures), out_path))
    return 1 if failures else exit_code


if __name__ == "__main__":
    sys.exit(main())
