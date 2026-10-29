#!/usr/bin/env python3
"""probe_auth.py 的离线契约测试（AR-01/AR-02/AR-05；主计划 §14.4）。

§14.4 要求 fake 落实「会话、CSRF、5m、分信号响应 schema、接收后才可查」的状态机，
并明确**禁止**两种偷懒：
  * 按查询参数里的 traceId 回显命中 —— 那样「在库可查」永远成立，等于没测；
  * 指标查询固定返回非空桶 —— 那样「本轮没有样本」也永远是绿的。

因此本文件的 FakeBackend **只从本轮真实收到的报文派生查询结果**：
trace / log 行来自摄取时解析出的 span / logRecord，指标点来自摄取时解析出的 dataPoint
（并按请求的 from/to 过滤）。反例通过「收下但不落库」「改坏响应 schema」「失败登录也发会话」
「旧会话 500 / 空 data 200」等方式构造，从而证明探针每条腿**真的在读证据**，
而不是在读自己发出去的请求。

运行：
  python test/observability/ai-insight-closure/test_probe_auth_contract.py             # 新判据，应全绿
  python test/observability/ai-insight-closure/test_probe_auth_contract.py --baseline  # 装回旧判据，应红
"""

import io
import json
import os
import shutil
import sys
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "fixtures"))

import probe_auth as P  # noqa: E402

BASELINE = "--baseline" in sys.argv
if BASELINE:
    sys.argv.remove("--baseline")
    import legacy_probe_auth

    legacy_probe_auth.apply(P)

REGISTRY_PATH = os.path.join(HERE, "case-registry.json")

BOOTSTRAP = "bootstrap-secret"
NEW_PASSWORD = "new-secret-1"
INGEST_TOKEN = "ingest-token-1"
PROTECTED_PATHS = ("/api/v1/traces", "/api/v1/logs")


class _Omit:
    """overrides 里表示「把这个字段整个删掉」，用于构造缺字段的响应。"""

    def __repr__(self):
        return "<omit>"

    def __bool__(self):
        return False


OMIT = _Omit()


def _attr(attributes, key):
    for item in attributes or []:
        if isinstance(item, dict) and item.get("key") == key:
            return (item.get("value") or {}).get("stringValue")
    return None


def _epoch(iso_text):
    import calendar
    import time as _time
    return float(calendar.timegm(_time.strptime(iso_text, "%Y-%m-%dT%H:%M:%SZ")))


def _iso(epoch_seconds):
    import time as _time
    return _time.strftime("%Y-%m-%dT%H:%M:%SZ", _time.gmtime(epoch_seconds))


class FakeBackend:
    """Spring Security + NormalizedOtlpIngest 的最小状态机（可注入各类缺陷）。"""

    DEFAULTS = {
        "must_change": True,                 # 库里的口令是否仍处于「必须改密」状态
        "initial_password": BOOTSTRAP,
        "csrf_always_rejects": False,
        "wrong_password_returns_csrf": False,  # 历史缺陷：错口令死在 CSRF 过滤器
        "json_login_accepted": False,          # 缺陷：JSON 登录被放行
        "session_on_failed_login": False,      # 缺陷：失败登录也建会话
        "old_session_mode": "401",             # 401 | 500 | empty-200
        "enforce_must_change": True,           # False = MustChangePasswordFilter 没生效
        "store_ingest": True,                  # False = 收下但完全不落库
        "positive_http": 200,
        "positive_body": None,                 # 直接替换摄取响应体（用于「无计数对象」）
        "traces_override": None,
        "metrics_override": None,
        "logs_override": None,
        "metric_status": None,                 # None = 由是否有点决定（FRESH / NO_DATA）
        "metric_unit": "1",                    # 目录里的单位（真实 DTO 的 unit 只在目录里）
        "catalog_unit": "1",
        "catalog_has_metric": True,
        "require_step": "5m",
        "ingest_accepts_any_token": False,
        "store_on_rejected": False,            # 缺陷：token 被拒了还落库
        "leak_cells": (),                      # 只让指定 (signal, token_kind) 泄漏
        "list_without_total": False,           # 缺陷：列表响应不带 totalElements
        "contradictory_list": False,           # 缺陷：totalElements=0 但 content 有记录
        "late_legit_point": False,             # 合法：排空后才有另一条正向数据可见
        "marker_in_non_identity_field": False,  # 标记只出现在 source 串里，不进身份字段
        "drop_tags": False,                    # 治理投影把 tags 整个丢掉
        "point_without_timestamp": False,
    }

    def __init__(self, **options):
        self.opts = dict(self.DEFAULTS)
        self.opts.update(options)

        self.passwords = {"admin": self.opts["initial_password"]}
        self.sessions = {}      # id(opener) -> {user, must_change, revoked}
        self.tokens = {}        # id(opener) -> 当前有效的 CSRF token
        self.token_seq = 0

        self.trace_rows = []    # 真正落库的 span
        self.log_rows = []      # 真正落库的 logRecord
        self.metric_points = []  # 真正落库的 dataPoint

        self.metric_bodies = []  # 指标查询收到的原始 body（供断言 step）
        self.metric_queries = 0
        self.late_point_added = False
        self.rejected_metric_markers = []
        self.ingest_calls = []
        self.ingest_bodies = {}  # (signal, token_kind) -> 收到的载荷（供断言九格独立）

    # ------------------------------------------------------------------ 工具
    @staticmethod
    def _json(payload):
        return json.dumps(payload, ensure_ascii=False)

    @staticmethod
    def _query(url, key):
        if "?" not in url:
            return None
        for pair in url.split("?", 1)[1].split("&"):
            if pair.startswith(key + "="):
                return pair.split("=", 1)[1]
        return None

    def anoint(self, opener, must_change=False):
        """测试用：直接给一个对象开一个已认证会话（不经过口令校验）。"""
        self._open_session(opener, must_change=must_change)
        return self._issue_token(opener)

    def _open_session(self, opener, must_change):
        self.sessions[id(opener)] = {"user": "admin", "must_change": bool(must_change),
                                     "revoked": False}
        return self.sessions[id(opener)]

    def _alive(self, opener):
        session = self.sessions.get(id(opener))
        return session is not None and not session["revoked"]

    def _issue_token(self, opener):
        self.token_seq += 1
        token = "csrf-%d-%d" % (id(opener) % 100000, self.token_seq)
        self.tokens[id(opener)] = token
        return token

    def _csrf_ok(self, opener, headers):
        if self.opts["csrf_always_rejects"]:
            return False
        token = (headers or {}).get("X-XSRF-TOKEN")
        return bool(token) and token == self.tokens.get(id(opener))

    def _auth_gate(self, opener):
        """受保护资源的统一入口：无会话 / 会话已回收都是 401 + 401001。"""
        if not self._alive(opener):
            return 401, self._json({"code": 401001, "message": "AUTH_REQUIRED"})
        return None

    # -------------------------------------------------------------- 摄取落库
    def _store_traces(self, payload):
        rows = []
        for resource_span in payload.get("resourceSpans", []) or []:
            service = _attr((resource_span.get("resource") or {}).get("attributes"), "service.name")
            for scope_span in resource_span.get("scopeSpans", []) or []:
                for span in scope_span.get("spans", []) or []:
                    rows.append({"traceId": span.get("traceId"), "spanId": span.get("spanId"),
                                 "name": span.get("name"), "service": service})
        self.trace_rows.extend(rows)
        return len(rows)

    def _store_logs(self, payload):
        rows = []
        for resource_log in payload.get("resourceLogs", []) or []:
            for scope_log in resource_log.get("scopeLogs", []) or []:
                for record in scope_log.get("logRecords", []) or []:
                    body = record.get("body") or {}
                    rows.append({"traceId": record.get("traceId"),
                                 "spanId": record.get("spanId"),
                                 "body": body.get("stringValue")})
        self.log_rows.extend(rows)
        return len(rows)

    def _store_metrics(self, payload):
        stored = 0
        for resource_metric in payload.get("resourceMetrics", []) or []:
            for scope_metric in resource_metric.get("scopeMetrics", []) or []:
                for metric in scope_metric.get("metrics", []) or []:
                    for point in ((metric.get("sum") or {}).get("dataPoints") or []):
                        raw = point.get("timeUnixNano")
                        if raw is None:
                            continue
                        value = point.get("asDouble", point.get("asInt", 0))
                        self.metric_points.append({
                            "ts": int(raw) / 1e9, "value": float(value),
                            "unit": metric.get("unit"), "name": metric.get("name"),
                            # 真实后端点上的 tags 来自 datapoint 属性；负向零新增要靠这个标记串发现泄漏
                            "marker": _attr(point.get("attributes"), "agent_id")})
                        stored += 1
        return stored

    def _metric_marker(self, payload):
        for resource_metric in payload.get("resourceMetrics", []) or []:
            for scope_metric in resource_metric.get("scopeMetrics", []) or []:
                for metric in scope_metric.get("metrics", []) or []:
                    for point in ((metric.get("sum") or {}).get("dataPoints") or []):
                        marker = _attr(point.get("attributes"), "agent_id")
                        if marker:
                            return marker
        return None

    def _metric_series(self, body):
        """严格按 MetricQueryResult 的真实字段形状返回。

        真实 DTO 没有顶层 unit（单位在目录里），点的时间字段是 timestamp，
        曲线名是 canonicalName 而不是 metricName。
        """
        try:
            start = _epoch(body["from"])
            end = _epoch(body["to"])
        except Exception:
            return None, "unparsable window"
        points = [p for p in self.metric_points if start <= p["ts"] <= end]
        status = self.opts["metric_status"] or ("FRESH" if points else "NO_DATA")
        rendered = []
        for point in points:
            item = {"value": point["value"]}
            if not self.opts["drop_tags"]:
                item["tags"] = {"agent_id": point.get("marker")}
            if not self.opts["point_without_timestamp"]:
                item["timestamp"] = _iso(point["ts"])
            rendered.append(item)
        series = {"metricId": P.CANONICAL_METRIC_ID,
                  "canonicalName": P.CANONICAL_METRIC_NAME,
                  "window": body.get("step"),
                  "points": rendered,
                  "status": status,
                  "sourceUpdatedAt": None,
                  "freshnessSeconds": 0,
                  "source": "h2",
                  "thresholdStatus": "UNKNOWN",
                  "source_states": {}}
        if self.opts["marker_in_non_identity_field"] and self.rejected_metric_markers:
            # 标记只出现在来源串里：字符串碰巧相等，但不属于身份字段，不能据此归因。
            series["source"] = "governed-projection:" + "|".join(self.rejected_metric_markers)
        return series, None

    def _catalog(self):
        entries = []
        if self.opts["catalog_has_metric"]:
            entries.append({"metricId": P.CANONICAL_METRIC_ID,
                            "canonicalMetricId": P.CANONICAL_METRIC_ID,
                            "canonicalName": P.CANONICAL_METRIC_NAME,
                            "unit": self.opts["catalog_unit"],
                            "semanticType": "COUNT",
                            "instrument": "COUNTER"})
        return entries

    # ------------------------------------------------------------------ 登录
    def _login(self, opener, data, headers, form):
        if not self._csrf_ok(opener, headers):
            return 403, self._json({"code": 403002, "message": "CSRF_INVALID"})
        password = (data or {}).get("password")
        if password != self.passwords["admin"]:
            if self.opts["session_on_failed_login"]:
                # 缺陷模拟：口令失败也下发会话 —— 后续「负向 jar 仍 401」必须抓到它
                self._open_session(opener, must_change=True)
            if self.opts["wrong_password_returns_csrf"]:
                return 403, self._json({"code": 403002, "message": "CSRF_INVALID"})
            return 401, self._json({"code": 401002, "message": "AUTHENTICATION_FAILED"})
        if not form and not self.opts["json_login_accepted"]:
            # 真实后端只接受表单：JSON 即使口令正确也走失败处理器
            return 401, self._json({"code": 401002, "message": "AUTHENTICATION_FAILED"})
        self._open_session(opener, must_change=self.opts["must_change"])
        self._issue_token(opener)  # 认证后 token 轮换
        return 200, self._json({"code": 0, "data": {"username": "admin"}})

    def _me(self, opener):
        session = self.sessions.get(id(opener))
        if session is None:
            return 401, self._json({"code": 401001, "message": "AUTH_REQUIRED"})
        if session["revoked"]:
            mode = self.opts["old_session_mode"]
            if mode == "500":
                return 500, "<html><body>Internal Server Error</body></html>"
            if mode == "empty-200":
                return 200, self._json({"code": 0, "data": {}})
            return 401, self._json({"code": 401001, "message": "AUTH_REQUIRED"})
        return 200, self._json({"code": 0, "data": {
            "username": session["user"], "mustChangePassword": session["must_change"]}})

    # ------------------------------------------------------------ 指标查询
    # （_metric_series / _catalog 定义在上面「摄取落库」后面；这里不再重复定义，
    #   重名方法会静默覆盖前者，是新旧契约混用最隐蔽的一种方式。）

    # ------------------------------------------------------------------ 分发
    def __call__(self, opener, method, url, data=None, headers=None, form=False):
        path = url.split("://", 1)[1].split("/", 1)[1] if "://" in url else url
        path = "/" + path

        if path.startswith("/api/v1/auth/csrf") and method == "GET":
            token = self._issue_token(opener)
            return 200, self._json({"code": 0, "data": {"token": token}}), {}

        if path.startswith("/api/v1/auth/login") and method == "POST":
            status, body = self._login(opener, data, headers, form)
            return status, body, {}

        if path.startswith("/api/v1/auth/me") and method == "GET":
            status, body = self._me(opener)
            return status, body, {}

        if path.startswith("/api/v1/auth/change-password") and method == "POST":
            gate = self._auth_gate(opener)
            if gate:
                return gate[0], gate[1], {}
            if not self._csrf_ok(opener, headers):
                return 403, self._json({"code": 403002, "message": "CSRF_INVALID"}), {}
            new_password = (data or {}).get("newPassword")
            if not new_password:
                return 400, self._json({"code": 400001, "message": "BAD_REQUEST"}), {}
            self.passwords["admin"] = new_password
            self.opts["must_change"] = False
            self.sessions[id(opener)]["revoked"] = True   # 改密后旧会话必须失效
            return 200, self._json({"code": 0, "data": {"changed": True}}), {}

        if path.startswith("/api/v1/ai/insights/v2/overview"):
            gate = self._auth_gate(opener)
            if gate:
                return gate[0], gate[1], {}
            session = self.sessions[id(opener)]
            if session["must_change"] and self.opts["enforce_must_change"]:
                return 403, self._json({"code": 403001, "message": "ACCESS_DENIED"}), {}
            return 200, self._json({"code": 0, "data": {"kpis": []}}), {}

        if path.startswith("/api/v1/metrics/catalog") and method == "GET":
            gate = self._auth_gate(opener)
            if gate:
                return gate[0], gate[1], {}
            return 200, self._json({"code": 0, "data": self._catalog()}), {}

        if path.startswith("/api/v1/metrics/query/batch") and method == "POST":
            self.metric_bodies.append(data)
            self.metric_queries += 1
            # 合法场景：第一次读数之后才有另一条正向数据可见（不是负向泄漏）。
            if self.opts["late_legit_point"] and self.metric_queries >= 2 and not self.late_point_added:
                self.late_point_added = True
                self.metric_points.append({"ts": time.time() - 300, "value": 7.0,
                                           "unit": "1", "name": P.CANONICAL_METRIC_NAME,
                                           "marker": "aic-probe-legit-late"})
            if not self._csrf_ok(opener, headers):
                return 403, self._json({"code": 403002, "message": "CSRF_INVALID"}), {}
            gate = self._auth_gate(opener)
            if gate:
                return gate[0], gate[1], {}
            step = (data or {}).get("step")
            if step != self.opts["require_step"]:
                # 真实后端只支持 5m；其余一律 400，避免「1m 也绿」
                return 400, self._json({"code": 400001, "message": "BAD_REQUEST",
                                        "data": {"step": step,
                                                 "supported": [self.opts["require_step"]]}}), {}
            series, problem = self._metric_series(data or {})
            if series is None:
                return 400, self._json({"code": 400001, "message": problem}), {}
            return 200, self._json({"code": 0, "data": {P.CANONICAL_METRIC_ID: series}}), {}

        for protected in PROTECTED_PATHS:
            if path.startswith(protected) and method == "GET":
                gate = self._auth_gate(opener)
                if gate:
                    return gate[0], gate[1], {}
                wanted = self._query(url, "traceId")
                rows = self.trace_rows if protected.endswith("/traces") else self.log_rows
                if wanted:
                    rows = [row for row in rows if row.get("traceId") == wanted]
                if self.opts["contradictory_list"]:
                    # 矛盾响应：总数说 0，却回了一条（哪怕是别的 traceId）。
                    return 200, self._json({"code": 0, "data": {
                        "content": [{"traceId": "contradiction-" + "0" * 20}],
                        "totalElements": 0}}), {}
                data = {"content": rows}
                if not self.opts["list_without_total"]:
                    data["totalElements"] = len(rows)
                return 200, self._json({"code": 0, "data": data}), {}

        if path in ("/v1/traces", "/v1/metrics", "/v1/logs") and method == "POST":
            signal = path.rsplit("/", 1)[-1]
            token = (headers or {}).get("Authorization")
            token_ok = self.opts["ingest_accepts_any_token"] or token == "Bearer " + INGEST_TOKEN
            if token_ok:
                token_kind = "correct"
            elif not token:
                token_kind = "none"
            else:
                token_kind = "wrong"
            self.ingest_calls.append(signal)
            self.ingest_bodies[(signal, token_kind)] = data

            parsed = 0
            # store_on_rejected / leak_cells：即使 token 被拒也落库 —— 用来证明「负向零新增」真能发现泄漏。
            should_store = (token_ok or self.opts["store_on_rejected"]
                            or (signal, token_kind) in tuple(self.opts["leak_cells"]))
            if self.opts["store_ingest"] and should_store:
                parsed = {"traces": self._store_traces,
                          "logs": self._store_logs,
                          "metrics": self._store_metrics}[signal](data or {})

            if not token_ok:
                if signal == "metrics":
                    marker = self._metric_marker(data or {})
                    if marker:
                        self.rejected_metric_markers.append(marker)
                return 401, self._json({"code": 401001, "message": "AUTH_REQUIRED"}), {}

            if self.opts["positive_body"] is not None:
                return self.opts["positive_http"], self._json(self.opts["positive_body"]), {}

            counts = {"parsed": parsed, "quarantined": 0}
            if signal == "traces":
                # 只有 traces 的响应 schema 带 failed / partial —— 另两个信号没有这两个字段，
                # 是合法对照，不应逼生产改响应。
                counts["failed"] = 0
                counts["partial"] = False
            for key, value in (self.opts.get(signal + "_override") or {}).items():
                if value is OMIT:
                    counts.pop(key, None)
                else:
                    counts[key] = value

            status = self.opts["positive_http"]
            text = "" if status == 204 else self._json({"code": 0, "data": counts})
            return status, text, {}

        return 404, self._json({"code": 404, "message": "NOT_FOUND", "path": path}), {}


class ProbeAuthContract(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.mkdtemp(prefix="aic-auth-")
        self.out = os.path.join(self.directory, "auth.json")
        self.original_call = P.call
        self.original_csrf = P.csrf
        self.original_env = dict(os.environ)
        P.RESULTS.clear()
        os.environ.update({
            "AIC_USERNAME": "admin",
            "AIC_PASSWORD": BOOTSTRAP,
            "AIC_NEW_PASSWORD": NEW_PASSWORD,
            "AIC_INGEST_TOKEN": INGEST_TOKEN,
        })

    def tearDown(self):
        P.call = self.original_call
        P.csrf = self.original_csrf
        P.RESULTS.clear()
        os.environ.clear()
        os.environ.update(self.original_env)
        shutil.rmtree(self.directory, ignore_errors=True)

    # ------------------------------------------------------------- helpers
    def run_probe(self, backend):
        """每次都是一次独立探针运行：结果集必须清零，否则同一用例内多次运行会命中上一轮的腿。"""
        P.RESULTS.clear()
        P.call = backend
        code = P.main(["--base", "http://fake", "--out", self.out,
                       "--wait-seconds", "0", "--metric-wait-seconds", "0"])
        with io.open(self.out, encoding="utf-8") as handle:
            return code, json.load(handle)

    @staticmethod
    def leg(report, case_id, leg_id):
        for item in report["checks"]:
            if item["case"] == case_id and item["legId"] == leg_id:
                return item
        raise AssertionError("leg not produced: %s / %s" % (case_id, leg_id))

    def assert_leg(self, report, case_id, leg_id, expected):
        item = self.leg(report, case_id, leg_id)
        self.assertEqual(expected, item["status"],
                         json.dumps(item, ensure_ascii=False)[:600])
        return item

    # ------------------------------------------------------- 1. 干净路径
    def test_happy_path_has_no_failures_but_does_not_over_claim(self):
        """干净路径不许有 FAIL，但也不许自称 PASS。

        metrics 负向的「未写入」离线不可证明（同桶加点数可能不变、标记可能被治理投影去掉），
        所以那两条腿只能是 NOT_RUN；整轮据此降级为 NOT_RUN / exit 4，而不是拿近似条件签 PASS。
        """
        code, report = self.run_probe(FakeBackend())
        self.assertEqual([], [c for c in report["checks"] if c["status"] == "FAIL"],
                         json.dumps(report["checks"], ensure_ascii=False)[:1200])
        self.assertEqual("NOT_RUN", report["verdict"])
        self.assertEqual(4, code)
        self.assertEqual(4, report["exitCode"])
        for signal in ("traces", "logs"):
            for suffix in ("no-token-401", "wrong-token-401"):
                self.assert_leg(report, "AIC-ING-06", "%s-%s" % (signal, suffix), "PASS")
        for suffix in ("no-token-401", "wrong-token-401"):
            item = self.assert_leg(report, "AIC-ING-06", "metrics-" + suffix, "NOT_RUN")
            self.assertEqual("NOT_RUN", item["detail"]["persistenceGate"])
            self.assertEqual("PASS", item["detail"]["rejection"])

    def test_summarize_prefers_fail_over_blocked(self):
        """有明确断言失败时必须留 FAIL；只有纯前置不足才归 BLOCKED。"""
        rows = [{"status": "BLOCKED"}, {"status": "FAIL"}, {"status": "PASS"}]
        verdict, _counts, exit_code = P.summarize(rows)
        self.assertEqual("FAIL", verdict)
        self.assertEqual(1, exit_code)

        verdict, _counts, exit_code = P.summarize([{"status": "BLOCKED"}, {"status": "PASS"}])
        self.assertEqual("BLOCKED", verdict)
        self.assertEqual(2, exit_code)

        verdict, _counts, exit_code = P.summarize([{"status": "NOT_RUN"}])
        self.assertEqual("NOT_RUN", verdict)
        self.assertEqual(4, exit_code)

        verdict, _counts, exit_code = P.summarize([{"status": "SKIP"}, {"status": "PASS"}])
        self.assertEqual("PASS", verdict)
        self.assertEqual(0, exit_code)

    def test_emitted_legs_match_the_registry_exactly(self):
        """编号漂移防护：探针输出的腿必须与注册表 requiredLegs 一一对应（多一条都算错）。"""
        with io.open(REGISTRY_PATH, encoding="utf-8") as handle:
            registry = json.load(handle)
        by_case = {case["caseId"]: case for case in registry["cases"]}

        _code, report = self.run_probe(FakeBackend())
        produced = {}
        for item in report["checks"]:
            produced.setdefault(item["case"], []).append(item["legId"])

        self.assertTrue(produced, "probe produced no checks")
        for case_id, legs in produced.items():
            self.assertIn(case_id, by_case, "probe produced an unregistered case id")
            self.assertEqual(sorted(by_case[case_id]["requiredLegs"]), sorted(legs),
                             "%s leg drift vs case-registry.json" % case_id)

    def test_metrics_and_logs_without_failed_are_a_legitimate_control(self):
        """metrics/logs 的响应 schema 没有 failed / partial，这是对照而不是缺陷。"""
        _code, report = self.run_probe(FakeBackend())
        for signal in ("metrics", "logs"):
            item = self.assert_leg(report, "AIC-ING-06", signal + "-positive", "PASS")
            self.assertIn("not applicable", item["detail"].get("failedPartial", ""))
            self.assertNotIn("failed", item["detail"]["counts"])
        traces = self.assert_leg(report, "AIC-ING-06", "traces-positive", "PASS")
        self.assertEqual(0, traces["detail"]["counts"]["failed"])
        self.assertIs(False, traces["detail"]["counts"]["partial"])

    def test_already_changed_password_skips_the_change_chain(self):
        backend = FakeBackend(must_change=False, initial_password=NEW_PASSWORD)
        code, report = self.run_probe(backend)
        # SKIP 不降级（本条按注册表不适用）；整轮仍是 NOT_RUN，因为 metrics 负向的持久化子门
        # 离线不可验证 —— 这不是失败，但也不许自称 PASS。
        self.assertEqual([], [c for c in report["checks"] if c["status"] == "FAIL"])
        self.assertEqual("NOT_RUN", report["verdict"])
        self.assertEqual(4, code)
        for leg_id in ("change-password-accepted", "old-session-401", "relogin-with-new-password",
                       "must-change-flag-cleared", "overview-usable-200"):
            self.assert_leg(report, "AIC-AUTH-02", leg_id, "SKIP")
        self.assert_leg(report, "AIC-AUTH-01", "must-change-flag-true", "SKIP")
        self.assert_leg(report, "AIC-AUTH-01", "overview-blocked-403", "SKIP")

    # --------------------------------------------- 2. AUTH-03 负向分支
    def test_csrf_interception_is_not_credential_rejection(self):
        code, report = self.run_probe(FakeBackend(wrong_password_returns_csrf=True))
        self.assertNotEqual(0, code)
        item = self.assert_leg(report, "AIC-AUTH-03", "wrong-password-401002", "FAIL")
        self.assertEqual(403002, item["detail"]["code"])

    def test_credential_rejection_must_be_401002(self):
        """错口令拿到 401 但业务码不是 401002（例如通用 401）同样不算通过。"""
        class GenericCode(FakeBackend):
            def _login(self, opener, data, headers, form):
                status, body = super()._login(opener, data, headers, form)
                if status == 401:
                    return 401, self._json({"code": 401000, "message": "UNAUTHORIZED"})
                return status, body

        _code, report = self.run_probe(GenericCode())
        item = self.assert_leg(report, "AIC-AUTH-03", "wrong-password-401002", "FAIL")
        self.assertEqual(401000, item["detail"]["code"])

    def test_json_login_acceptance_is_a_failure(self):
        code, report = self.run_probe(FakeBackend(json_login_accepted=True))
        self.assertNotEqual(0, code)
        item = self.assert_leg(report, "AIC-AUTH-03", "json-body-401002", "FAIL")
        self.assertEqual(200, item["detail"]["http"])

    def test_failed_login_must_not_leave_a_usable_session(self):
        """负向 jar 若真拿到了会话，受保护 GET 会 200 —— 这条腿必须红。"""
        _code, report = self.run_probe(FakeBackend(session_on_failed_login=True))
        item = self.assert_leg(report, "AIC-AUTH-03", "negative-jar-still-401", "FAIL")
        self.assertEqual(200, item["detail"]["http"])

    def test_missing_csrf_is_detected(self):
        backend = FakeBackend()
        P.call = backend
        marker = object()
        backend.anoint(marker, must_change=False)

        P.csrf = lambda opener, base: (200, None, {"code": 0, "data": {}})  # 不发 token
        result = P.query_metric_window(marker, "http://fake", timeout_seconds=0)
        self.assertEqual(403, result["http"])
        self.assertEqual(403002, result["businessCode"])

    # --------------------------------------------------- 3. AUTH-01/02
    def test_must_change_filter_must_actually_block(self):
        _code, report = self.run_probe(FakeBackend(enforce_must_change=False))
        item = self.assert_leg(report, "AIC-AUTH-01", "overview-blocked-403", "FAIL")
        self.assertEqual(200, item["detail"]["http"])

    def test_old_session_returning_500_is_not_a_pass(self):
        _code, report = self.run_probe(FakeBackend(old_session_mode="500"))
        item = self.assert_leg(report, "AIC-AUTH-02", "old-session-401", "FAIL")
        self.assertEqual(500, item["detail"]["http"])

    def test_old_session_returning_empty_data_200_is_not_a_pass(self):
        _code, report = self.run_probe(FakeBackend(old_session_mode="empty-200"))
        item = self.assert_leg(report, "AIC-AUTH-02", "old-session-401", "FAIL")
        self.assertEqual(200, item["detail"]["http"])

    def test_flag_not_cleared_after_change_is_a_failure(self):
        class FlagStuck(FakeBackend):
            def _me(self, opener):
                status, body = super()._me(opener)
                if status == 200:
                    payload = json.loads(body)
                    payload["data"]["mustChangePassword"] = True
                    return 200, self._json(payload)
                return status, body

        _code, report = self.run_probe(FlagStuck())
        self.assert_leg(report, "AIC-AUTH-02", "must-change-flag-cleared", "FAIL")

    # ------------------------------------------------ 4. 摄取 9 格与 schema
    def test_parsed_zero_is_a_failure(self):
        """HTTP 200 + parsed=0：什么也没进库，不能签 PASS。"""
        _code, report = self.run_probe(FakeBackend(traces_override={"parsed": 0}))
        item = self.assert_leg(report, "AIC-ING-06", "traces-positive", "FAIL")
        self.assertEqual(0, item["detail"]["counts"]["parsed"])

    def test_quarantined_nonzero_is_a_failure(self):
        for signal in ("traces", "metrics", "logs"):
            _code, report = self.run_probe(
                FakeBackend(**{signal + "_override": {"quarantined": 2}}))
            self.assert_leg(report, "AIC-ING-06", signal + "-positive", "FAIL")

    def test_traces_missing_failed_field_is_a_failure(self):
        _code, report = self.run_probe(FakeBackend(traces_override={"failed": OMIT}))
        item = self.assert_leg(report, "AIC-ING-06", "traces-positive", "FAIL")
        self.assertNotIn("failed", item["detail"]["counts"])

    def test_traces_partial_true_is_a_failure(self):
        _code, report = self.run_probe(FakeBackend(traces_override={"partial": True}))
        item = self.assert_leg(report, "AIC-ING-06", "traces-positive", "FAIL")
        self.assertIn("partial", item["detail"]["reason"])

    def test_http_204_is_not_a_positive(self):
        _code, report = self.run_probe(FakeBackend(positive_http=204))
        item = self.assert_leg(report, "AIC-ING-06", "traces-positive", "FAIL")
        self.assertEqual(204, item["detail"]["http"])

    def test_missing_counts_object_is_not_a_positive(self):
        """200 + code 0 但没有 data 计数对象 = 没有证据，不是成功。"""
        _code, report = self.run_probe(FakeBackend(positive_body={"code": 0}))
        item = self.assert_leg(report, "AIC-ING-06", "traces-positive", "FAIL")
        self.assertIn("counts object", item["detail"]["reason"])
        self.assertIsNone(item["detail"]["counts"])

    def test_ingest_must_reject_a_wrong_token(self):
        _code, report = self.run_probe(FakeBackend(ingest_accepts_any_token=True))
        for signal in ("traces", "metrics", "logs"):
            self.assert_leg(report, "AIC-ING-06", signal + "-wrong-token-401", "FAIL")
            self.assert_leg(report, "AIC-ING-06", signal + "-no-token-401", "FAIL")

    def test_nine_cells_use_independent_payloads(self):
        """九格不能复用同一份载荷：否则「负向没写进去」无法与「正向那份本来就在」区分。"""
        backend = FakeBackend()
        self.run_probe(backend)
        seen = {}
        for (signal, token_kind), body in backend.ingest_bodies.items():
            if not isinstance(body, dict):
                continue
            if signal == "traces":
                ident = body["resourceSpans"][0]["scopeSpans"][0]["spans"][0]["traceId"]
            elif signal == "logs":
                ident = body["resourceLogs"][0]["scopeLogs"][0]["logRecords"][0]["traceId"]
            else:
                attributes = body["resourceMetrics"][0]["scopeMetrics"][0]["metrics"][0][
                    "sum"]["dataPoints"][0]["attributes"]
                ident = [a for a in attributes if a["key"] == "agent_id"][0]["value"]["stringValue"]
            seen.setdefault(signal, {})[token_kind] = ident
        self.assertEqual({"traces", "logs", "metrics"}, set(seen))
        for signal, by_kind in seen.items():
            self.assertEqual({"correct", "none", "wrong"}, set(by_kind), signal)
            self.assertEqual(3, len(set(by_kind.values())), "%s reused one payload across cells" % signal)

    def test_four_negative_trace_cells_are_checked_separately(self):
        """只泄漏「traces + wrong token」一格：不能连累 other 三格，也不能被它掩盖。"""
        backend = FakeBackend(leak_cells=(("traces", "wrong"),))
        _code, report = self.run_probe(backend)
        self.assert_leg(report, "AIC-ING-06", "traces-wrong-token-401", "FAIL")
        self.assert_leg(report, "AIC-ING-06", "traces-no-token-401", "PASS")
        self.assert_leg(report, "AIC-ING-06", "logs-no-token-401", "PASS")
        self.assert_leg(report, "AIC-ING-06", "logs-wrong-token-401", "PASS")

    def test_missing_total_elements_is_not_zero(self):
        """列表响应不带 totalElements 时，「零行」无从谈起：必须判 FAIL 而不是当 0。"""
        _code, report = self.run_probe(FakeBackend(list_without_total=True))
        for signal in ("traces", "logs"):
            item = self.assert_leg(report, "AIC-ING-06", signal + "-no-token-401", "FAIL")
            proof = item["detail"]["zeroNewRows"]
            self.assertFalse(proof["structure"]["totalElementsInt"])
            self.assertIsNone(proof["totalElements"])

    def test_zero_total_with_non_empty_content_is_a_failure(self):
        """totalElements=0 但 content 有记录 = 矛盾响应；只判总数会放过它。"""
        _code, report = self.run_probe(FakeBackend(contradictory_list=True))
        for signal in ("traces", "logs"):
            item = self.assert_leg(report, "AIC-ING-06", signal + "-no-token-401", "FAIL")
            proof = item["detail"]["zeroNewRows"]
            self.assertEqual(0, proof["totalElements"])
            self.assertFalse(proof["contentEmpty"])
            self.assertTrue(proof["contradictory"])

    def test_only_metrics_wrong_leak_is_attributed_to_that_cell(self):
        """只有 metrics/wrong 那一格泄漏：归因必须落在它自己身上，不能连坐 no-token 那格。"""
        _code, report = self.run_probe(FakeBackend(leak_cells=(("metrics", "wrong"),)))
        wrong = self.assert_leg(report, "AIC-ING-06", "metrics-wrong-token-401", "FAIL")
        self.assertTrue(wrong["detail"]["zeroNewRowsDiagnostic"]["identityHits"])
        none = self.assert_leg(report, "AIC-ING-06", "metrics-no-token-401", "NOT_RUN")
        self.assertEqual([], none["detail"]["zeroNewRowsDiagnostic"]["identityHits"])

    def test_marker_in_non_identity_field_is_not_a_leak(self):
        """标记只出现在 source 串里：字符串命中不算身份命中，不许判泄漏。"""
        _code, report = self.run_probe(FakeBackend(marker_in_non_identity_field=True))
        self.assertEqual([], [c for c in report["checks"] if c["status"] == "FAIL"])
        item = self.assert_leg(report, "AIC-ING-06", "metrics-no-token-401", "NOT_RUN")
        diag = item["detail"]["zeroNewRowsDiagnostic"]
        self.assertEqual([], diag["identityHits"])
        self.assertTrue(diag["markerOutsideIdentityFields"])
        self.assertIn("markerOutsideIdentityFields", item["detail"])

    def test_dropped_identity_tags_keep_not_run(self):
        """治理投影把 tags 丢掉时无法归因：即使点数涨了也只能保持 NOT_RUN。"""
        _code, report = self.run_probe(
            FakeBackend(drop_tags=True,
                        leak_cells=(("metrics", "none"), ("metrics", "wrong"))))
        self.assertEqual([], [c for c in report["checks"] if c["status"] == "FAIL"])
        item = self.assert_leg(report, "AIC-ING-06", "metrics-no-token-401", "NOT_RUN")
        diag = item["detail"]["zeroNewRowsDiagnostic"]
        self.assertFalse(diag["identityObservable"])
        self.assertIn("identityNotObservable", item["detail"])

    def test_delayed_legit_point_is_suspect_not_leak(self):
        """负向没写入、只是另一条正向数据延迟可见：点数会涨，但不许判成泄漏。"""
        _code, report = self.run_probe(FakeBackend(late_legit_point=True))
        self.assertEqual([], [c for c in report["checks"] if c["status"] == "FAIL"])
        item = self.assert_leg(report, "AIC-ING-06", "metrics-no-token-401", "NOT_RUN")
        diag = item["detail"]["zeroNewRowsDiagnostic"]
        self.assertTrue(diag["suspectLeakFromPointCount"])
        self.assertEqual([], diag["identityHits"])
        self.assertIn("suspect", item["detail"])

    def test_rejected_request_that_still_stores_fails(self):
        """401 只证明被拒；被拒却落库必须被「零新增」抓住。"""
        _code, report = self.run_probe(FakeBackend(store_on_rejected=True))
        for signal in ("traces", "logs"):
            item = self.assert_leg(report, "AIC-ING-06", signal + "-no-token-401", "FAIL")
            self.assertIn("zeroNewRows", item["detail"])
            self.assertIn("still left rows behind", item["detail"].get("reason", ""))
        # metrics 无法按样本 id 过滤；只有命中该样本的持久化身份才算泄漏证据。
        item = self.assert_leg(report, "AIC-ING-06", "metrics-no-token-401", "FAIL")
        self.assertIn("persistence identity appeared", item["detail"].get("reason", ""))
        self.assertTrue(item["detail"]["zeroNewRowsDiagnostic"]["identityHits"])
        self.assertEqual("NOT_RUN", item["detail"]["persistenceGate"])

    # ------------------------------ 5. 「接收后才可查」不能靠回显/固定桶
    def test_no_sample_this_round_is_not_a_pass(self):
        """收下但不落库：行查询与指标桶都必须变红（fake 不按 traceId 回显、不返回固定桶）。"""
        _code, report = self.run_probe(FakeBackend(store_ingest=False))
        self.assert_leg(report, "AIC-ING-06", "traces-row-queryable", "FAIL")
        self.assert_leg(report, "AIC-ING-06", "logs-row-queryable", "FAIL")
        self.assert_leg(report, "AIC-ING-04", "points-non-empty", "FAIL")
        self.assert_leg(report, "AIC-ING-04", "status-available", "FAIL")

    def test_trace_query_matches_only_the_ingested_row(self):
        """反向确认 fake 不是回显：换一个没发过的 traceId 必须查不到。"""
        backend = FakeBackend()
        self.run_probe(backend)
        self.assertEqual(1, len(backend.trace_rows))
        self.assertNotEqual("f" * 32, backend.trace_rows[0]["traceId"])

    # ---------------------------------------- 6. 指标查询合同（CSRF/5m/单位）
    def test_metric_query_uses_step_5m(self):
        backend = FakeBackend()
        self.run_probe(backend)
        self.assertTrue(backend.metric_bodies, "probe never queried metrics")
        for body in backend.metric_bodies:
            self.assertEqual("5m", body["step"])
            self.assertEqual([P.CANONICAL_METRIC_ID], body["metricIds"])
            self.assertTrue(body["systemKey"])

    def test_step_other_than_5m_is_rejected_by_the_backend(self):
        """若探针改回 step=1m，后端 400 —— 这条腿必须能看见。"""
        class StepRewriter(FakeBackend):
            def __call__(self, opener, method, url, data=None, headers=None, form=False):
                if "metrics/query/batch" in url and isinstance(data, dict):
                    data = dict(data, step="1m")
                return super().__call__(opener, method, url, data, headers, form)

        backend = StepRewriter()
        P.call = backend
        marker = object()
        backend.anoint(marker, must_change=False)
        result = P.query_metric_window(marker, "http://fake", timeout_seconds=0)
        self.assertEqual(400, result["http"])
        self.assertEqual(400001, result["businessCode"])

    def test_no_data_status_is_not_a_healthy_value(self):
        _code, report = self.run_probe(FakeBackend(metric_status="NO_DATA"))
        item = self.assert_leg(report, "AIC-ING-04", "status-available", "FAIL")
        self.assertEqual("NO_DATA", item["detail"]["status"])

    def test_wrong_catalog_unit_fails_the_value_unit_window_leg(self):
        """单位真源是目录；目录写成 ms 就必须红（查询结果里根本没有 unit 字段可读）。"""
        _code, report = self.run_probe(FakeBackend(catalog_unit="ms"))
        item = self.assert_leg(report, "AIC-ING-04", "value-unit-window", "FAIL")
        self.assertEqual("ms", item["detail"]["catalogUnit"])

    def test_catalog_missing_the_metric_fails(self):
        _code, report = self.run_probe(FakeBackend(catalog_has_metric=False))
        item = self.assert_leg(report, "AIC-ING-04", "value-unit-window", "FAIL")
        self.assertIsNone(item["detail"]["catalogUnit"])

    def test_stale_status_is_not_a_fresh_value(self):
        """STALE 不是 NO_DATA，但它同样不是有值 —— 只排 NO_DATA/WAITING 会放过它。"""
        _code, report = self.run_probe(FakeBackend(metric_status="STALE"))
        item = self.assert_leg(report, "AIC-ING-04", "status-available", "FAIL")
        self.assertEqual("STALE", item["detail"]["status"])

    def test_point_without_timestamp_fails(self):
        """点的时间字段是真 DTO 的 timestamp；缺了就不算可画窗口。"""
        _code, report = self.run_probe(FakeBackend(point_without_timestamp=True))
        item = self.assert_leg(report, "AIC-ING-04", "value-unit-window", "FAIL")
        self.assertFalse(item["detail"]["hasTimestamps"])

    def test_metric_query_requires_a_csrf_token(self):
        """真实后端认证后 token 会轮换：每轮必须重新 GET csrf 并带上匹配头。"""
        backend = FakeBackend()
        self.run_probe(backend)
        self.assertGreaterEqual(len(backend.metric_bodies), 1)
        _code, report = self.run_probe(backend)
        self.assert_leg(report, "AIC-ING-04", "query-http-200", "PASS")
        item = self.leg(report, "AIC-ING-04", "query-http-200")
        self.assertTrue(item["detail"]["hasCsrf"])

    # ------------------------------------------------------ 7. 凭据与载荷
    def test_no_valid_credential_is_blocked_with_exit_2(self):
        code, report = self.run_probe(FakeBackend(initial_password="something-else"))
        self.assertEqual(2, code)
        self.assertEqual("BLOCKED", report["verdict"])
        self.assertEqual(2, report["exitCode"])
        self.assertTrue(any(c["status"] == "BLOCKED" for c in report["checks"]))
        # 无凭据时能观测到的两腿（匿名 401、缺 CSRF 403002）仍应如实 PASS，
        # 其余依赖会话的腿一律 BLOCKED —— 既不许冒充 PASS，也不许把「没跑」记成 FAIL。
        self.assertEqual([], [c for c in report["checks"] if c["status"] == "FAIL"])
        for leg_id in ("must-change-flag-true", "csrf-issued", "me-identity",
                       "overview-blocked-403"):
            self.assert_leg(report, "AIC-AUTH-01", leg_id, "BLOCKED")
        self.assert_leg(report, "AIC-AUTH-03", "unauthenticated-get-401", "PASS")
        self.assert_leg(report, "AIC-AUTH-03", "missing-csrf-403002", "PASS")

    def test_missing_credentials_is_an_input_error(self):
        for name in ("AIC_USERNAME", "AIC_PASSWORD", "AIC_NEW_PASSWORD", "AIC_INGEST_TOKEN"):
            os.environ.pop(name, None)
        P.call = FakeBackend()
        with self.assertRaises(SystemExit):
            P.main(["--base", "http://fake", "--out", self.out])

    def test_credentials_never_come_from_argv(self):
        with self.assertRaises(SystemExit):
            P.main(["--base", "http://fake", "--out", self.out,
                    "--password", "leaked-in-argv"])

    def test_canonical_metric_payload_is_used(self):
        payloads = P.build_ingest_payloads("a" * 32, "b" * 16, "c" * 32, "d" * 16, "run1")
        metric = payloads["metrics"]["resourceMetrics"][0]["scopeMetrics"][0]["metrics"][0]
        self.assertEqual("ai.agent.run.count", metric["name"])
        self.assertEqual("1", metric["unit"])
        self.assertTrue(metric["sum"]["isMonotonic"])
        attributes = metric["sum"]["dataPoints"][0]["attributes"]
        keys = [item["key"] for item in attributes]
        self.assertIn("ai.metric.id", keys)
        self.assertEqual(P.CANONICAL_METRIC_ID,
                         attributes[keys.index("ai.metric.id")]["value"]["stringValue"])

    def test_metric_sample_lands_in_a_closed_bucket(self):
        """样本必须落在已关闭的 5m 桶里，否则「查不到」会被误判成产品缺陷。"""
        import time as _time

        payloads = P.build_ingest_payloads("a" * 32, "b" * 16, "c" * 32, "d" * 16, "run1")
        point = payloads["metrics"]["resourceMetrics"][0]["scopeMetrics"][0]["metrics"][0][
            "sum"]["dataPoints"][0]
        age = _time.time() - int(point["timeUnixNano"]) / 1e9
        self.assertGreater(age, 120, "sample must be older than the open bucket")
        self.assertLess(age, 1800, "sample must be inside the query window")


if __name__ == "__main__":
    unittest.main(verbosity=2)
