#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""四场景 × 四信号矩阵（指标 / 会话 / Trace / 日志）。

输入：一次或多次 P05 窗口运行的 artifacts/<execId>/scenario-*.json（驱动原件，只读不改写）。
做法：从场景原件取同轮关联键（session_id / turn_id / request_id / trace_id / trace_sampled / event_seq），
再逐场景向观测平台查询四类信号；平台不可用时按原件里的 platformQuery 落 NOT_RUN，不补结论。

对外状态（用户口径）与内部采集状态一一映射，两者都保留：

  PASS           ← FOUND          平台查询成功，载体存在且内容非空
  PARTIAL        ← MISSING        载体应存在，但本轮查不到或不可唯一读取（空结果 / HTTP 404 / 409）
  MISSING_SOURCE ← MISSING_SOURCE 该信号无源头：原件缺关联键，或指标字典/指标状态表明载体未产出
  NOT_RUN        ← NOT_RUN        未执行查询；reasonCode 区分 no_platform_auth / no_scenario_binding / chain_excluded
  BLOCKED        ← ERROR          查询异常：HTTP 4xx(非401/403)/5xx、非 ApiResponse 信封、非预期响应

reasonCode 取值固定：signal_present / carrier_empty / carrier_not_found_404 /
ambiguous_correlation_key / no_correlation_key / no_metric_source / no_scenario_window /
no_platform_auth / no_scenario_binding / chain_excluded / platform_error / branch_not_reached

已知缺口固定登记，不因本轮查询结果被抹掉：
  gateway_write = NOT_RUN / chain-excluded
  attempt_id    = MISSING_SOURCE / local_identity
  model_stream_end = MISSING_SOURCE / external_model
  真实 Ctrl-C   = NOT_RUN

用法::

    # 离线（平台已回收）：只用现成 run 原件，不重新开窗、不重跑
    python test/observability/p05_four_signal_matrix.py \
        --run tmp/test/p05-sse-window-r6-1107-r2 \
        --purchase-run tmp/test/p05-sse-window-r8-1107-r2 \
        --offline \
        --out docs/tests/observability/evidence/p05-four-signal-matrix-20261107

    # 在线（平台可达）：真实查询四信号
    python test/observability/p05_four_signal_matrix.py \
        --run tmp/test/p05-sse-.../ --platform-url http://127.0.0.1:19080 \
        --out tmp/test/p05-sse-.../matrix

口令只从本机 gitignore 账号库读取，不打印、不落盘。
"""

from __future__ import annotations

import argparse
import datetime
import http.cookiejar
import json
import os
import pathlib
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter

CSRF_HEADER = "X-XSRF-TOKEN"

PUBLIC_STATUS = {
    "FOUND": "PASS",
    "MISSING": "PARTIAL",
    "MISSING_SOURCE": "MISSING_SOURCE",
    "NOT_RUN": "NOT_RUN",
    "ERROR": "BLOCKED",
}

STATUS_DEFINITIONS = {
    "PASS": "平台查询成功，载体存在且内容非空（原 FOUND）",
    "PARTIAL": "载体应存在，但本轮查不到或不可唯一读取：空结果 / HTTP 404 / HTTP 409（原 MISSING）",
    "MISSING_SOURCE": "该信号无源头：原件缺关联键，或指标字典/指标状态表明载体未产出",
    "NOT_RUN": "未执行查询；reasonCode 区分 no_platform_auth / no_scenario_binding / chain_excluded",
    "BLOCKED": "查询异常：HTTP 4xx（非 401/403）/ 5xx、非 ApiResponse 信封、非预期响应（原 ERROR）",
}

LAYER_DEFINITIONS = {
    "platform": "平台页/API 查询：登录、鉴权、按场景取数",
    "local": "本机工件：场景原件、requestBinding、日志文件、身份键",
    "component": "collector / 业务进程就绪与探针（只证组件健康，不证信号已产出）",
}

REASON_CODES = {
    "signal_present": "该层查询成功且内容非空",
    "request_binding_bound": "requestBinding=BOUND 且六个身份键齐全（本机结论）",
    "identifier_only": "本机只有关联键/采样标记，没有信号内容原件",
    "session_bound_no_turn_binding": "日志可按 sessionId 归窗，但缺 turn_id/trace_id（trace 列为 default_trace_id）",
    "no_scenario_bound_log": "该轮时间窗内没有带 sessionId 的日志行",
    "collector_metrics_200_no_scenario_scrape": "窗口内 collector /metrics 有过 200，但没有按场景取数",
    "collector_delta_observed": "窗口内 collector 流水线计数有增量（只证流水线计数，不证业务指标）",
    "zero_delta": "窗口内 collector 计数器无增量",
    "metrics_scrape_failed": "场景前后 /metrics 抓取失败，无法求差",
    "turn_bound_log_observed": "窗口内日志有 p05.turn 行，按 turn_id 归窗（适配器自打身份日志）",
    "no_scenario_metric_source": "本机无场景级指标原件",
    "component_healthy": "进程就绪且探针 200（不等于信号已产出）",
    "component_unavailable": "进程未就绪或探针失败",
    "no_platform_auth": "平台未登录/未鉴权，未执行平台查询",
    "no_scenario_binding": "该场景 requestBinding 不成立，无法按场景查平台",
    "carrier_empty": "平台返回成功但载体为空",
    "carrier_not_found_404": "平台返回 404",
    "ambiguous_correlation_key": "平台返回 409 多命中",
    "no_correlation_key": "原件缺关联键",
    "platform_error": "平台查询异常",
    "chain_excluded": "链路排除",
    "branch_not_reached": "分支未到达",
    "not_exercised": "未执行",
}

AUTH_HTTP = {401, 403}
EMPTY_SOURCE_STATES = {"WAITING_SOURCE", "NOT_IMPLEMENTED", "UNAVAILABLE"}

KNOWN_GAPS = {
    "gateway_write": {"status": "NOT_RUN", "reasonCode": "chain-excluded",
                      "class": "chain-excluded",
                      "reason": "UI 直连 18411，本轮链上无 gateway"},
    "attempt_id": {"status": "MISSING_SOURCE", "reasonCode": "no_correlation_key",
                   "class": "local_identity",
                   "reason": "attempt_id=null 时 journal 不导出尝试行"},
    "model_stream_end": {"status": "MISSING_SOURCE", "reasonCode": "no_correlation_key",
                         "class": "external_model",
                         "reason": "适配器无模型流结束时序来源"},
    "real_ctrl_c": {"status": "NOT_RUN", "reasonCode": "not_exercised",
                    "reason": "本轮未执行真实 Ctrl-C"},
    "carrier_metrics": {"status": "MISSING_SOURCE", "reasonCode": "no_scenario_metric_source",
                        "class": "carrier_scope",
                        "reason": "载体只发 Trace（ObservedGraphTracer 的 span exporter），无 Meter 埋点；"
                                  "指标 local 的增量只代表 collector 流水线计数，不代表平台业务指标已产出"},
    "metrics_local_pass_scope": {"status": "PARTIAL", "reasonCode": "collector_delta_observed",
                                 "class": "scope_limit",
                                 "reason": "指标 local 的 PASS 只代表「collector 流水线计数有增量」，"
                                           "不代表平台业务指标已产出；归属仅按场景时间窗求差，"
                                           "不是 requestId 标签归属（otelcol 计数器无 request 标签）"},
    "negative_control_log_identity": {"status": "MISSING_SOURCE", "reasonCode": "no_scenario_bound_log",
                                      "class": "dual_cause_historical",
                                      "reason": "r6（改前）：负控走 agent/chat 分支、无 Pregel 执行，"
                                                "上游 graph logger 不产生 sessionId 行；且适配器原先不打身份日志。"
                                                "两项叠加才出现 0 行带 sessionId，不是单因 MISSING_SOURCE；"
                                                "改后由控制器 p05.turn 行补 turn 级绑定"},
}


def build_opener():
    jar = http.cookiejar.CookieJar()
    return urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar)), jar


def csrf_of(jar):
    for cookie in jar:
        if cookie.name in ("XSRF-TOKEN", "XSRF_TOKEN", "_csrf"):
            return cookie.value
    return None


def call(opener, jar, method, url, body=None, form=False, timeout=60):
    headers = {"Accept": "application/json"}
    token = csrf_of(jar)
    if token:
        headers[CSRF_HEADER] = token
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
        with opener.open(request, timeout=timeout) as response:
            return response.status, response.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode("utf-8", "replace")
    except OSError as exc:
        return 0, f"transport-error: {type(exc).__name__}: {exc}"


def api_payload(raw):
    """Decode an ApiResponse envelope: (code, message, data, meta). code None = non-JSON."""
    try:
        payload = json.loads(raw) if raw.strip().startswith(("{", "[")) else None
    except json.JSONDecodeError:
        return None, "non-json", None, None
    if isinstance(payload, list):
        return 0, "ok", payload, None
    if isinstance(payload, dict):
        if "code" in payload:
            return payload.get("code"), payload.get("message"), payload.get("data"), payload.get("meta")
        return 0, "ok", payload, None
    return None, "non-json", None, None


def abbreviate(raw, limit=120):
    text = (raw or "").replace("\n", " ").strip()
    return text[:limit]


def http_verdict(status, raw):
    """Map transport/HTTP/API-envelope failures onto (rawStatus, reason, reasonCode)."""
    if status == 0:
        return "NOT_RUN", f"平台不可达（{abbreviate(raw)}）", "no_platform_auth"
    if status in AUTH_HTTP:
        return "NOT_RUN", f"鉴权失败 HTTP {status}", "no_platform_auth"
    if status == 404:
        return "MISSING", "HTTP 404：不存在或越权同文案，本轮未读到", "carrier_not_found_404"
    if status == 409:
        return "MISSING", "HTTP 409：多命中，无法唯一读取（AMBIGUOUS_SESSION_ID）", "ambiguous_correlation_key"
    if status >= 500:
        return "ERROR", f"HTTP {status}: {abbreviate(raw)}", "platform_error"
    if status == 200:
        code, message, _, _ = api_payload(raw)
        if code is None:
            return "ERROR", f"HTTP 200 但非 ApiResponse 信封：{abbreviate(raw)}", "platform_error"
        if code != 0:
            return "ERROR", f"HTTP 200 / ApiResponse code={code}: {message}", "platform_error"
        return None, "", ""
    return "ERROR", f"HTTP {status}: {abbreviate(raw)}", "platform_error"


def read_account_password(repo_root: pathlib.Path, username: str) -> str:
    path = repo_root / "tmp/test/jiuwen-manual-durable/accounts.local.txt"
    if not path.exists():
        return ""
    sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[2] / 'scripts/observability'))
    try:
        from private_local_file import require_private
    finally:
        sys.path.pop(0)
    require_private(path)
    for line in path.read_text(encoding="utf-8-sig", errors="replace").splitlines():
        cols = re.split(r"\s{2,}|\t", line.strip())
        if len(cols) >= 3 and cols[0] == username:
            return cols[2].strip()
    return ""


def do_login(opener, jar, base, username, password):
    status, raw = call(opener, jar, "GET", base + "/api/v1/auth/csrf")
    if status != 200:
        return status, raw, None
    status, raw = call(opener, jar, "POST", base + "/api/v1/auth/login",
                       {"username": username, "password": password}, form=True)
    code, message, data, _ = api_payload(raw)
    if status != 200 or code != 0:
        return status, raw, None
    call(opener, jar, "GET", base + "/api/v1/auth/csrf")
    return status, raw, data if isinstance(data, dict) else {}


def login(base, repo_root, username, password):
    """登录；bootstrap 管理员 mustChangePassword=true 时平台会 403 拦全部读口，先改密再重登。"""
    opener, jar = build_opener()
    if not password:
        password = read_account_password(repo_root, username)
    if not password:
        return opener, jar, {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                             "reason": f"{username} 无可用口令"}
    status, raw, user = do_login(opener, jar, base, username, password)
    if user is None:
        return opener, jar, {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                             "reason": f"登录失败 HTTP {status}（{username}）"}
    changed = False
    if user.get("mustChangePassword"):
        # 平台 MustChangePasswordFilter 对全部 /api/v1/ 读口返回 403；
        # 改密是唯一放行路径，改密后会话失效，必须用新口令重登。
        replacement = os.environ.get("OBS_P05_NEW_PASSWORD", "")
        if not replacement.strip() or replacement == password:
            return opener, jar, {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                                 "reason": "首次登录需要通过 OBS_P05_NEW_PASSWORD 指定不同的新口令，未执行改密"}
        status, raw = call(opener, jar, "POST", base + "/api/v1/auth/change-password",
                           {"oldPassword": password, "newPassword": replacement})
        code, message, _, _ = api_payload(raw)
        if status != 200 or code != 0:
            return opener, jar, {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                                 "reason": f"mustChangePassword=true 且自动改密失败 HTTP {status} code={code}"}
        changed = True
        opener, jar = build_opener()
        status, raw, user = do_login(opener, jar, base, username, replacement)
        if user is None:
            return opener, jar, {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                                 "reason": f"改密后重登失败 HTTP {status}（{username}）"}
    return opener, jar, {"status": "FOUND", "reasonCode": "signal_present", "user": username,
                         "passwordPrinted": False,
                         "passwordChanged": changed,
                         "userId": user.get("id") if isinstance(user, dict) else None,
                         "mustChangePassword": bool(user.get("mustChangePassword")) if user else None}


def grant_scope(opener, jar, base, user, system_key):
    """平台默认拒绝未授权系统；本窗口的载体系统由 fixture 预登记，这里补账号范围授权。"""
    if not isinstance(user, dict) or not user.get("id"):
        return {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                "reason": "登录响应无用户 id，无法授予系统范围"}
    status, raw = call(opener, jar, "POST", base + "/api/v1/admin/system-scope",
                       {"userId": user["id"], "systemKey": system_key})
    code, message, data, _ = api_payload(raw)
    if status == 200 and code == 0:
        systems = data.get("systemKeys") if isinstance(data, dict) else None
        return {"status": "FOUND", "reasonCode": "signal_present", "userId": user["id"],
                "systemKey": system_key, "systemKeys": systems}
    return {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
            "reason": f"授予系统范围失败 HTTP {status} code={code} message={message}"}


def unique_identity(values):
    identities = {value for value in values if isinstance(value, str) and value.strip()}
    return next(iter(identities)) if len(identities) == 1 else None


def scenario_identity(doc):
    """同轮关联键：六个字段全部原样取自场景原件，不跨场景合并、不补造。"""
    binding = doc.get("requestBinding") or {}
    same = binding.get("sameRequest") or {}
    presence = binding.get("sixFields") or {}
    wire_ids = binding.get("wireRequestIds") or []
    session_id = unique_identity(same.get("frameSessions") or [])
    turn_id = unique_identity(same.get("frameTurns") or [])
    request_id = unique_identity(wire_ids)
    trace_id = unique_identity(same.get("frameTraceIds") or [])
    recorded_status = same.get("status")
    legacy = "identity" not in same
    declared = same.get("identity")
    records = []
    status = "PARTIAL"
    if recorded_status == "UNBOUND" or (wire_ids and request_id is None):
        status = "UNBOUND"
    elif declared is not None:
        expected = (session_id, turn_id, request_id, trace_id)
        if (same.get("routeMatches") is True and all(expected) and isinstance(declared, dict) and
                tuple(declared.get(key) for key in ("sessionId", "turnId", "requestId", "traceId")) == expected):
            status = "BOUND" if recorded_status == "BOUND" else "PARTIAL"
        else:
            status = "UNBOUND"

    if status != "UNBOUND" and all((session_id, turn_id, request_id)) and (legacy or declared):
        records = [record for record in (doc.get("ui") or {}).get("records") or []
                   if isinstance(record, dict) and record.get("sessionId") == session_id and
                   record.get("turnId") == turn_id and record.get("requestId") == request_id]
        if legacy:
            trace_id = unique_identity(record.get("traceId") for record in records)
        records = [record for record in records if trace_id and record.get("traceId") == trace_id]
        if status == "BOUND" and not records:
            status = "PARTIAL"
    else:
        session_id = turn_id = request_id = trace_id = None

    seqs = [r["eventSeq"] for r in records if r.get("eventSeq") is not None]
    sampled = [r["traceSampled"] for r in records if r.get("traceSampled") is not None]
    identity = {
        "session_id": session_id,
        "turn_id": turn_id,
        "request_id": request_id,
        "cdpRequestId": binding.get("cdpRequestId"),
        "trace_id": trace_id,
        "trace_sampled": sampled[0] if sampled else None,
        "event_seq": min(seqs) if seqs else None,
        "event_seq_raw": seqs,
        "sixFieldsPresence": presence,
        "requestBindingStatus": status,
        "recordedRequestBindingStatus": recorded_status,
        "attemptIdInFrames": binding.get("attemptId", {}).get("status") if isinstance(binding.get("attemptId"), dict) else None,
    }
    identity["missing"] = [key for key in ("session_id", "turn_id", "request_id", "trace_id")
                           if not identity.get(key)]
    return identity


def signal_trace(opener, jar, base, trace_id, system_key):
    if not trace_id:
        return {"status": "MISSING_SOURCE", "reasonCode": "no_correlation_key",
                "reason": "场景原件无 traceId（载体未采样或未导出）"}
    status, raw = call(opener, jar, "GET", f"{base}/api/v1/traces/{urllib.parse.quote(trace_id)}")
    failure, reason, code = http_verdict(status, raw)
    if failure:
        return {"status": failure, "reasonCode": code, "reason": reason,
                "httpStatus": status, "traceId": trace_id}
    _, _, body, _ = api_payload(raw)
    body = body if isinstance(body, dict) else {}
    nodes = body.get("spanTree") or body.get("collectedSpans") or []
    spans = []

    def walk(items):
        for node in items:
            if isinstance(node, dict):
                spans.append(node)
                walk(node.get("children") or [])

    walk(nodes)
    if not spans:
        return {"status": "MISSING", "reasonCode": "carrier_empty",
                "reason": "Trace 详情返回空 Span", "httpStatus": status, "traceId": trace_id}
    return {
        "status": "FOUND", "reasonCode": "signal_present",
        "reason": f"Trace 详情含 {len(spans)} 个 Span",
        "httpStatus": status,
        "traceId": trace_id,
        "spanCount": len(spans),
        "spanKinds": sorted({str(s.get("spanKind")) for s in spans if s.get("spanKind")}),
        "systemKey": body.get("systemKey"),
        "systemKeys": body.get("systemKeys"),
        "systemKeyMatches": body.get("systemKey") == system_key if body.get("systemKey") else None,
        "rootServiceName": body.get("rootServiceName"),
        "sessionIdOnTrace": body.get("sessionId"),
        "telemetryCompleteness": body.get("telemetryCompleteness"),
    }


def signal_session(opener, jar, base, session_id):
    if not session_id:
        return {"status": "MISSING_SOURCE", "reasonCode": "no_correlation_key",
                "reason": "场景原件无 sessionId（该轮未导出会话身份）"}
    status, raw = call(opener, jar, "GET", f"{base}/api/v1/sessions/{urllib.parse.quote(session_id)}")
    failure, reason, code = http_verdict(status, raw)
    if failure:
        return {"status": failure, "reasonCode": code, "reason": reason,
                "httpStatus": status, "sessionId": session_id}
    _, _, body, meta = api_payload(raw)
    body = body if isinstance(body, dict) else {}
    turns = body.get("turns") if isinstance(body.get("turns"), list) else []
    if not body:
        return {"status": "MISSING", "reasonCode": "carrier_empty",
                "reason": "会话详情为空", "httpStatus": status, "sessionId": session_id}
    return {"status": "FOUND", "reasonCode": "signal_present",
            "reason": f"会话详情含 {len(turns)} 个 turn", "httpStatus": status,
            "sessionId": session_id, "sessionIdMatches": body.get("sessionId") == session_id,
            "turnCount": len(turns),
            "appliedSystems": (meta or {}).get("applied_systems")}


def signal_logs(opener, jar, base, trace_id, session_id):
    if not trace_id and not session_id:
        return {"status": "MISSING_SOURCE", "reasonCode": "no_correlation_key",
                "reason": "无 traceId/sessionId 可查，日志无关联键"}
    params = {"size": "100"}
    if trace_id:
        params["traceId"] = trace_id
    if session_id:
        params["sessionId"] = session_id
    status, raw = call(opener, jar, "GET", base + "/api/v1/logs?" + urllib.parse.urlencode(params))
    failure, reason, code = http_verdict(status, raw)
    if failure:
        return {"status": failure, "reasonCode": code, "reason": reason, "httpStatus": status}
    _, _, body, _ = api_payload(raw)
    body = body if isinstance(body, dict) else {}
    items = body.get("content") if isinstance(body.get("content"), list) else []
    applied = body.get("applied_filters") if isinstance(body.get("applied_filters"), dict) else {}
    if not items:
        return {"status": "MISSING", "reasonCode": "carrier_empty",
                "reason": "按关联键查询日志为 0 条", "httpStatus": status,
                "lineCount": 0, "appliedFilters": applied,
                "appliedSystems": body.get("applied_systems")}
    return {"status": "FOUND", "reasonCode": "signal_present",
            "reason": f"按关联键命中 {len(items)} 条日志", "httpStatus": status,
            "lineCount": len(items),
            "levels": sorted({str(i.get("level")) for i in items if isinstance(i, dict) and i.get("level")}),
            "appliedFilters": applied,
            "appliedSystems": body.get("applied_systems")}


def metrics_catalog(opener, jar, base):
    status, raw = call(opener, jar, "GET", base + "/api/v1/metrics/catalog")
    failure, reason, code = http_verdict(status, raw)
    if failure:
        return {"status": failure, "reasonCode": code, "reason": reason, "httpStatus": status, "ids": []}
    _, _, body, _ = api_payload(raw)
    entries = body if isinstance(body, list) else (body or {}).get("entries") if isinstance(body, dict) else []
    entries = entries if isinstance(entries, list) else []
    ids = [e.get("metricId") or e.get("id") for e in entries if isinstance(e, dict)]
    ids = [i for i in ids if isinstance(i, str) and i]
    # 优先按载体关键字收窄；无命中时保留全量候选，用点的 system_key 归因，不拿全局指标冒充本场景。
    related = [i for i in ids if "jiuwen" in i.lower() or "bank" in i.lower()]
    return {"status": "FOUND", "reasonCode": "signal_present", "reason": f"指标字典 {len(ids)} 项",
            "httpStatus": status, "catalogSize": len(ids), "ids": ids, "relatedIds": related}


def has_observation(point):
    """对齐 Java MetricPoint.hasObservation：有有限数值或非零计数才算真实观测。"""
    if not isinstance(point, dict):
        return False
    for key in ("value", "p50", "p95", "p99"):
        value = point.get(key)
        if isinstance(value, (int, float)):
            return True
    for key in ("count", "sum"):
        value = point.get(key)
        if isinstance(value, (int, float)) and value != 0:
            return True
    return False


def signal_metrics(opener, jar, base, catalog, started, ended, system_key):
    if catalog.get("status") != "FOUND":
        return {"status": "NOT_RUN", "reasonCode": "no_metric_source",
                "reason": f"指标字典不可用：{catalog.get('reason')}"}
    related = catalog.get("relatedIds") or []
    metric_ids = related or (catalog.get("ids") or [])[:120]
    scope = "载体关键字" if related else "全字典（无关键字命中，退全量核 system_key）"
    if not metric_ids:
        return {"status": "MISSING_SOURCE", "reasonCode": "no_metric_source",
                "reason": "指标字典为空，无候选指标", "catalogSize": catalog.get("catalogSize")}
    if not started or not ended:
        return {"status": "MISSING_SOURCE", "reasonCode": "no_scenario_window",
                "reason": "场景原件无查询时间窗（startedAt/endedAt）"}
    body = {"metricIds": metric_ids, "from": started, "to": ended,
            "step": "5m", "systemKey": system_key}
    status, raw = call(opener, jar, "POST", base + "/api/v1/metrics/query/batch", body)
    failure, reason, code = http_verdict(status, raw)
    if failure:
        return {"status": failure, "reasonCode": code, "reason": reason, "httpStatus": status,
                "metricIds": metric_ids, "scope": scope}
    _, _, payload, meta = api_payload(raw)
    payload = payload if isinstance(payload, dict) else {}
    observed, empty, source_states, attributed = [], [], {}, []
    for metric_id, result in payload.items():
        if not isinstance(result, dict):
            continue
        points = result.get("points") if isinstance(result.get("points"), list) else []
        state = str(result.get("status") or "UNKNOWN")
        if any(has_observation(point) for point in points):
            observed.append({"metricId": metric_id, "pointCount": len(points), "status": state})
            if any(isinstance(p, dict) and p.get("systemKey") == system_key for p in points):
                attributed.append(metric_id)
        else:
            empty.append(metric_id)
            source_states[metric_id] = state
    base_fields = {"httpStatus": status, "metricIds": metric_ids, "scope": scope,
                   "withObservation": observed, "emptyMetrics": empty,
                   "emptyStates": source_states, "attributedBySystemKey": attributed,
                   "appliedSystems": (meta or {}).get("applied_systems")}
    if observed:
        return {"status": "FOUND", "reasonCode": "signal_present",
                "reason": f"{len(observed)} 个指标有真实观测（systemKey 归因 {len(attributed)} 个）",
                **base_fields}
    if source_states and all(state in EMPTY_SOURCE_STATES for state in source_states.values()):
        return {"status": "MISSING_SOURCE", "reasonCode": "no_metric_source",
                "reason": "候选指标均为 WAITING_SOURCE/NOT_IMPLEMENTED/UNAVAILABLE（载体未产出）",
                **base_fields}
    return {"status": "MISSING", "reasonCode": "carrier_empty",
            "reason": "候选指标查询成功但无真实观测点（NO_DATA）", **base_fields}


def layer_status(doc, layer):
    layers = doc.get("layers") or {}
    entry = layers.get(layer)
    return entry.get("status") if isinstance(entry, dict) else None


def platform_layers_offline(identity, artifact, platform_state):
    """platform 层：平台未登录/未查，按原件 platformQuery 落 NOT_RUN。

    reasonCode 区分 no_platform_auth（无平台授权）与 no_scenario_binding（该场景没有同轮绑定）。
    """
    platform_reason = platform_state.get("reason") or "no_platform_auth"
    binding_status = identity.get("requestBindingStatus")
    code = "no_scenario_binding" if binding_status != "BOUND" else platform_reason

    def not_run(label, pointer):
        return {"status": "NOT_RUN", "reasonCode": code,
                "reason": f"platform 层未执行{label}查询（{code}）",
                "evidence": {"artifact": artifact, "pointer": pointer,
                             "platformQuery": platform_state}}

    return {"metrics": not_run("指标", "startedAt/endedAt"),
            "session": not_run("会话", "requestBinding.sameRequest.frameSessions[0]"),
            "trace": not_run("Trace", "ui.records[0].traceId"),
            "logs": not_run("日志", "ui.records[0].traceId + sessionId")}


def to_public(signal):
    """把在线查询结果（内部状态）转成对外状态，保留 rawStatus。"""
    out = dict(signal)
    out["rawStatus"] = signal.get("status")
    out["status"] = PUBLIC_STATUS.get(signal.get("status"), "BLOCKED")
    if not out.get("reasonCode"):
        out["reasonCode"] = "signal_present" if out["status"] == "PASS" else "platform_error"
    return out


def load_components(run_dir):
    """component 层：只读 run-meta 的就绪/探针，不据此推断信号内容。"""
    path = run_dir / "run-meta.json"
    out = {"artifact": str(path), "collector": {}, "workflowBank": {}, "backend": {}}
    if not path.exists():
        return out
    meta = json.loads(path.read_text(encoding="utf-8"))
    for component in meta.get("components") or []:
        name = component.get("name")
        probe = component.get("probe") or {}
        http = probe.get("http") or {}
        entry = {"name": name, "ready": component.get("ready"),
                 "pid": component.get("pid"), "port": component.get("port"),
                 "httpStatus": http.get("status"), "httpUrl": http.get("url"),
                 "httpAt": http.get("at"),
                 "listenerOk": (probe.get("listener") or {}).get("ok")}
        if name == "collector":
            out["collector"] = entry
        elif name == "workflow-bank":
            out["workflowBank"] = entry
        elif name == "backend":
            out["backend"] = entry
    return out


def component_layer(comps, name, subject):
    entry = comps.get(name) or {}
    actual = entry.get("name") or name
    if entry.get("ready") and entry.get("httpStatus") == 200:
        return {"status": "PASS", "reasonCode": "component_healthy",
                "reason": f"{subject}：{actual} 就绪，探针 {entry.get('httpUrl')} HTTP 200 "
                          f"@ {entry.get('httpAt')}（仅证组件健康，不证该信号已产出）",
                "evidence": {"artifact": comps.get("artifact"),
                             "pointer": f"components[{actual}].probe.http"}}
    return {"status": "BLOCKED", "reasonCode": "component_unavailable",
            "reason": f"{subject}：{actual} 未就绪或探针未返回 200",
            "evidence": {"artifact": comps.get("artifact"), "pointer": f"components[{actual}]"}}


LOG_STAMP = re.compile(r"^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})")
TRACE_HEX32 = re.compile(r"\b[0-9a-f]{32}\b")


def as_local_time(text):
    try:
        moment = datetime.datetime.fromisoformat(str(text).replace("Z", "+00:00"))
    except (TypeError, ValueError):
        return None
    if moment.tzinfo is None:
        return moment
    return moment.astimezone(datetime.timezone(datetime.timedelta(hours=8))).replace(tzinfo=None)


def log_probe(run_dir, doc, identity):
    """本机日志探针：按场景时间窗统计可归窗行、session 绑定行、trace 绑定行。"""
    path = run_dir / "logs" / "workflow-bank.out.log"
    probe = {"artifact": str(path), "exists": path.exists(), "lineCount": 0,
             "windowLineCount": 0, "windowSessionBoundLines": 0,
             "windowP05TurnLines": 0, "windowTurnBoundLines": 0,
             "defaultTraceIdLines": 0, "hexTraceIdLines": 0, "traceIdInLog": False}
    if not path.exists():
        return probe
    start = as_local_time(doc.get("startedAt"))
    end = as_local_time(doc.get("endedAt"))
    session_id = identity.get("session_id")
    turn_id = identity.get("turn_id")
    trace_id = identity.get("trace_id")
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    probe["lineCount"] = len(lines)
    for line in lines:
        if "[default_trace_id]" in line:
            probe["defaultTraceIdLines"] += 1
        if TRACE_HEX32.search(line):
            probe["hexTraceIdLines"] += 1
        if trace_id and trace_id in line:
            probe["traceIdInLog"] = True
        stamp = LOG_STAMP.match(line)
        if not stamp:
            continue
        moment = datetime.datetime.strptime(stamp.group(1), "%Y-%m-%d %H:%M:%S.%f")
        if start and end and start <= moment <= end:
            probe["windowLineCount"] += 1
            if session_id and f"sessionId={session_id}" in line:
                probe["windowSessionBoundLines"] += 1
            if "p05.turn" in line:
                probe["windowP05TurnLines"] += 1
                if turn_id and f"turn={turn_id}" in line:
                    probe["windowTurnBoundLines"] += 1
    return probe


def local_layers(doc, identity, artifact, comps, logs):
    """local 层：本机原件能证到哪一步就写哪一步，不借平台未查来压低。"""
    six = identity.get("sixFieldsPresence") or {}
    six_ok = all(bool(six.get(key)) for key in
                 ("session_id", "turn_id", "request_id", "trace_id", "trace_sampled", "event_seq"))
    if identity.get("requestBindingStatus") == "BOUND" and six_ok:
        session_layer = {"status": "PASS", "reasonCode": "request_binding_bound",
                         "reason": "requestBinding=BOUND，六个身份键齐全"
                                   "（session/turn/request/trace/trace_sampled/event_seq）",
                         "evidence": {"artifact": artifact, "pointer": "requestBinding.sixFields"}}
    elif identity.get("session_id"):
        session_layer = {"status": "PARTIAL", "reasonCode": "no_correlation_key",
                         "reason": "有 sessionId，但 requestBinding 未 BOUND 或身份键不全",
                         "evidence": {"artifact": artifact, "pointer": "requestBinding.sameRequest"}}
    else:
        session_layer = {"status": "MISSING_SOURCE", "reasonCode": "no_correlation_key",
                         "reason": "场景原件无 sessionId",
                         "evidence": {"artifact": artifact, "pointer": "requestBinding.sameRequest"}}

    if identity.get("trace_id"):
        trace_layer = {"status": "PARTIAL", "reasonCode": "identifier_only",
                       "reason": f"本机有 trace_id={identity['trace_id']}、"
                                 f"trace_sampled={identity.get('trace_sampled')}，"
                                 f"但无 span 内容原件（platform 层未查）",
                       "evidence": {"artifact": artifact,
                                    "pointer": "ui.records[*].traceId / traceSampled"}}
    else:
        trace_layer = {"status": "MISSING_SOURCE", "reasonCode": "no_correlation_key",
                       "reason": "场景原件无 traceId（未采样或未导出）",
                       "evidence": {"artifact": artifact, "pointer": "ui.records[*].traceId"}}

    collector = comps.get("collector") or {}
    window_metrics = doc.get("metricsLocal") or {}
    window_status = window_metrics.get("status")
    if window_status == "observed":
        delta = window_metrics.get("delta") or {}
        positives = [f"{name}=+{value}" for name, value in delta.items()
                     if isinstance(value, (int, float)) and value > 0]
        metrics_layer = {"status": "PASS", "reasonCode": "collector_delta_observed",
                         "reason": "本场景时间窗内 collector 流水线计数有增量（"
                                   + ("、".join(positives[:4]) if positives else "positive delta") + "）；"
                                   "只证流水线计数，不证业务指标已产出（载体无 Meter 埋点）；"
                                   "归属为场景时间窗，不是 requestId 标签归属",
                         "evidence": {"artifact": artifact, "pointer": "metricsLocal.delta"}}
    elif window_status == "zero_delta":
        metrics_layer = {"status": "MISSING_SOURCE", "reasonCode": "zero_delta",
                         "reason": "本场景时间窗内 collector 计数器无增量；原因未定性"
                                   "（可能增量落在相邻场景时间窗，或该场景未产生可计数 span），不推定",
                         "evidence": {"artifact": artifact, "pointer": "metricsLocal.delta"}}
    elif window_status == "scrape_failed":
        metrics_layer = {"status": "MISSING_SOURCE", "reasonCode": "metrics_scrape_failed",
                         "reason": f"场景前后 /metrics 抓取失败，无法求差：{window_metrics.get('error')}",
                         "evidence": {"artifact": artifact, "pointer": "metricsLocal.before/after"}}
    elif collector.get("httpStatus") == 200:
        metrics_layer = {"status": "NOT_RUN",
                         "reasonCode": "collector_metrics_200_no_scenario_scrape",
                         "reason": "窗口内 collector /metrics 有过 200，但该轮场景原件没有 metricsLocal 前/后快照；"
                                   "本机无场景级指标原件（属 local 层缺口，与 platform 层的空/未查不是同一判据）",
                         "evidence": {"artifact": comps.get("artifact"),
                                      "pointer": "components[collector].probe.http"}}
    else:
        metrics_layer = {"status": "MISSING_SOURCE", "reasonCode": "no_scenario_metric_source",
                         "reason": "本机无场景级指标原件，且无 collector /metrics 200 记录",
                         "evidence": {"artifact": artifact, "pointer": "startedAt/endedAt"}}

    if not logs.get("exists") or logs.get("lineCount", 0) == 0:
        logs_layer = {"status": "MISSING_SOURCE", "reasonCode": "no_scenario_bound_log",
                      "reason": "本机无 workflow-bank 日志文件或无内容",
                      "evidence": {"artifact": logs.get("artifact"), "pointer": "-"}}
    elif logs.get("windowTurnBoundLines", 0) > 0:
        logs_layer = {"status": "PASS", "reasonCode": "turn_bound_log_observed",
                      "reason": f"窗口内 {logs['windowTurnBoundLines']} 行 p05.turn 可凭 turn_id 归窗"
                                f"（适配器自打身份日志，覆盖 workflow / agent / chat 引导各分支）；"
                                f"同窗 sessionId 行 {logs['windowSessionBoundLines']} 行",
                      "evidence": {"artifact": logs.get("artifact"),
                                   "pointer": "window lines with p05.turn + turn_id"}}
    elif logs.get("windowSessionBoundLines", 0) > 0:
        logs_layer = {"status": "PARTIAL", "reasonCode": "session_bound_no_turn_binding",
                      "reason": f"窗口内 {logs['windowSessionBoundLines']} 行可按 sessionId 归窗，"
                                f"但无 turn_id/trace_id 绑定"
                                f"（全文件 {logs['defaultTraceIdLines']} 行为 default_trace_id，"
                                f"32 位 hex trace 行 {logs['hexTraceIdLines']} 条）",
                      "evidence": {"artifact": logs.get("artifact"),
                                   "pointer": "window lines with sessionId"}}
    else:
        logs_layer = {"status": "MISSING_SOURCE", "reasonCode": "no_scenario_bound_log",
                      "reason": f"本机无场景级绑定日志：窗口内 {logs['windowLineCount']} 行日志"
                                f"没有带 sessionId 的行（该轮走 chat 引导，无场景 ns 日志）",
                      "evidence": {"artifact": logs.get("artifact"), "pointer": "window lines"}}

    return {
        "metrics": {"local": metrics_layer, "component": component_layer(comps, "collector", "指标")},
        "session": {"local": session_layer, "component": component_layer(comps, "workflowBank", "会话")},
        "trace": {"local": trace_layer, "component": component_layer(comps, "collector", "Trace")},
        "logs": {"local": logs_layer, "component": component_layer(comps, "workflowBank", "日志")},
    }


def find_driver_summary(run_dir):
    matches = sorted((run_dir / "artifacts").glob("*/driver-summary.json"))
    return matches[-1] if matches else None


def purchase_section(run_dir, scenario_name):
    if not run_dir:
        return {"status": "NOT_RUN", "reasonCode": "not_configured",
                "reason": "未提供 --purchase-run"}
    summary_path = find_driver_summary(run_dir)
    if not summary_path:
        return {"status": "NOT_RUN", "reasonCode": "no_evidence",
                "reason": f"驱动汇总不存在：{run_dir}"}
    summary = json.loads(summary_path.read_text(encoding="utf-8"))
    scenario = (summary.get("scenarios") or {}).get(scenario_name)
    if not isinstance(scenario, dict):
        return {"status": "NOT_RUN", "reasonCode": "no_evidence",
                "reason": f"驱动汇总无场景 {scenario_name}"}
    scenario_path = sorted((run_dir / "artifacts").glob(f"*/scenario-{scenario_name}.json"))
    steps = scenario.get("purchaseSteps") or {}
    executed = steps.get("executed") or 0
    completed = steps.get("completed") or 0
    if executed and completed == executed:
        status, code = "PASS", "signal_present"
    elif completed:
        status, code = "PARTIAL", "branch_not_reached"
    else:
        status, code = "NOT_RUN", "branch_not_reached"
    stopped = steps.get("stoppedAt")
    return {
        "scenario": scenario_name,
        "status": status,
        "reasonCode": code,
        "reason": f"购买链执行 {completed}/{executed} 步" + (f"，第 {stopped.get('index')} 步停在「{stopped.get('target')}」"
                                                              if isinstance(stopped, dict) else ""),
        "purchaseSteps": steps,
        "notRunBranches": [{"branch": "确认", "status": "NOT_RUN", "reasonCode": "branch_not_reached",
                            "reason": "第三跳账户选择卡片未渲染，「确认」未到达"}],
        "attribution": {
            "type": "carrier_scope",
            "notFrontendDefect": True,
            "statement": "点击「买入」实际发出「我要购买稳利宝」，落在 chat 引导回复；购买意图不在 Workflow 演示范围，属载体只读。",
            "basis": [
                {"artifact": str(summary_path), "pointer": f"scenarios.{scenario_name}.purchaseSteps"},
            ],
        },
        "evidence": {
            "driverSummary": str(summary_path),
            "scenarioArtifact": str(scenario_path[-1]) if scenario_path else "",
            "screenshot": str(scenario_path[-1].with_suffix(".png")) if scenario_path else "",
            "note": "该场景的 sse-raw 记录的是购买语句触发的 chat 引导回复，产品解读证据取自四场景轮。",
        },
        "artifactStatus": scenario.get("status"),
        "verdictOverall": scenario.get("verdictOverall"),
    }


def environment_section(run_dir, platform_state, platform_runtime=None):
    model = {}
    meta_path = run_dir / "run-meta.json"
    if meta_path.exists():
        meta = json.loads(meta_path.read_text(encoding="utf-8"))
        model = meta.get("model") or {}
    runtime = platform_runtime or {}
    if runtime.get("online"):
        platform_reason_code = "online_platform_queried"
        platform_reason = (
            "online 模式：本轮已登录平台实查（登录 "
            f"{runtime.get('loginStatus')} / 系统范围授权 {runtime.get('scopeStatus')}）；"
            "逐场景 platform 判定见「四信号结果」，不以「未登录」概括"
        )
    else:
        platform_reason_code = platform_state.get("reason") or "no_platform_auth"
        platform_reason = ("offline 模式：未登录平台（no_platform_auth）；"
                           "platform 层取自场景原件 platformQuery，未重开窗口")
    return {
        "stubModel": {
            "mode": model.get("mode"),
            "name": model.get("name"),
            "keySource": model.get("keySource"),
            "reason": model.get("reason"),
            "realModelQualityClaimed": model.get("realModelQualityClaimed"),
            "realModelRound": "NOT_RUN",
            "realModelRoundReason": "OJ_MODEL_KEY 不可得，本轮未跑真实模型轮",
            "evidence": str(meta_path),
        },
        "platform": {
            "status": platform_state.get("status", "NOT_RUN"),
            "reasonCode": platform_reason_code,
            "reason": platform_reason,
        },
    }


def load_platform_rounds(path):
    """外部登记的其它轮次平台层结果（按轮次并存，不改写本轮格）。"""
    if not path:
        return []
    doc = json.loads(pathlib.Path(path).read_text(encoding="utf-8"))
    if isinstance(doc, dict):
        doc = doc.get("rounds") or []
    return list(doc)


def platform_round_rows(run_dir, args, rows, extras):
    """本轮 platform 层按场景聚合；其它轮次来自外部登记，两轮结果并存不互相覆盖。"""
    summary = {}
    for sig in ("metrics", "session", "trace", "logs"):
        counts = Counter(row["signals"][sig]["layers"]["platform"]["status"] for row in rows)
        summary[sig] = " / ".join(f"{name}×{count}" for name, count in sorted(counts.items()))
    current = {
        "round": run_dir.name,
        "mode": "offline" if args.offline else "online",
        "status": summary,
        "note": ("本轮实查（online）：登录与系统授权已生效，空结果按 EMPTY_SOURCE 语义登记"
                 if not args.offline else
                 "本轮未登录平台（offline）：platform 层 NOT_RUN 只表示「未查」，不是「无数据」"),
    }
    return extras + [current]


def baseline_section(args):
    return {
        "demoMatrix": {
            "totalAssets": args.baseline_total,
            "availableBalance": args.baseline_available,
            "source": "demo 本地 accountOverview()",
            "scope": "四场景矩阵口径",
        },
        "p10Seam": {
            "value": args.p10_seam,
            "enabled": False,
            "condition": "p10.fixture.enabled=true",
            "note": "仅 P10 接缝使用，本轮未启用；不得与 demo 基线互相污染",
        },
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run", required=True, help="四场景 RunRoot（含 artifacts/<execId>）")
    parser.add_argument("--purchase-run", default="", help="购买链 RunRoot（可选）")
    parser.add_argument("--purchase-scenario", default="product")
    parser.add_argument("--directed-run", default="",
                        help="定向窗口 RunRoot（可选）：只用于在 MD 里标注“定向是哪一轮”")
    parser.add_argument("--settle-evidence-run", default="",
                        help="settleMs 来历证据 RunRoot（可选）：该轮应存在未加 settle 的 zero_delta 原件")
    parser.add_argument("--platform-url", default="http://127.0.0.1:19080")
    parser.add_argument("--system-key", default="mobile-bank-jiuwen-java")
    parser.add_argument("--username", default=os.environ.get("OBS_BOOTSTRAP_ADMIN_USERNAME", "jiuwen-admin"))
    parser.add_argument("--password", default=os.environ.get("OBS_BOOTSTRAP_ADMIN_PASSWORD", ""),
                        help="首次登录如需改密，另通过环境变量 OBS_P05_NEW_PASSWORD 提供新口令")
    parser.add_argument("--offline", action="store_true",
                        help="不连平台；用场景原件 platformQuery 落 NOT_RUN")
    parser.add_argument("--platform-rounds", default="",
                        help="其它轮次的平台层结果 JSON（按轮次并存，不改写本轮格）")
    parser.add_argument("--baseline-total", default="328650.00")
    parser.add_argument("--baseline-available", default="78650.00")
    parser.add_argument("--p10-seam", default="12800.5")
    parser.add_argument("--out", default="")
    parser.add_argument("--repo-root", default="")
    args = parser.parse_args()

    run_dir = pathlib.Path(args.run).resolve()
    purchase_dir = pathlib.Path(args.purchase_run).resolve() if args.purchase_run else None
    repo_root = (pathlib.Path(args.repo_root).resolve() if args.repo_root
                 else pathlib.Path(__file__).parents[2])
    out_dir = pathlib.Path(args.out).resolve() if args.out else run_dir / "matrix"
    out_dir.mkdir(parents=True, exist_ok=True)

    scenario_files = sorted((run_dir / "artifacts").glob("*/scenario-*.json"))
    if not scenario_files:
        print("NO_SCENARIO_ARTIFACTS", file=sys.stderr)
        return 2

    base = args.platform_url.rstrip("/")
    if args.offline:
        opener = jar = None
        first_doc = json.loads(scenario_files[0].read_text(encoding="utf-8"))
        recorded = first_doc.get("platformQuery") or {}
        login_state = {"status": recorded.get("status", "NOT_RUN"),
                       "reasonCode": recorded.get("reason") or "no_platform_auth",
                       "reason": "offline 模式：沿用本轮场景原件 platformQuery，不重开窗口"}
        scope_grant = {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                       "reason": "offline 模式未登录平台，未授予系统范围"}
        catalog = {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                   "reason": "offline 模式未取指标字典", "ids": []}
    else:
        opener, jar, login_state = login(base, repo_root, args.username, args.password)
        scope_grant = (grant_scope(opener, jar, base, {"id": login_state.get("userId")}, args.system_key)
                       if login_state["status"] == "FOUND" else
                       {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                        "reason": login_state.get("reason")})
        catalog = (metrics_catalog(opener, jar, base) if login_state["status"] == "FOUND"
                   else {"status": "NOT_RUN", "reasonCode": "no_platform_auth",
                         "reason": login_state.get("reason"), "ids": []})
    login_state["scopeGrant"] = scope_grant

    rows = []
    comps = load_components(run_dir)
    for path in scenario_files:
        doc = json.loads(path.read_text(encoding="utf-8"))
        identity = scenario_identity(doc)
        artifact = str(path)
        logs = log_probe(run_dir, doc, identity)
        if args.offline or login_state["status"] != "FOUND":
            platform_signals = platform_layers_offline(identity, artifact,
                                                       doc.get("platformQuery") or {})
        else:
            platform_signals = {
                "metrics": to_public(signal_metrics(opener, jar, base, catalog,
                                                    doc.get("startedAt"), doc.get("endedAt"),
                                                    args.system_key)),
                "session": to_public(signal_session(opener, jar, base, identity["session_id"])),
                "trace": to_public(signal_trace(opener, jar, base, identity["trace_id"],
                                                args.system_key)),
                "logs": to_public(signal_logs(opener, jar, base, identity["trace_id"],
                                              identity["session_id"]))}
        local = local_layers(doc, identity, artifact, comps, logs)
        signals = {key: {"layers": {"platform": platform_signals[key],
                                    "local": local[key]["local"],
                                    "component": local[key]["component"]}}
                   for key in ("metrics", "session", "trace", "logs")}
        platform_state = doc.get("platformQuery") or {}
        rows.append({
            "scenario": doc.get("scenario"),
            "artifact": artifact,
            "executionId": doc.get("executionId"),
            "artifactStatus": doc.get("status"),
            "verdict": doc.get("verdict"),
            "window": {"startedAt": doc.get("startedAt"), "endedAt": doc.get("endedAt")},
            "identity": identity,
            "requestBinding": {
                "status": identity.get("requestBindingStatus"),
                "cdpRequestId": identity.get("cdpRequestId"),
                "wireRequestId": identity.get("request_id"),
                "sixFields": identity.get("sixFieldsPresence"),
            },
            "platformPageEvidence": {
                "status": "NOT_RUN",
                "reasonCode": ("platform_page_not_captured" if not args.offline
                               else (platform_state.get("reason") or "no_platform_auth")),
                "reason": ("本轮未登录平台（offline），未打开平台页面；无页面截图/URL"
                           if args.offline else
                           "本轮已登录平台并完成 API 级实查，但未采集平台页面截图/URL；页面级证据属未做"),
                "screenshot": None,
                "url": None,
            },
            "ui": {
                "root_decision": layer_status(doc, "root_decision"),
                "ui_arrival": layer_status(doc, "ui_arrival"),
                "ui_render": layer_status(doc, "ui_render"),
                "screenshot": (doc.get("screenshot") or {}).get("file"),
                "sameRequest": identity["requestBindingStatus"],
            },
            "signals": signals,
            "logProbe": logs,
            "metricsLocal": doc.get("metricsLocal"),
        })

    purchase = purchase_section(purchase_dir, args.purchase_scenario) if purchase_dir else {
        "status": "NOT_RUN", "reasonCode": "not_configured", "reason": "未提供 --purchase-run"}

    order = ["balance", "wealth", "product", "transfer", "hidden", "hidden-supported"]
    rows.sort(key=lambda row: order.index(row["scenario"]) if row["scenario"] in order else len(order))

    matrix = {
        "generatedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
        "runDir": str(run_dir),
        "purchaseRunDir": str(purchase_dir) if purchase_dir else None,
        "platformUrl": base,
        "systemKey": args.system_key,
        "mode": "offline" if args.offline else "online",
        "statusDefinitions": STATUS_DEFINITIONS,
        "layerDefinitions": LAYER_DEFINITIONS,
        "reasonCodes": REASON_CODES,
        "publicStatusMapping": PUBLIC_STATUS,
        "environment": environment_section(run_dir, (login_state.get("reasonCode") and
                                                     {"status": login_state["status"],
                                                      "reason": login_state["reasonCode"]}) or {},
                                           {"online": not args.offline,
                                            "loginStatus": login_state.get("status"),
                                            "scopeStatus": scope_grant.get("status")}),
        "baselineSource": baseline_section(args),
        "login": login_state,
        "metricsCatalog": catalog,
        "knownGaps": KNOWN_GAPS,
        "scenarioCount": len(rows),
        "scenarios": rows,
        "platformRounds": platform_round_rows(run_dir, args, rows,
                                              load_platform_rounds(args.platform_rounds)),
        "purchaseChain": purchase,
    }
    (out_dir / "matrix.json").write_text(json.dumps(matrix, ensure_ascii=False, indent=2),
                                         encoding="utf-8")

    env = matrix["environment"]
    stub = env["stubModel"]
    baseline = matrix["baselineSource"]
    run_prefix = str(run_dir)

    def rel(value):
        text = str(value or "")
        for sep in ("\\", "/"):
            text = text.replace(run_prefix + sep, "")
        return text or "—"

    def scenario_metrics(run_root):
        """按场景读 metricsLocal.status / settleMs，用于在 MD 里标注定向与 settle 来历。"""
        base_dir = pathlib.Path(run_root)
        found = {}
        for artifact in sorted(base_dir.glob("artifacts/*/scenario-*.json")):
            try:
                doc = json.loads(artifact.read_text(encoding="utf-8"))
            except (OSError, json.JSONDecodeError):
                continue
            metrics = doc.get("metricsLocal") or {}
            found[doc.get("scenario") or artifact.stem] = {
                "status": metrics.get("status"),
                "settleMs": (metrics.get("window") or {}).get("settleMs"),
                "artifact": str(artifact),
            }
        return found

    directed = scenario_metrics(args.directed_run) if args.directed_run else {}
    settle_evidence = scenario_metrics(args.settle_evidence_run) if args.settle_evidence_run else {}

    lines = [
        "# 四场景 × 四信号矩阵（指标 / 会话 / Trace / 日志）", "",
        f"- 生成时间：`{matrix['generatedAt']}`",
        f"- 四场景 RunRoot：`{run_dir}`",
        f"- 购买链 RunRoot：`{purchase_dir}`" if purchase_dir else "- 购买链 RunRoot：未提供",
        f"- 覆盖：固定四场景 balance / wealth / product / transfer，"
        f"另含夹具自动追加的隐藏对照 hidden / hidden-supported，共 {len(rows)} 行",
        f"- 采集模式：`{matrix['mode']}`；平台 `{base}`（systemKey `{args.system_key}`）",
        f"- 复现命令：`python test/observability/p05_four_signal_matrix.py --run {args.run} "
        f"--purchase-run {args.purchase_run} "
        f"{'--offline ' if args.offline else f'--platform-url {base} '}--out {args.out}`",
        f"- 平台登录：{login_state['status']} / `{login_state.get('reasonCode')}`"
        f"（系统范围授权 {scope_grant['status']} / `{scope_grant.get('reasonCode')}`）",
        "", "> **口径说明：平台页未查 ≠ 本机信号为零。** platform 层的 `NOT_RUN` 只表示「该轮未执行平台查询"
        "（未登录 / 未授权）」，不代表源数据为空，也不代表本机信号为零；"
        f"本次采集模式为 `{matrix['mode']}`，登录状态 `{login_state['status']}`，"
        "逐场景 platform 判定见下表，与 local 层分开登记、不互相抵消。",
        "> **指标 local 的 `PASS` 只代表「collector 流水线计数有增量」**，不代表平台业务指标已产出；"
        "载体目前只发 Trace、不发指标（无 Meter 埋点）。",
        "> **指标归属只按场景时间窗求差**（场景发出前 / 收尾后各抓一次 `19320/metrics`），"
        "不是 `requestId` 标签归属——otelcol 计数器没有 request 标签。",
        "> local 层的 `PASS` 判据是「本机原件存在且可按场景归窗」，与 platform 层 `PASS`（平台查询成功）不是同一判据。",
        "", "## 轮次与改动来历", "",
    ]
    if args.directed_run:
        detail = "、".join(f"{name}={value['status']}" for name, value in directed.items())
        lines.append(f"- 定向窗口：`{args.directed_run}`（{detail or '无原件'}）；只跑 balance 与负控 hidden，"
                     "用于确认 `p05.turn` 与 `metricsLocal` 两处改动生效，不作全量结论。")
    if settle_evidence:
        zero = [(name, value) for name, value in settle_evidence.items() if value["status"] == "zero_delta"]
        detail = "、".join(f"{name}=`{value['status']}`（settleMs={value['settleMs']}，"
                          f"原件 `{value['artifact']}`）" for name, value in zero) or "该轮未出现 zero_delta"
        lines.append(f"- `settleMs=6000` 的来历：`{args.settle_evidence_run}` 未加 settle 时出现 {detail}；"
                     "原因是 span 批量导出滞后、增量串到下一场景时间窗，故收尾后先等 6 秒再抓 after。")
    lines.append(f"- 本轮全量：`{run_dir}`（{len(rows)} 行）；购买链："
                 f"`{purchase_dir}`" if purchase_dir else f"- 本轮全量：`{run_dir}`（{len(rows)} 行）；购买链：未提供")
    lines += [
        "- `r9` 定向轮在 `Auto` 下选到了真实模型（`keySource=controlled-local-yml`），"
        "**只用于验证改动，不作桩模型证据**；桩模型证据以本轮与 r11 为准。",
        "", "## 桩模型环境", "",
        f"- 模式 `{stub['mode']}`，模型名 `{stub['name']}`，`keySource={stub['keySource']}`，"
        f"原因 `{stub['reason']}`，`realModelQualityClaimed={stub['realModelQualityClaimed']}`",
        f"- 真实模型轮：`{stub['realModelRound']}`（{stub['realModelRoundReason']}）",
        "", "## 基线来源", "",
        f"- 四场景矩阵：总资产 `{baseline['demoMatrix']['totalAssets']}` / 可用 "
        f"`{baseline['demoMatrix']['availableBalance']}`（{baseline['demoMatrix']['source']}）",
        f"- P10 接缝：`{baseline['p10Seam']['value']}`，启用条件 `{baseline['p10Seam']['condition']}`，"
        f"本轮 `enabled={baseline['p10Seam']['enabled']}`（{baseline['p10Seam']['note']}）",
        "", "## 状态定义", "",
    ]
    for name, definition in STATUS_DEFINITIONS.items():
        lines.append(f"- `{name}`：{definition}")
    lines += ["", "## 层定义", ""]
    for name, definition in LAYER_DEFINITIONS.items():
        lines.append(f"- `{name}`：{definition}")
    lines += ["", "## 同轮关联键与 requestBinding", "",
              "| 场景 | session_id | turn_id | request_id | trace_id | trace_sampled | event_seq | binding |",
              "|---|---|---|---|---|---|---|---|"]
    for row in rows:
        ident = row["identity"]
        cell = lambda key: f"`{ident.get(key)}`" if ident.get(key) is not None else "**null**"
        lines.append(f"| {row['scenario']} | {cell('session_id')} | {cell('turn_id')} | "
                     f"{cell('request_id')} | {cell('trace_id')} | {cell('trace_sampled')} | "
                     f"{cell('event_seq')} | {row['requestBinding']['status']} |")
    lines += ["", "## 四信号结果（platform / local / component 三层分开）", "",
              "| 场景 | 指标 | 会话 | Trace | 日志 |", "|---|---|---|---|---|"]
    for row in rows:
        cells = []
        for key in ("metrics", "session", "trace", "logs"):
            layers = row["signals"][key]["layers"]
            cells.append(" / ".join(layers[name]["status"]
                                    for name in ("platform", "local", "component")))
        lines.append(f"| {row['scenario']} | " + " | ".join(cells) + " |")
    bound = sum(1 for row in rows if row["requestBinding"]["status"] == "BOUND")
    platform_counts = Counter(row["signals"][key]["layers"]["platform"]["status"]
                              for row in rows for key in ("metrics", "session", "trace", "logs"))
    counts_text = "、".join(f"`{name}`×{count}" for name, count in sorted(platform_counts.items())) or "无"
    lines += ["", f"> 单元格顺序为 `platform / local / component`。本批 {bound}/{len(rows)} 行 requestBinding 为 BOUND；"
              f"本行 platform 格计数为 {counts_text}（只描述本轮 `{run_dir.name}` 的实查结果，"
              "跨轮结果见下一节，不回填、不覆盖其它轮次）。"]
    lines += ["", "## 平台层实查轮次（按轮次并存，互不覆盖）", "",
              "| 轮次 | 采集模式 | 指标 | 会话 | Trace | 日志 | 说明 |", "|---|---|---|---|---|---|---|"]
    for item in matrix["platformRounds"]:
        status = item.get("status") or {}
        lines.append(f"| {item.get('round')} | {item.get('mode')} | {status.get('metrics', '—')} | "
                     f"{status.get('session', '—')} | {status.get('trace', '—')} | "
                     f"{status.get('logs', '—')} | {item.get('note', '')} |")
    lines.append("")
    lines += ["", "### 逐层依据与原因", ""]
    for row in rows:
        lines.append(f"- **{row['scenario']}**（`{row['artifactStatus']}`，原件 `{rel(row['artifact'])}`）")
        for key in ("metrics", "session", "trace", "logs"):
            layers = row["signals"][key]["layers"]
            for name in ("platform", "local", "component"):
                entry = layers[name]
                ev = entry.get("evidence") or {}
                lines.append(f"  - {key} / {name}: {entry['status']} / `{entry.get('reasonCode')}`"
                             f" — {entry.get('reason')}；依据 `{rel(ev.get('artifact'))}` → `{ev.get('pointer')}`")
    lines += ["", "## 平台页面证据", ""]
    for row in rows:
        page = row["platformPageEvidence"]
        lines.append(f"- {row['scenario']}: {page['status']} / `{page['reasonCode']}`（{page['reason']}）")
    lines += ["", "## 已知缺口（固定登记，不因本轮结果抹除）"]
    for name, gap in KNOWN_GAPS.items():
        lines.append(f"- `{name}`：{gap['status']} / `{gap.get('reasonCode')}`" +
                     (f" / {gap['class']}" if gap.get("class") else "") +
                     (f"（{gap.get('reason')}）" if gap.get("reason") else ""))
    lines += ["", "## 购买链（单独一节）", "",
              f"- 状态：**{purchase['status']}** / `{purchase.get('reasonCode')}` — {purchase.get('reason')}",
              f"- 场景键：`{purchase.get('scenario')}`（`{purchase.get('artifactStatus')}`，"
              f"verdict `{purchase.get('verdictOverall')}`）"]
    steps = purchase.get("purchaseSteps") or {}
    lines.append(f"- 步骤：configured=`{steps.get('configured')}`，executed=`{steps.get('executed')}`，"
                 f"completed=`{steps.get('completed')}`，stoppedAt=`{json.dumps(steps.get('stoppedAt'), ensure_ascii=False)}`")
    for branch in purchase.get("notRunBranches") or []:
        lines.append(f"- 未到分支：`{branch['branch']}` → {branch['status']} / `{branch['reasonCode']}`（{branch['reason']}）")
    attribution = purchase.get("attribution") or {}
    purchase_evidence = purchase.get("evidence") or {}
    lines += [f"- 归因：`{attribution.get('type')}`（notFrontendDefect=`{attribution.get('notFrontendDefect')}`）",
              f"  - {attribution.get('statement')}",
              f"- 依据：`{purchase_evidence.get('driverSummary')}`"
              f" + `{purchase_evidence.get('scenarioArtifact')}`"
              f" + `{purchase_evidence.get('screenshot')}`",
              f"  - {purchase_evidence.get('note')}",
              "", "> 第三跳 `not-found` 是账户选择卡片未渲染；「确认」分支记 `NOT_RUN`。",
              "> 点击「买入」实际发出的是购买语句、落在 chat 引导，属载体只读范围，不写成前端缺陷。"]
    (out_dir / "MATRIX.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(json.dumps({"out": str(out_dir), "scenarios": len(rows),
                      "login": login_state["status"], "mode": matrix["mode"],
                      "purchase": purchase.get("status"),
                      "statuses": {row["scenario"]: {k: {name: entry["status"]
                                                       for name, entry in v["layers"].items()}
                                                   for k, v in row["signals"].items()}
                                   for row in rows}}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
