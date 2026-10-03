#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""B1 多租户真实链路验证：用上游 OTLP/会话事件协议写入两个系统，再用受限账号读回。

组件级绿灯不算 E2E：这里只走真实 HTTP 进程，断言的是"跨系统数据到底漏不漏"。
覆盖口径 R-41 / 不变式 I-14：列表回显 applied_systems 且逐行带 system_key；
详情对越权与不存在同形 404；显式越权 systemKey 走真实 403。

用法（凭据只走环境变量，不入库）：先起后端并带 OBS_INGEST_TOKEN，再
    python -X utf8 test/observability/b1_multi_tenant_verification.py \\
        --base http://127.0.0.1:8099 --username e2e-admin
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from b1_http_verification import (  # noqa: E402
    build_opener, call, csrf_of, login, prime_csrf, unwrap, wait_for_health,
)

LC_PRODUCER = "credit-mall-lc-agent"   # 目录登记的生产者 -> system_key credit-mall-lc
OJ_PRODUCER = "jiuwenclaw"             # 目录登记的生产者 -> system_key jiuwenclaw
LC_SYSTEM = "credit-mall-lc"
OJ_SYSTEM = "jiuwenclaw"


def machine_post(base, token, path, payload):
    request = urllib.request.Request(
        base + path, data=json.dumps(payload).encode("utf-8"), method="POST",
        headers={"Content-Type": "application/json", "Accept": "application/json",
                 "Authorization": "Bearer " + token})
    try:
        with urllib.request.urlopen(request, timeout=25) as response:
            return response.status, response.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode("utf-8", "replace")


def otlp_logs(producer, message):
    nano = str(int(time.time() * 1_000_000_000))
    return {
        "resourceLogs": [{
            "resource": {"attributes": [
                {"key": "service.name", "value": {"stringValue": producer}}]},
            "scopeLogs": [{
                "scope": {"name": "obs-b1-e2e"},
                "logRecords": [{
                    "timeUnixNano": nano,
                    "observedTimeUnixNano": nano,
                    "severityText": "ERROR",
                    "severityNumber": "ERROR",
                    "body": {"stringValue": message},
                    "attributes": []}]}]}]}


def otlp_traces(producer, trace_id, session_id):
    nano = int(time.time() * 1_000_000_000)
    return {
        "resourceSpans": [{
            "resource": {"attributes": [
                {"key": "service.name", "value": {"stringValue": producer}}]},
            "scopeSpans": [{
                "scope": {"name": "obs-b1-e2e"},
                "spans": [{
                    "traceId": trace_id,
                    "spanId": trace_id[:16],
                    # 列表只列业务 trace：operation_name 必须命中业务名单（L0* 等），
                    # 否则详情可读而列表为空，逐行 systemKey 断言会空转。
                    "name": "L0-DomainRouter",
                    "kind": 2,
                    "startTimeUnixNano": str(nano),
                    "endTimeUnixNano": str(nano + 120_000_000),
                    "status": {"code": 1},
                    "attributes": [
                        {"key": "obs.session.id", "value": {"stringValue": session_id}},
                        {"key": "gen_ai.agent.name", "value": {"stringValue": producer}}]}]}]}]}


def session_event(producer, session_id, marker, trace_id):
    return {
        "schema_version": "1.0",
        "event_id": "evt-" + marker,
        "event_type": "TURN_COMPLETED",
        "occurred_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "producer": producer,
        "session_id": session_id,
        "turn_id": "turn-" + marker,
        "sequence": 1,
        "trace_id": trace_id,
        "graph_run_id": "grun-" + marker,
        "graph_id": "bank.transfer",
        "status": "COMPLETED",
        "safe_projection": {
            "input_summary": "B1 多租户回读探针 " + marker,
            "output_summary": "转账完成",
            "intent": "transfer",
            "duration_ms": 320,
            "tokens": 88}}


def ensure_readable(base, username, password, rotated, results, label):
    """登录并按需完成强制改密，返回可读会话。"""
    opener, jar = build_opener()
    status, body, used = login(opener, jar, base, username, [password, rotated])
    if status != 200:
        results.append({"check": label + " login", "expect": "200", "actual": status,
                        "body": body[:200], "verdict": "FAIL"})
        return None, None
    me_status, me_body = call(opener, jar, "GET", base + "/api/v1/auth/me")
    if bool(unwrap(me_body).get("mustChangePassword")):
        change_status, change_body = call(
            opener, jar, "POST", base + "/api/v1/auth/change-password",
            {"oldPassword": used, "newPassword": rotated})
        if change_status != 200:
            results.append({"check": label + " password gate", "expect": "200",
                            "actual": change_status, "body": change_body[:200],
                            "verdict": "FAIL"})
            return None, None
        opener, jar = build_opener()
        status, body, _ = login(opener, jar, base, username, [rotated])
        if status != 200:
            results.append({"check": label + " re-login", "expect": "200", "actual": status,
                            "body": body[:200], "verdict": "FAIL"})
            return None, None
    return opener, jar


def add(results, check, expected, actual, note, ok=True, body=""):
    results.append({"check": check, "expect": expected, "actual": actual, "note": note,
                    "body": body[:180], "verdict": "PASS" if ok else "FAIL"})


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:8099")
    parser.add_argument("--username", required=True)
    parser.add_argument("--password-env", default="OBS_E2E_ADMIN_PASSWORD")
    parser.add_argument("--rotated-password-env", default="OBS_E2E_ADMIN_ROTATED_PASSWORD")
    parser.add_argument("--ingest-token-env", default="OBS_INGEST_TOKEN")
    parser.add_argument("--tenant-password-env", default="OBS_E2E_TENANT_PASSWORD")
    parser.add_argument("--tenant-username", default="e2e-lc-only")
    parser.add_argument("--out", default="tmp/test/b1-multi-tenant.json")
    args = parser.parse_args()

    admin_pw = os.environ.get(args.password_env)
    rotated = os.environ.get(args.rotated_password_env)
    token = os.environ.get(args.ingest_token_env)
    tenant_pw = os.environ.get(args.tenant_password_env)
    missing = [name for name, value in [
        (args.password_env, admin_pw), (args.ingest_token_env, token),
        (args.tenant_password_env, tenant_pw)] if not value]
    if missing:
        print("BLOCKED 缺少环境变量：%s（凭据不入库，不能凭空造）" % ", ".join(missing))
        return 2
    tenant_rotated = tenant_pw + "-rot"

    marker = "%08x%08x" % (os.getpid() & 0xFFFFFFFF, int(time.time()) & 0xFFFFFFFF)
    lc_trace = (marker + "0" * 32)[:32]
    oj_trace = ("f" + marker + "0" * 31)[:32]
    lc_session = "b1-e2e-lc-" + marker[:8]
    oj_session = "b1-e2e-oj-" + marker[:8]

    opener_jar_probe = build_opener()
    wait_for_health(opener_jar_probe[0], args.base)
    results = []

    # 1) 真实上游协议写入两个系统
    for path, payload, label in [
            ("/v1/logs", otlp_logs(LC_PRODUCER, "积分商城下单失败 LC-E2E-" + marker), "OTLP logs credit-mall"),
            ("/v1/logs", otlp_logs(OJ_PRODUCER, "openJiuwen 会话异常 OJ-E2E-" + marker), "OTLP logs jiuwenclaw"),
            ("/v1/traces", otlp_traces(LC_PRODUCER, lc_trace, lc_session), "OTLP traces credit-mall"),
            ("/v1/traces", otlp_traces(OJ_PRODUCER, oj_trace, oj_session), "OTLP traces jiuwenclaw")]:
        status, body = machine_post(args.base, token, path, json.loads(json.dumps(payload)))
        parsed = unwrap(body).get("parsed", 0)
        add(results, "ingest " + label, 200, status,
            "机器写入必须 200 且 parsed>0（parsed=%s）" % parsed,
            ok=status == 200 and int(parsed or 0) > 0, body=body)

    for producer, session_id, tag, trace_id in [
            (LC_PRODUCER, lc_session, "lc", lc_trace), (OJ_PRODUCER, oj_session, "oj", oj_trace)]:
        status, body = machine_post(args.base, token, "/api/v1/sessions/events",
                                    session_event(producer, session_id, tag + marker[:6], trace_id))
        accepted = str(unwrap(body).get("ingest_status", "")).upper()
        add(results, "ingest session event " + tag, 202, status,
            "复合身份写入口按合同回 202 ACCEPTED（实际 %s）" % (accepted or "-"),
            ok=status == 202 and accepted == "ACCEPTED", body=body)

    # 1b) 两个系统撞同一个 session_id（OJ-IDENT-01，P0）：读写都必须按复合身份而不是裸 id
    shared_session = "b1-e2e-shared-" + marker[:8]
    for producer, tag, trace_id in [(LC_PRODUCER, "lc", lc_trace), (OJ_PRODUCER, "oj", oj_trace)]:
        event = session_event(producer, shared_session, "sh" + tag + marker[:6], trace_id)
        event["safe_projection"]["input_summary"] = "撞号会话探针 " + tag
        status, body = machine_post(args.base, token, "/api/v1/sessions/events", event)
        add(results, "ingest colliding session event " + tag, 202, status,
            "同一 session_id 允许两个系统各自持有一行（唯一键是复合身份）",
            ok=status == 202, body=body)

    # 2) 管理员（授权全集）读回
    admin_opener, admin_jar = ensure_readable(args.base, args.username, admin_pw, rotated,
                                              results, "admin")
    if admin_opener is None:
        return finish(results, args.out, 2)

    status, body = call(admin_opener, admin_jar, "GET", args.base + "/api/v1/logs?page=0&size=50")
    page = unwrap(body)
    systems = {row.get("systemKey") for row in page.get("content", []) if isinstance(row, dict)}
    add(results, "admin sees both systems in logs", 200, status,
        "授权全集应同时看到 %s 与 %s，实际行内 systemKey=%s" % (LC_SYSTEM, OJ_SYSTEM, sorted(systems)),
        ok=status == 200 and {LC_SYSTEM, OJ_SYSTEM}.issubset(systems), body=body)

    # 3) 建受限账号：VIEWER + 只授权 credit-mall-lc
    status, body = call(admin_opener, admin_jar, "POST", args.base + "/api/v1/security/users",
                        {"username": args.tenant_username, "displayName": args.tenant_username,
                         "password": tenant_pw, "roles": ["VIEWER"]})
    created = unwrap(body)
    tenant_id = created.get("id")
    tenant_version = created.get("version")
    must_change = True
    if not tenant_id:
        # 重跑可复现：账号已在持久化文件库里存在，就按名字取回并重置口令
        lookup, lookup_body = call(admin_opener, admin_jar, "GET", args.base
                                   + "/api/v1/security/users?page=0&size=20&username="
                                   + urllib.parse.quote(args.tenant_username))
        rows = [row for row in unwrap(lookup_body).get("content", [])
                if isinstance(row, dict) and row.get("username") == args.tenant_username]
        if rows:
            tenant_id = rows[0].get("id")
            tenant_version = rows[0].get("version")
            reset_status, reset_body = call(
                admin_opener, admin_jar, "POST",
                args.base + "/api/v1/security/users/%s/reset-password" % tenant_id,
                {"temporaryPassword": tenant_pw, "version": tenant_version})
            must_change = reset_status == 200
            add(results, "reuse restricted VIEWER", 200, reset_status,
                "重跑时改为复用既有账号并重置临时口令（id=%s）" % tenant_id,
                ok=reset_status == 200, body=reset_body)
    add(results, "create restricted VIEWER", 200, status,
        "受限账号创建（id=%s）" % tenant_id, ok=bool(tenant_id), body=body)
    if not tenant_id:
        return finish(results, args.out, 2)

    # Zero scope is a refusal even for an authenticated VIEWER. Clear only this test account's grants.
    scope_status, scope_body = call(admin_opener, admin_jar, "GET", args.base
                                   + "/api/v1/admin/system-scope?userId=%s" % tenant_id)
    for key in unwrap(scope_body).get("systemKeys") or []:
        call(admin_opener, admin_jar, "DELETE", args.base + "/api/v1/admin/system-scope?userId=%s&systemKey=%s"
             % (tenant_id, urllib.parse.quote(key)))
    tenant_opener, tenant_jar = ensure_readable(args.base, args.tenant_username, tenant_pw,
                                               tenant_rotated, results, "tenant")
    if tenant_opener is None:
        return finish(results, args.out, 2)
    status, body = call(tenant_opener, tenant_jar, "GET", args.base + "/api/v1/metrics/query?metricId=RUN-005")
    add(results, "authenticated zero scope refused", 403, status,
        "零授权不是测量为零，必须 HTTP 403", ok=status == 403, body=body)

    status, body = call(admin_opener, admin_jar, "POST", args.base + "/api/v1/admin/system-scope",
                        {"userId": tenant_id, "systemKey": LC_SYSTEM})
    granted = unwrap(body).get("systemKeys")
    add(results, "grant only one system", 200, status,
        "授权集合回显（期望只有 %s）：实际 %s" % (LC_SYSTEM, granted),
        ok=status == 200 and list(granted or []) == [LC_SYSTEM], body=body)

    status, body = call(tenant_opener, tenant_jar, "GET", args.base + "/api/v1/auth/me")
    me = unwrap(body)
    add(results, "me readable system projection", 200, status,
        "me 只回当前授权目录交集与 SHA256 revision",
        ok=status == 200 and me.get("readableSystemKeys") == [LC_SYSTEM]
        and len(me.get("systemScopeRevision") or "") == 64, body=body)
    status, body = call(tenant_opener, tenant_jar, "POST", args.base + "/api/v1/metrics/query/batch",
                        {"metricIds": ["RUN-005"], "systemKey": LC_SYSTEM})
    envelope = json.loads(body)
    add(results, "batch explicit scope narrowing", 200, status,
        "每项查询与 meta.applied_systems 必须收窄",
        ok=status == 200 and envelope.get("meta", {}).get("applied_systems") == [LC_SYSTEM], body=body)
    status, body = call(tenant_opener, tenant_jar, "POST", args.base + "/api/v1/metrics/query/batch",
                        {"metricIds": ["RUN-005"], "systemKey": OJ_SYSTEM})
    add(results, "batch ungranted scope refused", 403, status,
        "body 参数只能收窄，越权必须 HTTP 403", ok=status == 403, body=body)

    # 4) 跨系统不可见：这是 I-14 的核心断言
    status, body = call(tenant_opener, tenant_jar, "GET", args.base + "/api/v1/logs?page=0&size=50")
    page = unwrap(body)
    applied = page.get("applied_systems")
    leaked = [row.get("systemKey") for row in page.get("content", [])
              if isinstance(row, dict) and row.get("systemKey") == OJ_SYSTEM]
    add(results, "restricted logs applied_systems", 200, status,
        "applied_systems 必须恰为授权集合，实际 %s" % (applied,),
        ok=status == 200 and list(applied or []) == [LC_SYSTEM], body=body)
    add(results, "restricted logs leak-free", 0, len(leaked),
        "不得出现未授权系统的日志行（不变式 I-14）", ok=not leaked)

    status, body = call(tenant_opener, tenant_jar, "GET",
                        args.base + "/api/v1/logs?systemKey=" + OJ_SYSTEM + "&page=0&size=10")
    add(results, "restricted explicit ungranted systemKey", 403, status,
        "显式请求未授权系统必须是真实 HTTP 403", ok=status == 403, body=body)

    for label, path, owned, ok_code in [
            ("trace", "/api/v1/traces/" + oj_trace, "foreign", 404),
            ("trace", "/api/v1/traces/" + lc_trace, "own", 200),
            ("session", "/api/v1/sessions/" + oj_session, "foreign", 404),
            ("session", "/api/v1/sessions/" + lc_session, "own", 200)]:
        status, body = call(tenant_opener, tenant_jar, "GET", args.base + path)
        expect = ok_code
        add(results, "restricted %s detail (%s)" % (label, owned), expect, status,
            "越权详情与不存在同形 404，自有对象 200",
            ok=status == expect, body=body)

    status, body = call(tenant_opener, tenant_jar, "GET",
                        args.base + "/api/v1/sessions?page=0&size=50")
    page = unwrap(body)
    applied = page.get("applied_systems")
    sessions = {row.get("systemKey") for row in page.get("content", []) if isinstance(row, dict)}
    add(results, "restricted sessions scoped", 200, status,
        "会话列表 applied_systems=%s，行内 systemKey=%s" % (applied, sorted(sessions)),
        ok=status == 200 and list(applied or []) == [LC_SYSTEM] and OJ_SYSTEM not in sessions,
        body=body)

    # 5) 撞号会话：管理员看到两行（各自系统），受限账号只读得到自己那一套轮次
    status, body = call(admin_opener, admin_jar, "GET",
                        args.base + "/api/v1/sessions?page=0&size=100")
    rows = [row for row in unwrap(body).get("content", [])
            if isinstance(row, dict) and row.get("sessionId") == shared_session]
    add(results, "collision kept as two identities", 2, len(rows),
        "同一裸 session_id 在两个系统下各存一行（复合身份没被折叠），行内 systemKey=%s"
        % sorted(str(row.get("systemKey")) for row in rows),
        ok=len(rows) == 2, body=body)

    status, body = call(tenant_opener, tenant_jar, "GET",
                        args.base + "/api/v1/sessions/" + shared_session)
    detail = unwrap(body)
    turns = detail.get("turns") or []
    add(results, "restricted reads only own turns of collision", 200, status,
        "详情必须按复合身份取轮次：systemKey=%s，轮次数=%d（期望 1，不混入他系统轮次）"
        % (detail.get("systemKey"), len(turns)),
        ok=status == 200 and detail.get("systemKey") == LC_SYSTEM and len(turns) == 1,
        body=body)

    return finish(results, args.out, 0)


def finish(results, out_path, exit_code):
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as handle:
        json.dump(results, handle, ensure_ascii=False, indent=1)
    failures = [row for row in results if row["verdict"] != "PASS"]
    for row in results:
        print("%-5s %-46s expect=%-5s actual=%-5s %s"
              % (row["verdict"], row["check"][:46], row["expect"], row["actual"], row.get("note", "")))
    print("合计 %d 项，失败 %d 项；证据：%s" % (len(results), len(failures), out_path))
    return 1 if failures else exit_code


if __name__ == "__main__":
    sys.exit(main())
