#!/usr/bin/env python3
"""AI 洞察遗留整改 · 认证 / 摄取鉴权探针（1022 §6.6、§7.1；AR-01/AR-02/AR-05 返修版）。

覆盖：
  AIC-AUTH-01  me/csrf 可读；mustChangePassword=true 时业务 403（MustChangePasswordFilter）
  AIC-AUTH-02  改密 → 旧会话失效 → 重取 CSRF 重登 → 标志 false → 业务 200（已改密则 SKIP）
  AIC-AUTH-03  三条可区分负向分支（AR-02）：
               (a) 无 CSRF                -> 403 / 403002 CSRF_INVALID
               (b) 匹配 CSRF + 错口令     -> 401 / 401002 AUTHENTICATION_FAILED
               (c) 匹配 CSRF + 正确口令但 JSON body -> 401 / 401002
               附对照：同一口令走表单可 200，证明 (c) 是载荷类型问题而不是口令错
  AIC-ING-06   三端点 x 正确/无/错 token 的 9 格；正向必须 parsed>=1 且 failed==0，
               负向必须 401 + 401001；随后按**独立样本 ID** 复核可查询
               （traces/logs 按 traceId，metrics 用 POST /api/v1/metrics/query/batch 查 AGT-001）。

凭据只从环境变量或 stdin 读取，不接受命令行参数（AR-05：argv 会进进程表与日志）。
口令与 cookie 不写入产物（只写状态码、业务码与字段名）。
退出码：0 = 全部 PASS/SKIP；1 = 有 FAIL；2 = 环境/输入错误或 BLOCKED。
"""

import argparse
import http.cookiejar
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

CREDENTIAL_ENV = {
    "username": "AIC_USERNAME",
    "password": "AIC_PASSWORD",
    "new_password": "AIC_NEW_PASSWORD",
    "ingest_token": "AIC_INGEST_TOKEN",
}

# AGT-001 = ai.agent.run.count / semantic_type COUNT / instrument COUNTER / unit 1
# （见 metric-catalog-v1.yaml；AR-01：不得再用字典外的 aic.probe.counter 充当正向样本）
CANONICAL_METRIC_ID = "AGT-001"
CANONICAL_METRIC_NAME = "ai.agent.run.count"
# 目录里 AGT-001 的 unit；单位只从 GET /api/v1/metrics/catalog 取，不从查询结果取。
CATALOG_UNIT = "1"

RESULTS = []


def opener_with_cookies():
    jar = http.cookiejar.CookieJar()
    return urllib.request.build_opener(
        urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(jar)), jar


def call(opener, method, url, data=None, headers=None, form=False):
    body = None
    request_headers = dict(headers or {})
    if data is not None:
        if form:
            body = urllib.parse.urlencode(data).encode()
            request_headers.setdefault("Content-Type", "application/x-www-form-urlencoded")
        else:
            body = json.dumps(data).encode("utf-8")
            request_headers.setdefault("Content-Type", "application/json")
    request = urllib.request.Request(url, data=body, method=method, headers=request_headers)
    try:
        with opener.open(request, timeout=20) as response:
            return response.status, response.read().decode("utf-8", "replace"), dict(response.headers)
    except urllib.error.HTTPError as failure:
        return failure.code, failure.read().decode("utf-8", "replace"), dict(failure.headers)


def json_or_text(text):
    try:
        return json.loads(text)
    except Exception:
        return {"_raw": text[:300]}


def error_code(text):
    payload = json_or_text(text)
    return payload.get("code") if isinstance(payload, dict) else None


def error_message(text):
    payload = json_or_text(text)
    return payload.get("message") if isinstance(payload, dict) else None


def data_of(text):
    payload = json_or_text(text)
    return payload.get("data") if isinstance(payload, dict) else None


def record(case_id, leg_id, name, status, detail):
    """每个结论都带注册表登记的 legId：runner 只认 legId 与 status，不认自由文本。
    status in PASS / FAIL / SKIP / BLOCKED / NOT_RUN。"""
    RESULTS.append({"case": case_id, "legId": leg_id, "check": name, "status": status,
                    "passed": status == "PASS", "required": True,
                    "expected": "", "actual": "", "detail": detail})


def csrf(opener, base):
    status, text, _ = call(opener, "GET", base + "/api/v1/auth/csrf")
    payload = json_or_text(text)
    data = payload.get("data") if isinstance(payload, dict) else None
    token = None
    if isinstance(data, dict):
        token = data.get("token") or data.get("csrfToken")
    return status, token, payload


def login(opener, base, token, username, password):
    headers = {"X-XSRF-TOKEN": token} if token else {}
    return call(opener, "POST", base + "/api/v1/auth/login",
                {"username": username, "password": password}, headers, form=True)


def load_credentials(args):
    """Credentials come from the environment or stdin JSON -- never from argv (AR-05)."""
    secrets = {}
    if args.secrets_stdin:
        try:
            payload = json.load(sys.stdin)
        except Exception as failure:
            raise SystemExit("cannot parse --secrets-stdin as JSON: %s" % failure)
        if not isinstance(payload, dict):
            raise SystemExit("--secrets-stdin must be a JSON object")
        secrets.update({key: value for key, value in payload.items() if key in CREDENTIAL_ENV})

    for key, env_name in CREDENTIAL_ENV.items():
        value = os.environ.get(env_name)
        if value:
            secrets[key] = value

    missing = [CREDENTIAL_ENV[key] for key in CREDENTIAL_ENV if not secrets.get(key)]
    if missing:
        raise SystemExit("missing credentials: set %s (or pass --secrets-stdin)" % ", ".join(missing))
    return secrets


def discover_session(base, username, candidates):
    """Returns (opener, secret, must_change, attempts) for the currently valid secret."""
    attempts = []
    seen = []
    for index, secret in enumerate(candidates):
        if secret in seen:
            continue
        seen.append(secret)
        opener, _ = opener_with_cookies()
        _status, token, _ = csrf(opener, base)
        status, text, _ = login(opener, base, token, username, secret)
        attempts.append({"candidate": index, "http": status, "code": error_code(text)})
        if status == 200:
            _status, me_text, _ = call(opener, "GET", base + "/api/v1/auth/me")
            me = data_of(me_text) or {}
            return opener, secret, me.get("mustChangePassword"), attempts
    return None, None, None, attempts


def build_ingest_payloads(trace_id, span_id, log_trace_id, log_span_id, run_id):
    now_ns = time.time_ns()
    second_ago = now_ns - 1_000_000_000
    # 指标样本刻意放进「已关闭」的 5m 桶（-300s）：ING-04 的查询窗口到 now-120 为止，
    # 若样本落在当前未闭合桶，查询永远查不到 —— 那是把窗口边界错误伪装成产品缺陷。
    closed_bucket_ns = now_ns - 300_000_000_000
    bucket_start_ns = now_ns - 600_000_000_000

    resource = {"attributes": [
        {"key": "service.name", "value": {"stringValue": "mobile-ai-demo"}},
        {"key": "deployment.environment.name", "value": {"stringValue": "demo"}},
        {"key": "telemetry.sdk.name", "value": {"stringValue": "opentelemetry"}},
        {"key": "telemetry.sdk.language", "value": {"stringValue": "java"}},
        {"key": "telemetry.sdk.version", "value": {"stringValue": "aic-ingest-probe"}},
    ]}
    metric_resource = {"attributes": [
        {"key": "service.name", "value": {"stringValue": "mobile-ai-demo"}},
        {"key": "deployment.environment.name", "value": {"stringValue": "demo"}},
        {"key": "telemetry.sdk.name", "value": {"stringValue": "io.micrometer"}},
        {"key": "telemetry.sdk.language", "value": {"stringValue": "java"}},
        {"key": "telemetry.sdk.version", "value": {"stringValue": "aic-ingest-probe"}},
    ]}

    traces = {"resourceSpans": [{
        "resource": resource,
        "scopeSpans": [{
            "scope": {"name": "aic-ingest-probe", "version": "1"},
            "spans": [{
                "traceId": trace_id, "spanId": span_id,
                "name": "POST /api/bank/chat", "kind": 2,
                "startTimeUnixNano": str(second_ago), "endTimeUnixNano": str(now_ns),
                "attributes": [{"key": "ai.metric.id", "value": {"stringValue": CANONICAL_METRIC_ID}}],
                "status": {"code": 1},
            }],
        }],
    }]}

    metrics = {"resourceMetrics": [{
        "resource": metric_resource,
        "scopeMetrics": [{
            "scope": {"name": "aic-ingest-probe", "version": "1"},
            "metrics": [{
                "name": CANONICAL_METRIC_NAME,
                "unit": "1",
                "sum": {
                    "dataPoints": [{
                        "attributes": [
                            {"key": "ai.metric.id", "value": {"stringValue": CANONICAL_METRIC_ID}},
                            {"key": "agent_id", "value": {"stringValue": "aic-probe-" + run_id}},
                            {"key": "environment", "value": {"stringValue": "demo"}},
                        ],
                        "startTimeUnixNano": str(bucket_start_ns),
                        "timeUnixNano": str(closed_bucket_ns),
                        "asInt": "1",
                    }],
                    "aggregationTemporality": 2,
                    "isMonotonic": True,
                },
            }],
        }],
    }]}

    logs = {"resourceLogs": [{
        "resource": resource,
        "scopeLogs": [{
            "scope": {"name": "aic-ingest-probe", "version": "1"},
            "logRecords": [{
                "timeUnixNano": str(now_ns),
                "severityNumber": 9, "severityText": "INFO",
                "traceId": log_trace_id, "spanId": log_span_id,
                "body": {"stringValue": "aic ingest probe " + run_id},
                "attributes": [{"key": "ai.metric.id", "value": {"stringValue": CANONICAL_METRIC_ID}}],
            }],
        }],
    }]}

    return {"traces": traces, "metrics": metrics, "logs": logs}


def ingest_verdict(signal, status, text):
    """按 NormalizedOtlpIngest 的实际分信号 schema 判正向摄取。

    traces 另须 failed=0、partial=false；metrics/logs 当前不返回 failed/partial，
    明确记“不适用”，不要求改生产响应来迁就测试。
    HTTP 204 或没有计数对象的 200 都不能签 PASS（那是“没证据”，不是“成功”）。
    """
    code = error_code(text)
    data = data_of(text)
    detail = {"http": status, "businessCode": code,
              "counts": data if isinstance(data, dict) else None}
    if status not in (200, 202):
        detail["reason"] = "http is not 200/202"
        return False, detail
    if code != 0:
        detail["reason"] = "business code is not 0"
        return False, detail
    if not isinstance(data, dict):
        detail["reason"] = "no counts object (HTTP 204 / empty body cannot sign a positive)"
        return False, detail
    parsed = data.get("parsed")
    quarantined = data.get("quarantined")
    if not isinstance(parsed, int) or parsed < 1:
        detail["reason"] = "parsed is not a positive integer"
        return False, detail
    if quarantined != 0:
        detail["reason"] = "quarantined is not 0"
        return False, detail
    if signal == "traces":
        if data.get("failed") != 0:
            detail["reason"] = "failed is not 0"
            return False, detail
        if data.get("partial") is not False:
            detail["reason"] = "partial is not false"
            return False, detail
    else:
        detail["failedPartial"] = "not applicable: this signal returns neither failed nor partial"
    return True, detail


def rows_of(text):
    data = data_of(text) or {}
    if not isinstance(data, dict):
        return None, []
    total = data.get("totalElements")
    if total is None:
        total = data.get("total")
    content = data.get("content") or []
    trace_ids = [item.get("traceId") for item in content if isinstance(item, dict)]
    return total, trace_ids


EXIT_CODES = {"PASS": 0, "FAIL": 1, "BLOCKED": 2, "NOT_RUN": 4}


def session_revoked(status, text):
    """旧会话必须 401 + 401001。

    HTTP 500（后端崩了）和「200 但 data 为空」都不算会话已回收 —— 前者是故障，
    后者分不清是回收还是返回体缺陷，两者都不能给安全结论签名。
    """
    return status == 401 and error_code(text) == 401001


def series_is_available(state):
    """健康值只有 FRESH。

    真实枚举（MetricDataStatus）是 FRESH / NO_DATA / STALE / WAITING_SOURCE /
    WAITING_EVALUATION / WAITING_EXTERNAL / NOT_IMPLEMENTED / UNAVAILABLE ——
    除 FRESH 外一个都不能当「有值」，尤其 STALE（过期）不能因为「不是 NO_DATA」就放过。
    """
    return str(state or "").upper() == "FRESH"


def catalog_unit_for(opener, base, metric_id):
    """单位来自目录（MetricCatalogEntry.unit），不在 MetricQueryResult 里。

    查询结果 DTO 没有顶层 unit 字段；硬要 series.unit 等于拿一个不存在的字段判负。
    """
    status, text, _ = call(opener, "GET", base + "/api/v1/metrics/catalog")
    payload = json_or_text(text)
    entries = payload.get("data") if isinstance(payload, dict) else None
    if not isinstance(entries, list):
        return None, {"http": status, "businessCode": error_code(text), "reason": "catalog has no data array"}
    for entry in entries:
        if isinstance(entry, dict) and entry.get("metricId") == metric_id:
            return entry.get("unit"), {"http": status, "metricId": metric_id,
                                       "unit": entry.get("unit"),
                                       "canonicalName": entry.get("canonicalName")}
    return None, {"http": status, "metricId": metric_id, "reason": "metric not found in catalog"}



def metric_point_count(result):
    series = result.get("series") if isinstance(result.get("series"), dict) else {}
    points = series.get("points") or []
    return len(points) if isinstance(points, list) else 0


def metric_window_usable(result):
    """这次读数能不能参与比较。

    查询失败时 series 为空，`metric_point_count` 会算成 0 —— 把「没读到」当成「0 个点」，
    再跟排空后的正常读数一比，就会凭空得出「点数增加了」的假泄漏。
    """
    return (result.get("http") == 200
            and result.get("businessCode") == 0
            and isinstance(result.get("series"), dict))


# 只有**合同声明的身份字段**可以用于归因。对整段 JSON 做子串搜索会把来源串、窗口描述、
# 甚至另一个样本的文本当成身份证据 —— 那是误归因，不是取证。
IDENTITY_TAG_KEYS = ("agent_id",)


def metric_points_of(result):
    series = result.get("series") if isinstance(result.get("series"), dict) else {}
    points = series.get("points")
    return points if isinstance(points, list) else []


def identity_is_observable(result):
    """治理投影可能把 tags 整个丢掉。丢掉时无法归因，只能保持 NOT_RUN。"""
    for point in metric_points_of(result):
        tags = point.get("tags")
        if isinstance(tags, dict) and any(key in tags for key in IDENTITY_TAG_KEYS):
            return True
    return False


def identity_hits_for(result, marker):
    """按「结构化身份字段 + 精确相等」匹配，返回命中位置。不做子串比较。"""
    hits = []
    for index, point in enumerate(metric_points_of(result)):
        tags = point.get("tags")
        if not isinstance(tags, dict):
            continue
        for key in IDENTITY_TAG_KEYS:
            if key in tags and str(tags[key]) == marker:
                hits.append({"pointIndex": index, "key": key, "value": str(tags[key])})
    return hits


def marker_outside_identity_fields(result, marker, hits):
    """标记在非身份字段里也出现过（来源串、窗口描述、别的 tag 值）。

    这不是泄漏证据，只是提示：字符串碰巧相等不算归因，必须走身份字段。
    """
    if not marker or hits:
        return False
    for point in metric_points_of(result):
        if marker in json.dumps(point, ensure_ascii=False):
            return True
    series = result.get("series") if isinstance(result.get("series"), dict) else {}
    skeleton = {key: value for key, value in series.items() if key != "points"}
    return marker in json.dumps(skeleton, ensure_ascii=False)


def summarize(results):
    """整轮结论：FAIL 必须盖住 BLOCKED。

    已经抓到明确断言失败时，把整轮说成「环境没准备好」会把缺陷洗成 BLOCKED —— 这是最隐蔽
    的一种误绿。优先级：FAIL > BLOCKED > NOT_RUN > PASS。
    SKIP 是「按注册表本条不适用」，不降级；NOT_RUN 是「该判的没判」，必须降级。
    """
    counts = {}
    for item in results:
        counts[item["status"]] = counts.get(item["status"], 0) + 1
    for status in ("FAIL", "BLOCKED", "NOT_RUN"):
        if counts.get(status):
            return status, counts, EXIT_CODES[status]
    return "PASS", counts, EXIT_CODES["PASS"]


def strict_rows_of(status, text):
    """严格解析列表响应。

    「没给 totalElements」和「确实 0 行」是两件事：前者连结果结构都不合法，
    拿它签「零新增」等于探针自己替后端编了个 0。所以结构不合格一律不认。
    """
    payload = json_or_text(text)
    data = payload.get("data") if isinstance(payload, dict) else None
    content = data.get("content") if isinstance(data, dict) else None
    raw_total = data.get("totalElements") if isinstance(data, dict) else None
    total = raw_total if isinstance(raw_total, int) and not isinstance(raw_total, bool) else None
    trace_ids = [item.get("traceId") for item in content
                 if isinstance(item, dict)] if isinstance(content, list) else []
    structure = {
        "http200": status == 200,
        "envelope": isinstance(payload, dict),
        "businessCode0": isinstance(payload, dict) and payload.get("code") == 0,
        "dataObject": isinstance(data, dict),
        "contentArray": isinstance(content, list),
        "totalElementsInt": total is not None,
    }
    content_length = len(content) if isinstance(content, list) else None
    return all(structure.values()), {"http": status, "structure": structure,
                                     "totalElements": total,
                                     "contentLength": content_length,
                                     "contentEmpty": content_length == 0,
                                     "traceIds": trace_ids[:5]}


def zero_rows_proof(opener, base, signal, ident, label):
    """用**该格自己的** traceId 查一次，要求结构合法、总数零、且 content 真的是空数组。

    只判「totalElements=0 且目标 id 不在结果里」不够：`totalElements=0` 却回了几行
    （哪怕是别的 traceId）本身就是矛盾响应，拿它签「零新增」等于替后端圆谎。
    """
    trace_key = ident["trace_id"] if signal == "traces" else ident["log_trace_id"]
    query = "/api/v1/%s?traceId=%s" % (signal, trace_key)
    if signal == "logs":
        query += "&page=0&size=10"
    status, text, _ = call(opener, "GET", base + query)
    ok, detail = strict_rows_of(status, text)
    detail.update({"cell": label, "traceId": trace_key, "marker": ident["marker"]})
    clean = bool(ok and detail["totalElements"] == 0 and detail["contentEmpty"]
                 and trace_key not in detail["traceIds"])
    detail["contradictory"] = bool(detail["totalElements"] == 0 and not detail["contentEmpty"])
    return clean, detail


def finish(args):
    verdict, counts, exit_code = summarize(RESULTS)
    summary = {"base": args.base, "checks": RESULTS, "counts": counts,
               "verdict": verdict, "exitCode": exit_code}
    os.makedirs(os.path.dirname(os.path.abspath(args.out)) or ".", exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(summary, handle, ensure_ascii=False, indent=2)
    for item in RESULTS:
        print("%-8s %-13s %-30s %s" % (item["status"], item["case"], item["legId"],
                                       json.dumps(item["detail"], ensure_ascii=False)))
    print("verdict=%s counts=%s exitCode=%d" % (verdict, json.dumps(counts, ensure_ascii=False), exit_code))
    return exit_code


def metric_window_bounds(now=None):
    """把查询窗口固定下来。

    基线与排空后核对必须用**同一个** from/to：各自取一次「now-1800 .. now-120」会让窗口
    边界随时间滑动，把「窗口已经移出去」伪装成「样本消失了」。
    """
    moment = time.time() if now is None else now
    return {"from": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(moment - 1800)),
            "to": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(moment - 120))}


def query_metric_window(opener, base, timeout_seconds=90.0, interval=5.0, window=None):
    """AIC-ING-04 的取数：每次先重新 GET csrf 再带匹配 X-XSRF-TOKEN（认证后 token 会轮换），
    step 只发 5m（后端只支持 5m），窗口取“已关闭”的桶，最多等到 timeout。
    只返回原始响应，判定放在腿里做 —— 这样 NO_DATA / WAITING / 空 points 都能被逐条看见。
    """
    deadline = time.time() + timeout_seconds
    attempt = 0
    bounds = window or metric_window_bounds()
    result = {"http": None, "businessCode": None, "series": None, "csrfHttp": None,
              "csrfToken": False, "attempts": 0, "window": bounds}
    while True:
        attempt += 1
        csrf_status, token, _csrf_payload = csrf(opener, base)
        headers = {"X-XSRF-TOKEN": token} if token else {}
        body = {
            "metricIds": [CANONICAL_METRIC_ID],
            "from": bounds["from"],
            "to": bounds["to"],
            "step": "5m",
            "systemKey": "mbank-demo",
        }
        status, text, _ = call(opener, "POST", base + "/api/v1/metrics/query/batch", body, headers)
        code = error_code(text)
        data = data_of(text)
        series = None
        if isinstance(data, dict):
            series = data.get(CANONICAL_METRIC_ID)
            if not isinstance(series, dict):
                for value in data.values():
                    if not isinstance(value, dict):
                        continue
                    if (value.get("metricId") in (CANONICAL_METRIC_ID, CANONICAL_METRIC_NAME)
                            or value.get("canonicalName") == CANONICAL_METRIC_NAME):
                        series = value
                        break
        result = {"http": status, "businessCode": code, "series": series,
                  "csrfHttp": csrf_status, "csrfToken": bool(token),
                  "attempts": attempt, "body": text[:300]}
        if status == 200 and code == 0 and isinstance(series, dict):
            points = series.get("points") or []
            if points and series_is_available(series.get("status")):
                break
        if time.time() >= deadline:
            break
        time.sleep(interval)
    return result


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:19090")
    parser.add_argument("--out", required=True)
    parser.add_argument("--secrets-stdin", action="store_true",
                        help="read credentials as a JSON object from stdin instead of the environment")
    parser.add_argument("--wait-seconds", type=float, default=3.0)
    parser.add_argument("--metric-wait-seconds", type=float, default=90.0,
                        help="how long to poll the closed-bucket metric window (0 = single attempt)")
    args = parser.parse_args(argv)

    creds = load_credentials(args)
    base = args.base.rstrip("/")
    arg_wait = args.metric_wait_seconds
    username = creds["username"]

    # ---------- AIC-AUTH-03：先花掉失败预算，再做一次成功登录（避免把账号打到锁定）----------
    anon, _ = opener_with_cookies()
    status, text, _ = call(anon, "GET", base + "/api/v1/traces?limit=1")
    record("AIC-AUTH-03", "unauthenticated-get-401", "no session on a protected GET",
           "PASS" if status == 401 and error_code(text) == 401001 else "FAIL",
           {"http": status, "code": error_code(text), "message": error_message(text)})

    status, text, _ = login(anon, base, None, username, creds["password"])
    record("AIC-AUTH-03", "missing-csrf-403002", "form login without csrf",
           "PASS" if status == 403 and error_code(text) == 403002 else "FAIL",
           {"http": status, "code": error_code(text), "message": error_message(text)})

    # 先确认当前有效口令，才能证明 (c) 的 401002 来自“JSON 提交被拒”，而不是口令错。
    session, effective_secret, must_change, attempts = discover_session(
        base, username, [creds["password"], creds["new_password"]])

    if session is None:
        for leg_id in ("must-change-flag-true", "csrf-issued", "me-identity", "overview-blocked-403"):
            record("AIC-AUTH-01", leg_id, "blocked: no valid credential", "BLOCKED",
                   {"reason": "neither AIC_PASSWORD nor AIC_NEW_PASSWORD authenticates",
                    "attempts": attempts})
        for case_id, legs in (("AIC-AUTH-02", ("change-password-accepted", "old-session-401",
                                               "relogin-with-new-password", "must-change-flag-cleared",
                                               "overview-usable-200")),
                              ("AIC-AUTH-03", ("wrong-password-401002", "json-body-401002",
                                               "form-same-password-200", "negative-jar-still-401")),
                              ("AIC-ING-04", ("query-http-200", "business-code-0", "metric-id-canonical",
                                              "status-available", "points-non-empty", "value-unit-window")),
                              ("AIC-ING-06", ("traces-positive", "traces-no-token-401", "traces-wrong-token-401",
                                              "logs-positive", "logs-no-token-401", "logs-wrong-token-401",
                                              "metrics-positive", "metrics-no-token-401", "metrics-wrong-token-401",
                                              "traces-row-queryable", "logs-row-queryable"))):
            for leg_id in legs:
                record(case_id, leg_id, "blocked: no valid credential", "BLOCKED",
                       {"reason": "login could not be established", "attempts": attempts})
        return finish(args)

    anon_b, _ = opener_with_cookies()
    _status, token_b, _ = csrf(anon_b, base)
    status, text, _ = login(anon_b, base, token_b, username, "definitely-wrong-password")
    record("AIC-AUTH-03", "wrong-password-401002", "matching csrf + wrong password",
           "PASS" if status == 401 and error_code(text) == 401002 else "FAIL",
           {"http": status, "code": error_code(text), "message": error_message(text),
            "hasCsrf": bool(token_b)})

    # 负向 jar 仍须被拒：403 可能是 CSRF 拦截，401/401001 才是“未认证”。
    status, text, _ = call(anon_b, "GET", base + "/api/v1/traces?limit=1")
    record("AIC-AUTH-03", "negative-jar-still-401",
           "the failed-login jar cannot read a protected GET",
           "PASS" if status == 401 and error_code(text) == 401001 else "FAIL",
           {"http": status, "code": error_code(text), "message": error_message(text)})

    anon_c, _ = opener_with_cookies()
    _status, token_c, _ = csrf(anon_c, base)
    status, text, _ = call(anon_c, "POST", base + "/api/v1/auth/login",
                           {"username": username, "password": effective_secret},
                           {"X-XSRF-TOKEN": token_c} if token_c else {})
    record("AIC-AUTH-03", "json-body-401002", "matching csrf + correct password sent as JSON",
           "PASS" if status == 401 and error_code(text) == 401002 else "FAIL",
           {"http": status, "code": error_code(text), "message": error_message(text),
            "hasCsrf": bool(token_c)})

    control, _ = opener_with_cookies()
    _status, token_d, _ = csrf(control, base)
    status, text, _ = login(control, base, token_d, username, effective_secret)
    record("AIC-AUTH-03", "form-same-password-200", "control: the same secret succeeds as a form login",
           "PASS" if status == 200 else "FAIL", {"http": status, "code": error_code(text)})

    # ---------- AIC-AUTH-01：bootstrap 改密链 ----------
    status, token, _ = csrf(session, base)
    record("AIC-AUTH-01", "csrf-issued", "csrf readable for an authenticated session",
           "PASS" if status == 200 and token else "FAIL",
           {"http": status, "hasToken": bool(token)})

    _status, me_text, _ = call(session, "GET", base + "/api/v1/auth/me")
    me = data_of(me_text) or {}
    record("AIC-AUTH-01", "me-identity", "me readable after login with an identity",
           "PASS" if isinstance(me, dict) and me else "FAIL",
           {"fields": sorted(me.keys())[:12] if isinstance(me, dict) else None,
            "mustChangePassword": must_change, "discovery": attempts})

    if must_change is True:
        record("AIC-AUTH-01", "must-change-flag-true", "mustChangePassword is reported true",
               "PASS", {"mustChangePassword": must_change})
        status, text, _ = call(session, "GET", base + "/api/v1/ai/insights/v2/overview?range=30m")
        record("AIC-AUTH-01", "overview-blocked-403",
               "business API blocked while the password change is pending",
               "PASS" if status == 403 else "FAIL", {"http": status, "code": error_code(text)})
    else:
        record("AIC-AUTH-01", "must-change-flag-true",
               "mustChangePassword is reported true (bootstrap password already changed)",
               "SKIP", {"mustChangePassword": must_change,
                        "reason": "bootstrap password already changed; MustChangePasswordFilter not armed"})
        record("AIC-AUTH-01", "overview-blocked-403",
               "business API blocked while the password change is pending", "SKIP",
               {"reason": "flag not armed on this database"})

    # ---------- AIC-AUTH-02：正常改密 + 旧会话回收 ----------
    if must_change is not True:
        for leg_id in ("change-password-accepted", "old-session-401", "relogin-with-new-password",
                       "must-change-flag-cleared", "overview-usable-200"):
            record("AIC-AUTH-02", leg_id, "change-password chain", "SKIP",
                   {"reason": "password already changed on this database; nothing to change"})
    else:
        status, text, _ = call(session, "POST", base + "/api/v1/auth/change-password",
                               {"oldPassword": effective_secret, "newPassword": creds["new_password"]},
                               {"X-XSRF-TOKEN": token} if token else {})
        record("AIC-AUTH-02", "change-password-accepted", "change password accepted with csrf",
               "PASS" if status == 200 else "FAIL", {"http": status, "code": error_code(text)})

        # 旧会话必须 401/401001：空 data 或 HTTP 500 都不算“会话已回收”。
        status, text, _ = call(session, "GET", base + "/api/v1/auth/me")
        record("AIC-AUTH-02", "old-session-401", "old session is really rejected after the change",
               "PASS" if session_revoked(status, text) else "FAIL",
               {"http": status, "code": error_code(text), "message": error_message(text),
                "body": text[:200]})

        fresh, _ = opener_with_cookies()
        _status, token2, _ = csrf(fresh, base)
        status, text, _ = login(fresh, base, token2, username, creds["new_password"])
        record("AIC-AUTH-02", "relogin-with-new-password", "re-login with the new password works",
               "PASS" if status == 200 else "FAIL", {"http": status, "code": error_code(text)})

        _status, me_text, _ = call(fresh, "GET", base + "/api/v1/auth/me")
        me_after = data_of(me_text) or {}
        record("AIC-AUTH-02", "must-change-flag-cleared", "me flag cleared after the change",
               "PASS" if isinstance(me_after, dict) and me_after.get("mustChangePassword") is False else "FAIL",
               {"mustChangePassword": me_after.get("mustChangePassword") if isinstance(me_after, dict) else None})

        status, text, _ = call(fresh, "GET", base + "/api/v1/ai/insights/v2/overview?range=30m")
        record("AIC-AUTH-02", "overview-usable-200", "authorised overview is usable after the change",
               "PASS" if status == 200 else "FAIL", {"http": status, "code": error_code(text)})
        session = fresh
        _status, token, _ = csrf(session, base)

    # ---------- AIC-ING-06：9 格独立身份矩阵 ----------
    # 顺序是硬要求：正向投送 -> 确认落库 -> **固定窗口取基线** -> 六个负向 -> 排空后核对。
    # 基线一旦取在负向之后，泄漏了也会「前后相等」，等于自己把证据做掉。
    machine = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    endpoints = {"traces": "/v1/traces", "metrics": "/v1/metrics", "logs": "/v1/logs"}
    cell_of = {}

    def identity_for(signal, token_kind):
        # 每一格都用自己的载荷：九格复用同一份时，「负向没写进去」无法与「正向那份本来就在」区分。
        tag = "%s-%s-%s" % (signal, token_kind, os.urandom(4).hex())
        return {"tag": tag, "marker": "aic-probe-" + tag,
                "trace_id": os.urandom(16).hex(), "span_id": os.urandom(8).hex(),
                "log_trace_id": os.urandom(16).hex(), "log_span_id": os.urandom(8).hex(),
                "run_id": tag}

    def payload_of(signal, ident):
        return build_ingest_payloads(ident["trace_id"], ident["span_id"],
                                     ident["log_trace_id"], ident["log_span_id"],
                                     ident["run_id"])[signal]

    def send(signal, path, token_kind, headers):
        ident = identity_for(signal, token_kind)
        status, text, _ = call(machine, "POST", base + path, payload_of(signal, ident), headers)
        cell_of[(signal, token_kind)] = {"ident": ident, "http": status,
                                         "code": error_code(text), "text": text}
        return cell_of[(signal, token_kind)]

    headers_of = {"correct": {"Authorization": "Bearer " + creds["ingest_token"]},
                  "none": {}, "wrong": {"Authorization": "Bearer wrong-token"}}

    # --- 1) 正向投送（三个信号各一份自己的载荷）---
    for signal, path in endpoints.items():
        cell = send(signal, path, "correct", headers_of["correct"])
        ok, detail = ingest_verdict(signal, cell["http"], cell["text"])
        detail["ownIdentity"] = {"marker": cell["ident"]["marker"],
                                 "traceId": cell["ident"]["trace_id"]}
        record("AIC-ING-06", signal + "-positive", "%s with a correct token (own payload)" % signal,
               "PASS" if ok else "FAIL", detail)

    time.sleep(args.wait_seconds)

    # --- 2) 确认落库（traces/logs 按自己的 traceId；metrics 取固定窗口基线）---
    positive_trace = cell_of[("traces", "correct")]["ident"]
    status, text, _ = call(session, "GET", base + "/api/v1/traces?traceId=" + positive_trace["trace_id"])
    total, trace_ids = rows_of(text)
    record("AIC-ING-06", "traces-row-queryable", "trace row queryable by its own traceId",
           "PASS" if status == 200 and (total or 0) >= 1 and positive_trace["trace_id"] in trace_ids else "FAIL",
           {"http": status, "totalElements": total, "traceId": positive_trace["trace_id"],
            "matched": positive_trace["trace_id"] in trace_ids})

    positive_log = cell_of[("logs", "correct")]["ident"]
    status, text, _ = call(session, "GET",
                           base + "/api/v1/logs?traceId=" + positive_log["log_trace_id"] + "&page=0&size=10")
    total_logs, log_trace_ids = rows_of(text)
    record("AIC-ING-06", "logs-row-queryable", "log row queryable by its own traceId",
           "PASS" if status == 200 and (total_logs or 0) >= 1 and positive_log["log_trace_id"] in log_trace_ids else "FAIL",
           {"http": status, "totalElements": total_logs, "traceId": positive_log["log_trace_id"],
            "matched": positive_log["log_trace_id"] in log_trace_ids})

    # 固定窗口：基线必须取在**任何负向请求之前**，且排空后核对用同一个 from/to。
    window = metric_window_bounds()
    metric_before = query_metric_window(session, base, timeout_seconds=arg_wait, window=window)

    # --- 3) 六个负向请求（每格自己的载荷与身份，覆盖 3 信号 x 2 种错 token）---
    for signal, path in endpoints.items():
        for token_kind in ("none", "wrong"):
            send(signal, path, token_kind, headers_of[token_kind])

    time.sleep(args.wait_seconds)   # 排空

    # --- 4) 核对：四个负向 traceId 各自查、各自判 ---
    zero_new = {}
    for signal in ("traces", "logs"):
        for token_kind in ("none", "wrong"):
            cell = cell_of[(signal, token_kind)]
            clean, detail = zero_rows_proof(session, base, signal, cell["ident"],
                                            "%s/%s" % (signal, token_kind))
            zero_new[(signal, token_kind)] = {"clean": clean, "proof": detail}

    metric_after = query_metric_window(session, base, timeout_seconds=arg_wait, window=window)
    before_usable = metric_window_usable(metric_before)
    after_usable = metric_window_usable(metric_after)
    points_before = metric_point_count(metric_before) if before_usable else None
    points_after = metric_point_count(metric_after) if after_usable else None
    # 点数变化**不能**证明泄漏：正向数据可能延迟可见、可能有别的合法输入，基线查询失败时
    # 还会被折算成 0。只有「命中该格自己的持久化身份」才算证据；点数变化只记「疑似」。
    suspect = bool(before_usable and after_usable and points_after > points_before)
    identity_observable = identity_is_observable(metric_after)
    metric_diag_base = {"window": window,
                        "baselineUsable": before_usable,
                        "afterUsable": after_usable,
                        "pointsBefore": points_before,
                        "pointsAfter": points_after,
                        "deltaInterpretable": bool(before_usable and after_usable),
                        "suspectLeakFromPointCount": suspect,
                        "identityTagKeys": list(IDENTITY_TAG_KEYS),
                        "identityObservable": identity_observable,
                        "note": ("diagnostic only. A point-count delta is a SUSPECT signal, not proof: "
                                 "delayed-visible positive samples, other legitimate input, or a failed "
                                 "baseline folded to zero all look the same. Attribution is per cell and "
                                 "only via the declared identity tag with an exact value. Neither "
                                 "direction can prove absence")}
    # 逐格归因：两个 metrics 负向格各用自己的 marker 匹配，绝不共用一份结论。
    metric_identity = {}
    for token_kind in ("none", "wrong"):
        marker = cell_of[("metrics", token_kind)]["ident"]["marker"]
        hits = identity_hits_for(metric_after, marker)
        metric_identity[token_kind] = {
            "identityHits": hits,
            "markerOutsideIdentityFields": marker_outside_identity_fields(metric_after, marker, hits),
        }

    # --- 5) 记腿 ---
    for signal in ("traces", "metrics", "logs"):
        for token_kind, suffix in (("none", "no-token-401"), ("wrong", "wrong-token-401")):
            cell = cell_of[(signal, token_kind)]
            rejected = cell["http"] == 401 and cell["code"] == 401001
            detail = {"http": cell["http"], "code": cell["code"], "marker": cell["ident"]["marker"]}
            if signal in ("traces", "logs"):
                proof = zero_new[(signal, token_kind)]
                detail["zeroNewRows"] = proof["proof"]
                if not rejected:
                    status = "FAIL"
                    detail["reason"] = "the token was not rejected as 401/401001"
                elif not proof["clean"]:
                    status = "FAIL"
                    detail["reason"] = "the rejected request still left rows behind"
                else:
                    status = "PASS"
            else:
                # metrics：401 可离线证明，「未写入」不可离线证明（同桶加点数可能不变、标记可能被
                # 治理投影去掉、点数变化还有多种合法解释）⇒ 持久化子门保持未验证。
                # **逐格归因：只认该格自己的身份字段精确值；点数变化只记「疑似」。**
                diag = dict(metric_diag_base)
                diag.update(metric_identity[token_kind])
                diag["cell"] = "metrics/" + token_kind
                detail["zeroNewRowsDiagnostic"] = diag
                detail["persistenceGate"] = "NOT_RUN"
                if not rejected:
                    status = "FAIL"
                    detail["reason"] = "the token was not rejected as 401/401001"
                elif diag["identityHits"]:
                    status = "FAIL"
                    detail["reason"] = ("this cell's own persistence identity appeared in the governed "
                                        "query: " + json.dumps(diag["identityHits"], ensure_ascii=False))
                else:
                    status = "NOT_RUN"
                    detail["rejection"] = "PASS"
                    if not diag["identityObservable"]:
                        detail["identityNotObservable"] = (
                            "the governed projection exposed none of the identity tags "
                            "(%s), so attribution is impossible offline"
                            % ",".join(IDENTITY_TAG_KEYS))
                    if diag["markerOutsideIdentityFields"]:
                        detail["markerOutsideIdentityFields"] = (
                            "the marker string appears in a non-identity field; that is not "
                            "attribution evidence and is deliberately not scored as a leak")
                    if suspect:
                        detail["suspect"] = ("the window point count grew after the rejected request; "
                                             "this is NOT proof of a leak — delayed positive data, "
                                             "another legitimate input and a failed baseline all look "
                                             "the same. Precise per-cell raw-fact check belongs to R2")
                    detail["reason"] = ("401 verified, but persistence stays unverified offline: "
                                        "a new sample may not change the bucket count and tags may be "
                                        "projected away; needs per-cell raw-fact lookup in R2")
            record("AIC-ING-06", "%s-%s" % (signal, suffix),
                   "%s with a %s token (own payload)" % (signal, token_kind), status, detail)

    # ---------- AIC-ING-04：指标查询合同（CSRF + 5m + 已关闭桶 + 值/时间/目录单位）----------
    metric = query_metric_window(session, base, timeout_seconds=args.metric_wait_seconds)
    series = metric.get("series") if isinstance(metric.get("series"), dict) else {}
    points = series.get("points") or []
    state = series.get("status")
    record("AIC-ING-04", "query-http-200", "metric query returns HTTP 200",
           "PASS" if metric.get("http") == 200 else "FAIL",
           {"http": metric.get("http"), "csrfHttp": metric.get("csrfHttp"),
            "hasCsrf": metric.get("csrfToken"), "attempts": metric.get("attempts")})
    record("AIC-ING-04", "business-code-0", "metric query returns business code 0",
           "PASS" if metric.get("businessCode") == 0 else "FAIL",
           {"businessCode": metric.get("businessCode"), "body": metric.get("body")})
    record("AIC-ING-04", "metric-id-canonical",
           "the returned series is the canonical metric (metricId + canonicalName)",
           "PASS" if (series.get("metricId") == CANONICAL_METRIC_ID
                      and series.get("canonicalName") == CANONICAL_METRIC_NAME) else "FAIL",
           {"metricId": series.get("metricId"), "canonicalName": series.get("canonicalName"),
            "expected": {"metricId": CANONICAL_METRIC_ID, "canonicalName": CANONICAL_METRIC_NAME}})
    record("AIC-ING-04", "status-available", "the series status is FRESH (the only healthy state)",
           "PASS" if series_is_available(state) else "FAIL",
           {"status": state, "accepted": "FRESH",
            "rejected": ["NO_DATA", "STALE", "WAITING_SOURCE", "WAITING_EVALUATION",
                         "WAITING_EXTERNAL", "NOT_IMPLEMENTED", "UNAVAILABLE"]})
    record("AIC-ING-04", "points-non-empty", "the series carries at least one closed-bucket point",
           "PASS" if isinstance(points, list) and len(points) > 0 else "FAIL",
           {"points": len(points) if isinstance(points, list) else None})
    # 单位真源是目录：MetricQueryResult 没有顶层 unit 字段，点的时间字段是 timestamp。
    catalog_unit, catalog_detail = catalog_unit_for(session, base, CANONICAL_METRIC_ID)
    numeric = bool(points) and all(
        isinstance(point.get("value"), (int, float)) and not isinstance(point.get("value"), bool)
        for point in points)
    stamps = bool(points) and all(bool(point.get("timestamp")) for point in points)
    record("AIC-ING-04", "value-unit-window",
           "every point has a numeric value and a timestamp; the catalog unit is the governed one",
           "PASS" if (numeric and stamps and str(catalog_unit) == CATALOG_UNIT) else "FAIL",
           {"numeric": numeric, "hasTimestamps": stamps, "catalogUnit": catalog_unit,
            "expectedUnit": CATALOG_UNIT, "catalog": catalog_detail,
            "note": "unit lives in MetricCatalogEntry.unit; MetricQueryResult has no unit field"})

    return finish(args)


if __name__ == "__main__":
    sys.exit(main())
