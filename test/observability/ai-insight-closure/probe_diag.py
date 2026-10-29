#!/usr/bin/env python3
"""AI 洞察遗留整改 · 三信号诊断探针（1022 §4）。

用途：对一个已经在跑的隔离 Collector 发送人工最小 OTLP 载荷，验证
  * 三信号 entry / proc 两条诊断支路都有样本，主链独立接收；
  * 环境名补全只发生在 proc（入口缺失 → proc=demo；入口 staging → proc=staging）；
  * 显式 system_code 原样保留、未登记编码也不被改写（是否登记由后端解析另验）；
  * 诊断白名单是真删键：string / int / bool / array / map / double / bytes 全部不残留，
    log body 固定为 [BODY_ELIDED]，scope 属性清空，**span.status.message 与
    metric.description 置空，exemplar.filteredAttributes 清空**；
  * **带 links 的 span 整条不进诊断副本**（0.156 无 links 属性裁剪上下文），主链不受影响；
  * health span 的支路差异可由 filter/drop_noise 规则解释；
  * 证据文件缺文件 / 空文件 / 坏 JSON 一律显式判负（AR-03），不吞解析错误。

只读本机文件与本地端口，不连数据库，不写生产数据。
退出码：0 = 全部断言通过；1 = 有断言失败；2 = 输入/环境错误。
"""

import argparse
import base64
import json
import os
import random
import sys
import time
import urllib.error
import urllib.request

ALLOWED_RESOURCE_KEYS = {
    "service.name",
    "system_code",
    "deployment.environment.name",
    "telemetry.sdk.name",
    "telemetry.sdk.language",
    "telemetry.sdk.version",
}
ALLOWED_SPAN_KEYS = {"ai.metric.id"}
ALLOWED_LOG_KEYS = {"ai.metric.id"}
ALLOWED_DATAPOINT_KEYS = {"ai.metric.id"}
METRIC_DATA_KEYS = ("sum", "gauge", "histogram", "exponentialHistogram", "summary")
FORBIDDEN_MARKERS = ("PROBE_SECRET_STRING", "PROBE_SECRET_BODY", "PROBE_SECRET_NESTED",
                     "PROBE_SECRET_STATUS", "PROBE_SECRET_DESCRIPTION")

SIGNAL_PATHS = {"traces": "/v1/traces", "logs": "/v1/logs", "metrics": "/v1/metrics"}


def open_no_proxy():
    return urllib.request.build_opener(urllib.request.ProxyHandler({}))


def post_json(opener, url, payload, timeout=10):
    body = json.dumps(payload).encode("utf-8")
    request = urllib.request.Request(url, data=body, method="POST",
                                     headers={"Content-Type": "application/json"})
    try:
        with opener.open(request, timeout=timeout) as response:
            return response.status, response.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as failure:
        return failure.code, failure.read().decode("utf-8", "replace")


def attr(key, value):
    if isinstance(value, bool):
        return {"key": key, "value": {"boolValue": value}}
    if isinstance(value, int):
        return {"key": key, "value": {"intValue": str(value)}}
    if isinstance(value, float):
        return {"key": key, "value": {"doubleValue": value}}
    if isinstance(value, list):
        return {"key": key, "value": {"arrayValue": {"values": [attr("v", v)["value"] for v in value]}}}
    if isinstance(value, dict):
        return {"key": key, "value": {"kvlistValue": {
            "values": [attr(k, v) for k, v in value.items()]}}}
    return {"key": key, "value": {"stringValue": str(value)}}


def forbidden_attributes():
    """Every type the whitelist must delete, not just long strings."""
    return [
        attr("probe.string", "PROBE_SECRET_STRING"),
        attr("probe.int", 4711),
        attr("probe.bool", True),
        attr("probe.double", 3.5),
        attr("probe.array", ["PROBE_SECRET_STRING", "b"]),
        attr("probe.map", {"nested": "PROBE_SECRET_NESTED", "n": 2}),
        attr("probe.bytes", base64.b64encode(b"PROBE_SECRET_BODY").decode()),
        attr("http.request.header.authorization", "Bearer PROBE_SECRET_STRING"),
    ]


def new_id(hex_len):
    return "".join(random.choice("0123456789abcdef") for _ in range(hex_len))


def resource(service_name, environment=None, system_code=None, sdk="opentelemetry", extra=None):
    attributes = [
        attr("service.name", service_name),
        attr("service.namespace", "probe-namespace"),
        attr("host.name", "probe-host"),
        attr("telemetry.sdk.name", sdk),
        attr("telemetry.sdk.language", "java"),
        attr("telemetry.sdk.version", "1.0.0-probe"),
    ]
    if environment is not None:
        attributes.append(attr("deployment.environment.name", environment))
    if system_code is not None:
        attributes.append(attr("system_code", system_code))
    if extra:
        attributes.extend(extra)
    return {"attributes": attributes, "droppedAttributesCount": 0}


def build_traces(case, service_name, environment, system_code, span_name, marker):
    trace_id = new_id(32)
    span_id = new_id(16)
    span = {
        "traceId": trace_id,
        "spanId": span_id,
        "name": span_name,
        "kind": 2,
        "startTimeUnixNano": str(int(time.time() * 1_000_000_000)),
        "endTimeUnixNano": str(int(time.time() * 1_000_000_000) + 1_000_000),
        "attributes": forbidden_attributes() + [attr("ai.metric.id", "AGT-001")],
        "events": [{
            "name": "probe-event",
            "timeUnixNano": str(int(time.time() * 1_000_000_000)),
            "attributes": forbidden_attributes()[:3],
        }],
        "links": [],
        # status.message must be blanked by the diagnostics projection (AR-03)
        "status": {"code": 2, "message": "PROBE_SECRET_STATUS " + marker},
    }
    if case == "links":
        # 0.156 cannot trim link attributes; the whole span must be suppressed from the copies.
        span["links"] = [{
            "traceId": new_id(32),
            "spanId": new_id(16),
            "attributes": forbidden_attributes() + [attr("probe.link.marker", marker)],
        }]
    payload = {"resourceSpans": [{
        "resource": resource(service_name, environment, system_code),
        "scopeSpans": [{
            "scope": {"name": "aic-probe", "version": "1.0.0",
                      "attributes": forbidden_attributes()[:2]},
            "spans": [span],
        }],
    }]}
    return payload, trace_id, span_id


def build_logs(case, service_name, environment, system_code, marker, trace_id, span_id):
    record = {
        "timeUnixNano": str(int(time.time() * 1_000_000_000)),
        "severityNumber": 9,
        "severityText": "INFO",
        "traceId": trace_id,
        "spanId": span_id,
        "body": {"stringValue": "PROBE_SECRET_BODY " + marker},
        "attributes": forbidden_attributes() + [attr("ai.metric.id", "AGT-001")],
    }
    return {"resourceLogs": [{
        "resource": resource(service_name, environment, system_code),
        "scopeLogs": [{
            "scope": {"name": "aic-probe", "version": "1.0.0",
                      "attributes": forbidden_attributes()[:2]},
            "logRecords": [record],
        }],
    }]}


def build_metrics(case, service_name, environment, system_code, marker):
    datapoint = {
        "attributes": forbidden_attributes() + [
            attr("ai.metric.id", "AGT-001"),
            attr("probe.marker", marker),
        ],
        "startTimeUnixNano": str(int(time.time() * 1_000_000_000) - 60_000_000_000),
        "timeUnixNano": str(int(time.time() * 1_000_000_000)),
        "asDouble": 7.0,
    }
    if case == "exemplar":
        # exemplar.filteredAttributes is a separate OTLP field; the whitelist must empty it.
        datapoint["exemplars"] = [{
            "timeUnixNano": str(int(time.time() * 1_000_000_000)),
            "asDouble": 7.0,
            "filteredAttributes": forbidden_attributes() + [attr("probe.exemplar.marker", marker)],
        }]
    return {"resourceMetrics": [{
        "resource": resource(service_name, environment, system_code, sdk="io.micrometer"),
        "scopeMetrics": [{
            "scope": {"name": "aic-probe", "version": "1.0.0",
                      "attributes": forbidden_attributes()[:2]},
            "metrics": [{
                "name": "probe.aic.counter." + marker,
                "unit": "1",
                "description": "PROBE_SECRET_DESCRIPTION " + marker,
                "sum": {"dataPoints": [datapoint], "aggregationTemporality": 1, "isMonotonic": True},
            }],
        }],
    }]}


CASES = [
    # case, service.name, env, system_code, span name, expected proc env
    ("noenv", "mobile-ai-demo", None, None, "POST /api/bank/chat", "demo"),
    ("staging", "mobile-ai-demo", "staging", None, "POST /api/bank/chat", "staging"),
    ("unregistered-code", "mobile-ai-demo", None, "TEST-CODE-UNREG", "POST /api/bank/chat", "demo"),
    ("health", "mobile-ai-bank-agent", None, None, "GET /actuator/health", "demo"),
    # AR-03: span carrying links must be suppressed from both diagnostic copies
    ("links", "mobile-ai-demo", None, None, "POST /api/bank/chat", "demo"),
    # AR-03: exemplar.filteredAttributes must be emptied, exemplar itself kept
    ("exemplar", "mobile-ai-demo", None, None, "POST /api/bank/chat", "demo"),
]


def read_json(path):
    """Returns (documents, errors). Missing/empty/broken files are failures, never empty input."""
    name = os.path.basename(path)
    if not os.path.exists(path):
        return [], [{"kind": "missing_file", "file": name}]
    documents = []
    errors = []
    with open(path, "r", encoding="utf-8", errors="replace") as handle:
        for number, line in enumerate(handle, 1):
            line = line.strip()
            if not line:
                continue
            try:
                document = json.loads(line)
            except json.JSONDecodeError as failure:
                errors.append({"kind": "bad_json", "file": name, "line": number,
                               "message": str(failure)[:160]})
                continue
            if not isinstance(document, dict):
                errors.append({"kind": "bad_document", "file": name, "line": number,
                               "actual": type(document).__name__})
                continue
            documents.append(document)
    if not documents and not errors:
        errors.append({"kind": "empty_file", "file": name})
    return documents, errors


def walk_attributes(document):
    """Collect (context, key) pairs from an OTLP JSON document, including links and exemplars."""
    found = []
    for resource_block in document.get("resourceSpans", []) + document.get("resourceLogs", []) + \
            document.get("resourceMetrics", []):
        found.extend(("resource", a.get("key")) for a in resource_block.get("resource", {}).get("attributes", []))
        for scope_block in resource_block.get("scopeSpans", []) + resource_block.get("scopeLogs", []) + \
                resource_block.get("scopeMetrics", []):
            found.extend(("scope", a.get("key")) for a in scope_block.get("scope", {}).get("attributes", []))
            for span in scope_block.get("spans", []):
                found.extend(("span", a.get("key")) for a in span.get("attributes", []))
                for event in span.get("events", []):
                    found.extend(("spanevent", a.get("key")) for a in event.get("attributes", []))
                for link in span.get("links", []):
                    found.extend(("spanlink", a.get("key")) for a in link.get("attributes", []))
            for record in scope_block.get("logRecords", []):
                found.extend(("log", a.get("key")) for a in record.get("attributes", []))
            for metric in scope_block.get("metrics", []):
                for type_key in METRIC_DATA_KEYS:
                    for point in (metric.get(type_key) or {}).get("dataPoints", []) or []:
                        found.extend(("datapoint", a.get("key")) for a in point.get("attributes", []))
                        for exemplar in point.get("exemplars", []) or []:
                            found.extend(("exemplar_filtered", a.get("key"))
                                         for a in exemplar.get("filteredAttributes", []) or [])
    return found


def metric_residues(documents):
    """Non-blank metric.description values, per the AR-03 text-residue rule."""
    residues = []
    for document in documents:
        for block in document.get("resourceMetrics", []):
            for scope_block in block.get("scopeMetrics", []):
                for metric in scope_block.get("metrics", []):
                    description = metric.get("description")
                    if description not in (None, ""):
                        residues.append("%s:%s" % (metric.get("name"), str(description)[:40]))
    return residues


def span_status_residues(documents):
    """Non-blank span.status.message values."""
    residues = []
    for document in documents:
        for block in document.get("resourceSpans", []):
            for scope_block in block.get("scopeSpans", []):
                for span in scope_block.get("spans", []):
                    message = (span.get("status") or {}).get("message")
                    if message not in (None, ""):
                        residues.append("%s:%s" % (span.get("name"), str(message)[:40]))
    return residues


def exemplar_state(documents, metric_name):
    """(exemplar count, non-empty filteredAttributes keys) for one metric."""
    count = 0
    leaked = []
    for document in documents:
        for block in document.get("resourceMetrics", []):
            for scope_block in block.get("scopeMetrics", []):
                for metric in scope_block.get("metrics", []):
                    if metric.get("name") != metric_name:
                        continue
                    for type_key in METRIC_DATA_KEYS:
                        for point in (metric.get(type_key) or {}).get("dataPoints", []) or []:
                            for exemplar in point.get("exemplars", []) or []:
                                count += 1
                                leaked.extend(a.get("key")
                                              for a in exemplar.get("filteredAttributes", []) or [])
    return count, sorted(set(map(str, leaked)))


def resource_value(document, key):
    for block in document.get("resourceSpans", []) + document.get("resourceLogs", []) + \
            document.get("resourceMetrics", []):
        for attribute in block.get("resource", {}).get("attributes", []):
            if attribute.get("key") == key:
                return list(attribute.get("value", {}).values())[0]
    return None


def span_names(document):
    names = []
    for block in document.get("resourceSpans", []):
        for scope_block in block.get("scopeSpans", []):
            names.extend(span.get("name") for span in scope_block.get("spans", []))
    return names


def log_bodies(document):
    bodies = []
    for block in document.get("resourceLogs", []):
        for scope_block in block.get("scopeLogs", []):
            for record in scope_block.get("logRecords", []):
                value = record.get("body", {})
                bodies.append(list(value.values())[0] if value else None)
    return bodies


def resource_attrs(block):
    return {attribute.get("key"): list(attribute.get("value", {}).values())[0]
            for attribute in block.get("resource", {}).get("attributes", [])}


def trace_resources(documents):
    """traceId → resource attributes, merged across flushed batches."""
    found = {}
    for document in documents:
        for block in document.get("resourceSpans", []):
            attrs = resource_attrs(block)
            for scope_block in block.get("scopeSpans", []):
                for span in scope_block.get("spans", []):
                    found[span.get("traceId")] = attrs
    return found


def log_resources(documents):
    found = {}
    for document in documents:
        for block in document.get("resourceLogs", []):
            attrs = resource_attrs(block)
            for scope_block in block.get("scopeLogs", []):
                for record in scope_block.get("logRecords", []):
                    found[record.get("traceId")] = attrs
    return found


def metric_resources(documents):
    """metric name → resource attributes (probe metric names carry the case marker)."""
    found = {}
    for document in documents:
        for block in document.get("resourceMetrics", []):
            attrs = resource_attrs(block)
            for scope_block in block.get("scopeMetrics", []):
                for metric in scope_block.get("metrics", []):
                    found[metric.get("name")] = attrs
    return found


def fetch_self_telemetry(url, destination):
    """Save the collector's own /metrics so the filter suppression count is auditable."""
    try:
        with open_no_proxy().open(url, timeout=10) as response:
            text = response.read().decode("utf-8", "replace")
    except Exception as failure:  # noqa: BLE001 - report, do not mask
        return None, "%s: %s" % (type(failure).__name__, failure)
    with open(destination, "w", encoding="utf-8") as handle:
        handle.write(text)
    return text, None


def suppression_counters(text):
    """按 processor 标签分别统计抑制数：合计值会被 health 过滤掩盖，不能当参数腿。"""
    counters = {}
    for line in (text or "").splitlines():
        if line.startswith("#") or "otelcol_processor_filter_spans_filtered" not in line:
            continue
        try:
            value = float(line.rsplit(" ", 1)[-1])
        except ValueError:
            continue
        label = "other"
        if "diagnostics_no_links" in line:
            label = "diagnostics_no_links"
        elif "drop_noise" in line:
            label = "drop_noise"
        counters[label] = counters.get(label, 0.0) + value
    return counters


def suppression_delta(before_text, after_text):
    before = suppression_counters(before_text)
    after = suppression_counters(after_text)
    labels = set(before) | set(after)
    return {label: after.get(label, 0.0) - before.get(label, 0.0) for label in labels}, after


def verify(evidence_dir, cases, sent):
    """逐腿判定。每个 check 都带注册表登记的 legId：runner 只认 legId 与 status，
    不认自由文本，也不认“检查名里看起来像通过”。"""
    checks = []

    def check(case_id, leg_id, name, passed, detail="", expected="", actual="", status=None):
        if status is None:
            status = "PASS" if passed else "FAIL"
        checks.append({
            "case": case_id,
            "legId": leg_id,
            "status": status,
            "passed": status == "PASS",
            "required": True,
            "expected": expected,
            "actual": actual,
            "detail": "%s%s" % (name, (": " + detail) if detail else ""),
        })

    file_plan = (
        ("entry_traces", "otel-entry-traces.json"),
        ("proc_traces", "otel-proc-traces.json"),
        ("entry_logs", "otel-entry-logs.json"),
        ("proc_logs", "otel-proc-logs.json"),
        ("entry_metrics", "otel-entry-metrics.json"),
        ("proc_metrics", "otel-proc-metrics.json"),
    )
    bundles = {}
    read_errors = []
    for label, name in file_plan:
        documents, errors = read_json(os.path.join(evidence_dir, name))
        bundles[label] = documents
        read_errors.extend(errors)
    entry_traces = bundles["entry_traces"]
    proc_traces = bundles["proc_traces"]
    entry_logs = bundles["entry_logs"]
    proc_logs = bundles["proc_logs"]
    entry_metrics = bundles["entry_metrics"]
    proc_metrics = bundles["proc_metrics"]

    # AR-03：缺文件/空文件/坏 JSON 是“没证据”，不是“没什么可查”。
    check("AIC-DIAG-01", "files-readable", "all six diagnostic files readable",
          not read_errors, json.dumps(read_errors[:6], ensure_ascii=False),
          expected="6 files with >=1 batch", actual="errors=%d" % len(read_errors))
    check("AIC-DIAG-01", "entry-traces", "entry traces present", bool(entry_traces),
          "batches=%d" % len(entry_traces))
    check("AIC-DIAG-01", "proc-traces", "proc traces present", bool(proc_traces),
          "batches=%d" % len(proc_traces))
    check("AIC-DIAG-01", "entry-logs", "entry logs present", bool(entry_logs),
          "batches=%d" % len(entry_logs))
    check("AIC-DIAG-01", "proc-logs", "proc logs present", bool(proc_logs),
          "batches=%d" % len(proc_logs))
    check("AIC-DIAG-01", "entry-metrics", "entry metrics present", bool(entry_metrics),
          "batches=%d" % len(entry_metrics))
    check("AIC-DIAG-01", "proc-metrics", "proc metrics present", bool(proc_metrics),
          "batches=%d" % len(proc_metrics))

    entry_t = trace_resources(entry_traces)
    proc_t = trace_resources(proc_traces)
    entry_l = log_resources(entry_logs)
    proc_l = log_resources(proc_logs)
    entry_m = metric_resources(entry_metrics)
    proc_m = metric_resources(proc_metrics)

    by_case = {}
    for item in sent:
        by_case.setdefault(item["case"], {})[item["signal"]] = item

    def env_of(attrs):
        return (attrs or {}).get("deployment.environment.name")

    for case_id, _service, _environment, _code, _span, expected_proc_env in cases:
        index = by_case.get(case_id, {})
        trace_id = index.get("traces", {}).get("traceId")
        marker = index.get("metrics", {}).get("marker", "")
        metric_name = "probe.aic.counter." + marker
        entry_span_attrs = entry_t.get(trace_id, {})
        proc_span_attrs = proc_t.get(trace_id, {})
        entry_log_attrs = entry_l.get(trace_id, {})
        proc_log_attrs = proc_l.get(trace_id, {})
        entry_metric_attrs = entry_m.get(metric_name, {})
        proc_metric_attrs = proc_m.get(metric_name, {})

        if case_id == "noenv":
            observed = [env_of(entry_span_attrs), env_of(entry_log_attrs), env_of(entry_metric_attrs)]
            check("AIC-DIAG-02", "entry-no-environment",
                  "entry keeps the missing environment on all three signals",
                  entry_span_attrs and entry_log_attrs and entry_metric_attrs
                  and all(value is None for value in observed),
                  "entry_env=%s" % observed, expected="absent", actual=str(observed))
            proc_observed = [env_of(proc_span_attrs), env_of(proc_log_attrs), env_of(proc_metric_attrs)]
            check("AIC-DIAG-02", "proc-demo-environment",
                  "proc fills demo for all three signals",
                  all(value == expected_proc_env for value in proc_observed),
                  "proc_env=%s" % proc_observed, expected=expected_proc_env, actual=str(proc_observed))

        if case_id == "staging":
            proc_observed = [env_of(proc_span_attrs), env_of(proc_log_attrs), env_of(proc_metric_attrs)]
            check("AIC-DIAG-03", "proc-staging",
                  "staging survives the main processors on all three signals",
                  all(value == expected_proc_env for value in proc_observed),
                  "proc_env=%s" % proc_observed, expected=expected_proc_env, actual=str(proc_observed))
            check("AIC-DIAG-03", "entry-staging",
                  "entry already carries the declared staging env",
                  env_of(entry_span_attrs) == "staging" and env_of(entry_metric_attrs) == "staging",
                  "entry_span=%s entry_metric=%s" % (env_of(entry_span_attrs), env_of(entry_metric_attrs)),
                  expected="staging", actual=str(env_of(entry_span_attrs)))

        if case_id == "unregistered-code":
            observed = [entry_span_attrs.get("system_code"), proc_span_attrs.get("system_code"),
                        entry_metric_attrs.get("system_code"), proc_metric_attrs.get("system_code")]
            check("AIC-DIAG-04", "explicit-code-preserved",
                  "explicit unregistered code preserved on all diagnostic sides",
                  all(value == "TEST-CODE-UNREG" for value in observed) and entry_span_attrs,
                  "codes=%s" % observed, expected="TEST-CODE-UNREG", actual=str(observed))
        if case_id == "noenv":
            check("AIC-DIAG-04", "absent-code-stays-absent",
                  "absent system_code stays absent",
                  entry_span_attrs and proc_span_attrs
                  and "system_code" not in entry_span_attrs and "system_code" not in proc_span_attrs,
                  "entry=%s proc=%s" % (entry_span_attrs.get("system_code"), proc_span_attrs.get("system_code")),
                  expected="absent", actual="absent")

    # ---- AIC-DIAG-05：按上下文分腿的递归白名单（每条腿覆盖全部六个诊断文件）----
    allowed_by_context = {
        "resource": ALLOWED_RESOURCE_KEYS,
        "scope": set(),
        "span": ALLOWED_SPAN_KEYS,
        "spanevent": set(),
        "log": ALLOWED_LOG_KEYS,
        "datapoint": ALLOWED_DATAPOINT_KEYS,
        "spanlink": set(),
        "exemplar_filtered": set(),
    }
    leg_for_context = {
        "resource": "resource-whitelist",
        "scope": "scope-whitelist",
        "span": "span-whitelist",
        "spanevent": "event-whitelist",
        "spanlink": "link-whitelist",
        "log": "log-whitelist",
        "datapoint": "datapoint-whitelist",
        "exemplar_filtered": "exemplar-whitelist",
    }
    leftovers = {context: [] for context in allowed_by_context}
    observed = {context: 0 for context in allowed_by_context}
    leaked = []
    for label, documents in (("entry_traces", entry_traces), ("proc_traces", proc_traces),
                             ("entry_logs", entry_logs), ("proc_logs", proc_logs),
                             ("entry_metrics", entry_metrics), ("proc_metrics", proc_metrics)):
        for document in documents:
            for context, key in walk_attributes(document):
                if context not in observed:
                    continue
                observed[context] += 1
                if key is None:
                    continue
                if key not in allowed_by_context[context]:
                    leftovers[context].append("%s:%s" % (label, key))
        raw = json.dumps(documents)
        for marker in FORBIDDEN_MARKERS:
            if marker in raw:
                leaked.append("%s:%s" % (label, marker))

    for context, leg_id in leg_for_context.items():
        bad = sorted(set(leftovers[context]))
        if observed[context] == 0:
            # 没有任何该上下文的属性出现：对 spanlink 来说正是“承载 link 的整条 span 被抑制”，
            # 断言退化为“没有残留”，并指向 AIC-DIAG-07 的抑制证据。
            check("AIC-DIAG-05", leg_id, "no %s attribute survived" % context, True,
                  "observed=0 (nothing to violate; links suppression is AIC-DIAG-07)",
                  expected="no non-whitelisted key", actual="observed=0")
        else:
            check("AIC-DIAG-05", leg_id, "recursive whitelist holds for %s" % context, not bad,
                  "observed=%d leftovers=%s" % (observed[context], bad[:12]),
                  expected="no non-whitelisted key", actual=str(bad[:8]))
    check("AIC-DIAG-05", "secret-marker-absent", "no secret marker in any diagnostic file", not leaked,
          "leaked=%s" % sorted(set(leaked))[:8], expected="none", actual=str(sorted(set(leaked))[:8]))

    proc_bodies = [body for document in proc_logs for body in log_bodies(document)]
    check("AIC-DIAG-05", "log-body-elided-proc", "log body elided in proc",
          bool(entry_logs) and bool(proc_bodies) and all(b == "[BODY_ELIDED]" for b in proc_bodies),
          "bodies=%s" % sorted(set(proc_bodies))[:5], expected="[BODY_ELIDED]",
          actual=str(sorted(set(proc_bodies))[:5]))
    entry_bodies = [body for document in entry_logs for body in log_bodies(document)]
    check("AIC-DIAG-05", "log-body-elided-entry", "log body elided in entry",
          bool(entry_bodies) and all(b == "[BODY_ELIDED]" for b in entry_bodies),
          "bodies=%s" % sorted(set(entry_bodies))[:5], expected="[BODY_ELIDED]",
          actual=str(sorted(set(entry_bodies))[:5]))

    status_residues = span_status_residues(entry_traces) + span_status_residues(proc_traces)
    check("AIC-DIAG-05", "span-status-message-blank", "span status.message blank on both copies",
          bool(proc_traces) and not status_residues, "residues=%s" % status_residues[:6],
          expected="blank", actual=str(status_residues[:4]))
    description_residues = metric_residues(entry_metrics) + metric_residues(proc_metrics)
    check("AIC-DIAG-05", "metric-description-blank", "metric description blank on both copies",
          bool(proc_metrics) and not description_residues, "residues=%s" % description_residues[:6],
          expected="blank", actual=str(description_residues[:4]))

    exemplar_marker = by_case.get("exemplar", {}).get("metrics", {}).get("marker", "")
    exemplar_metric = "probe.aic.counter." + exemplar_marker
    exemplar_ok = True
    exemplar_detail = []
    for label, documents in (("entry", entry_metrics), ("proc", proc_metrics)):
        count, exemplar_leaks = exemplar_state(documents, exemplar_metric)
        exemplar_detail.append("%s: exemplars=%d filteredKeys=%s" % (label, count, exemplar_leaks))
        if count <= 0 or exemplar_leaks:
            exemplar_ok = False
    check("AIC-DIAG-05", "exemplar-filtered-attributes-empty",
          "exemplar kept but filteredAttributes empty on both copies", exemplar_ok,
          "; ".join(exemplar_detail), expected="exemplars>0 filteredKeys=[]",
          actual="; ".join(exemplar_detail))

    # ---- AIC-DIAG-06 ----
    entry_names = [name for document in entry_traces for name in span_names(document)]
    proc_names = [name for document in proc_traces for name in span_names(document)]
    check("AIC-DIAG-06", "health-span-visible-entry", "health span visible at entry",
          any("health" in (name or "").lower() for name in entry_names), "entry=%s" % entry_names,
          expected=">=1 health span", actual=str([n for n in entry_names if "health" in (n or "").lower()]))
    check("AIC-DIAG-06", "health-span-dropped-proc", "health span dropped after main processors",
          bool(proc_names) and not any("health" in (name or "").lower() for name in proc_names),
          "proc=%s" % proc_names, expected="0 health span", actual=str(
              [n for n in proc_names if "health" in (n or "").lower()]))
    # §14.5：运行时转换故障必须由测试专用转换/输入触发（collector-diag06-fault.yaml +
    # diag06-fault-round.py，M125-T12）；故障轮结果由**独立轮**先落盘到证据目录，
    # 本探针读取其结论聚合进本例——缺席时如实记 NOT_RUN（不冒充、不硬编码）。
    fault_result_path = os.path.join(evidence_dir, "diag06-fault-result.json")
    if os.path.exists(fault_result_path):
        try:
            with open(fault_result_path, encoding="utf-8") as fault_handle:
                fault_summary = json.load(fault_handle)
            fault_verdict = str(fault_summary.get("verdict", "MISSING"))
            # R126-09 严格导入：verdict=PASS 之外还须腿集合完整唯一、本轮身份标记在位；
            # 任一不满足即 FAIL（不信任自报 PASS）。
            expected_legs = {"fault-config-validate", "fault-collector-ready", "runtime-error-recorded",
                             "control-input-intact", "collector-contained", "evidence-files-strict",
                             "no-ungoverned-leak", "main-chain-impact-accounted", "error-logged"}
            fault_legs = [str(item.get("legId")) for item in fault_summary.get("checks", [])]
            legs_complete = expected_legs.issubset(set(fault_legs))
            legs_unique = len(fault_legs) == len(set(fault_legs))
            identity_ok = bool(str(fault_summary.get("faultPayloadValue", "")).strip())
            # R126-09a：逐腿 status 必须全 PASS（顶层 verdict 不足信）
            fault_checks = [dict(item) for item in fault_summary.get("checks", [])]
            failing_legs = [str(item.get("legId")) for item in fault_checks
                            if str(item.get("status")) != "PASS"]
            legs_all_pass = not failing_legs
            strict_ok = (fault_verdict == "PASS" and legs_complete and legs_unique
                         and identity_ok and legs_all_pass)
            detail = ("verdict=%s legs=%d complete=%s unique=%s identity=%s allPass=%s %s"
                      % (fault_verdict, len(fault_legs), legs_complete, legs_unique,
                         identity_ok, legs_all_pass,
                         ("failing=" + ",".join(failing_legs)) if failing_legs else ""))
            check("AIC-DIAG-06", "runtime-transform-failure-contained",
                  "runtime transform failure contained (fault-injection round)", strict_ok,
                  detail, expected="PASS + 9 unique legs all PASS + round identity", actual=detail)
        except Exception as fault_error:
            check("AIC-DIAG-06", "runtime-transform-failure-contained",
                  "runtime transform failure contained (fault-injection round)", False,
                  "fault result unreadable: %s" % fault_error,
                  expected="fault round PASS", actual="unreadable")
    else:
        check("AIC-DIAG-06", "runtime-transform-failure-contained",
              "runtime transform failure contained (fault-injection round)", False,
              "fault round result not in evidence dir (run the diag06-fault-round.py first)",
              expected="fault round: error recorded, no diagnostic leak, main chain intact",
              actual="not executed", status="NOT_RUN")

    # ---- AIC-DIAG-07 ----
    # 真 Agent/Micrometer 双 exporter 分账需要 R2 的真实业务构建；Collector-only 轮不得冒充。
    check("AIC-DIAG-07", "agent-metrics-identity",
          "real Agent metrics identity accounted", False,
          "requires the real RootBank agent/Micrometer build (R2); probe-generated metrics cannot stand in",
          expected="two real identities split", actual="not executed", status="NOT_RUN")
    check("AIC-DIAG-07", "micrometer-sdk-identity",
          "real Micrometer SDK/scope combination accounted", False,
          "requires the real Micrometer SDK scope (R2); a hand-made SDK name is not a substitute",
          expected="sdk/scope combinations split", actual="not executed", status="NOT_RUN")

    links_sent = by_case.get("links", {}).get("traces", {})
    links_trace = links_sent.get("traceId")
    check("AIC-DIAG-07", "links-suppressed-entry", "span with links suppressed from entry copy",
          bool(links_trace) and links_sent.get("http") in (200, 202) and links_trace not in entry_t,
          "http=%s traceId=%s entryHas=%s" % (links_sent.get("http"), links_trace, links_trace in entry_t),
          expected="links span absent", actual="entryHas=%s" % (links_trace in entry_t))
    check("AIC-DIAG-07", "links-suppressed-proc", "span with links suppressed from proc copy",
          bool(links_trace) and links_sent.get("http") in (200, 202) and links_trace not in proc_t,
          "http=%s traceId=%s procHas=%s" % (links_sent.get("http"), links_trace, links_trace in proc_t),
          expected="links span absent", actual="procHas=%s" % (links_trace in proc_t))

    survivors = []
    missing = []
    for case_id in ("noenv", "staging", "unregistered-code", "exemplar"):
        trace = by_case.get(case_id, {}).get("traces", {}).get("traceId")
        if not trace:
            missing.append(case_id)
            continue
        if trace in entry_t and trace in proc_t:
            survivors.append(case_id)
        else:
            missing.append(case_id)
    check("AIC-DIAG-07", "no-links-span-survives",
          "spans without links survive both copies", bool(survivors) and not missing,
          "survived=%s missing=%s" % (survivors, missing), expected="all 4 survive",
          actual="survived=%d missing=%d" % (len(survivors), len(missing)))

    before_path = os.path.join(evidence_dir, "collector-self-telemetry-before.txt")
    after_path = os.path.join(evidence_dir, "collector-self-telemetry.txt")
    if os.path.exists(before_path) and os.path.exists(after_path):
        with open(before_path, "r", encoding="utf-8", errors="replace") as handle:
            before_text = handle.read()
        with open(after_path, "r", encoding="utf-8", errors="replace") as handle:
            after_text = handle.read()
        delta, absolute = suppression_delta(before_text, after_text)
        no_links_delta = delta.get("diagnostics_no_links", 0.0)
        check("AIC-DIAG-07", "suppression-delta-no-links",
              "links suppression moves only on the diagnostics_no_links filter", no_links_delta > 0,
              "delta=%s absolute=%s (drop_noise is listed separately, not summed)" % (
                  {k: round(v, 3) for k, v in delta.items()}, {k: round(v, 3) for k, v in absolute.items()}),
              expected="diagnostics_no_links delta > 0", actual="delta=%s" % round(no_links_delta, 3))
    else:
        check("AIC-DIAG-07", "suppression-delta-no-links",
              "links suppression attributable to the diagnostics_no_links filter", False,
              "before/after self-telemetry missing: a global sum cannot attribute suppression",
              expected="diagnostics_no_links delta > 0", actual="missing baseline")
    return checks


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--endpoint", default="http://127.0.0.1:14318")
    parser.add_argument("--evidence-dir", required=True)
    parser.add_argument("--wait-seconds", type=float, default=8.0)
    parser.add_argument("--result", default=None)
    parser.add_argument("--self-telemetry", default="http://127.0.0.1:18887/metrics")
    args = parser.parse_args()

    os.makedirs(args.evidence_dir, exist_ok=True)
    # 抑制计数必须取“本轮前后差”，而且要按 processor 标签分开：合计值里 health 过滤也算，
    # 会把“links 抑制 2 + health 2 = 4”误当成 4 条业务输入。
    baseline_path = os.path.join(args.evidence_dir, "collector-self-telemetry-before.txt")
    _baseline, baseline_error = fetch_self_telemetry(args.self_telemetry, baseline_path)
    if baseline_error:
        print("WARN baseline self-telemetry unavailable: %s" % baseline_error)
    opener = open_no_proxy()
    sent = []
    for case_id, service_name, environment, system_code, span_name, _expected in CASES:
        marker = case_id + "-" + new_id(8)
        traces, trace_id, span_id = build_traces(case_id, service_name, environment, system_code,
                                                 span_name, marker)
        status, body = post_json(opener, args.endpoint + SIGNAL_PATHS["traces"], traces)
        sent.append({"case": case_id, "signal": "traces", "http": status, "response": body[:200],
                     "traceId": trace_id, "spanId": span_id, "marker": marker})
        logs = build_logs(case_id, service_name, environment, system_code, marker, trace_id, span_id)
        status, body = post_json(opener, args.endpoint + SIGNAL_PATHS["logs"], logs)
        sent.append({"case": case_id, "signal": "logs", "http": status, "response": body[:200],
                     "traceId": trace_id, "marker": marker})
        metrics = build_metrics(case_id, service_name, environment, system_code, marker)
        status, body = post_json(opener, args.endpoint + SIGNAL_PATHS["metrics"], metrics)
        sent.append({"case": case_id, "signal": "metrics", "http": status, "response": body[:200],
                     "marker": marker})

    if any(item["http"] not in (200, 202) for item in sent):
        print(json.dumps({"error": "probe delivery failed", "sent": sent}, ensure_ascii=False, indent=2))
        return 2

    time.sleep(args.wait_seconds)

    telemetry_path = os.path.join(args.evidence_dir, "collector-self-telemetry.txt")
    _telemetry, telemetry_error = fetch_self_telemetry(args.self_telemetry, telemetry_path)
    if telemetry_error:
        print("WARN self-telemetry unavailable: %s" % telemetry_error)

    checks = verify(args.evidence_dir, CASES, sent)
    failed = [check for check in checks if check["status"] == "FAIL"]
    not_run = [check for check in checks if check["status"] in ("NOT_RUN", "BLOCKED", "SKIP")]
    if failed:
        verdict = "FAIL"
    elif not_run:
        verdict = "NOT_RUN"
    else:
        verdict = "PASS"
    exit_code = 0 if verdict == "PASS" else 1
    summary = {
        "endpoint": args.endpoint,
        "evidenceDir": args.evidence_dir,
        "sent": sent,
        "checks": checks,
        "passed": sum(1 for check in checks if check["status"] == "PASS"),
        "failed": len(failed),
        "notRun": len(not_run),
        "verdict": verdict,
        "exitCode": exit_code,
    }
    destination = args.result or os.path.join(args.evidence_dir, "diag-probe-result.json")
    os.makedirs(os.path.dirname(destination) or ".", exist_ok=True)
    with open(destination, "w", encoding="utf-8") as handle:
        json.dump(summary, handle, ensure_ascii=False, indent=2)

    for check in checks:
        print("%-8s %-14s %-28s %s" % (check["status"], check["case"], check["legId"], check["detail"]))
    print("verdict=%s passed=%d failed=%d notRun=%d" % (
        summary["verdict"], summary["passed"], summary["failed"], summary["notRun"]))
    return exit_code


if __name__ == "__main__":
    sys.exit(main())
