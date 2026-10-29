#!/usr/bin/env python3
"""AI 洞察遗留整改 · 诊断证据对账（1022 §4.3 / §6.4，AR-03 返修版）。

输入：隔离 Collector 的 6 个诊断文件（entry/proc × traces/logs/metrics）。
输出：reconciliation.json ——
  * 按「信号 / 侧 / SDK / scope / 身份组合」分组，**组合数与点/行数分列**；
  * 白名单递归复核：resource / scope / span / spanevent / log / datapoint /
    **span.links** / **exemplar.filteredAttributes**；
  * 文本残留复核：span.status.message、metric.description、log body；
  * 两套 metrics 身份（Micrometer 与 OTel Agent）分开统计。

**不允许"缺输入当空输入"**：缺文件 / 空文件 / 坏 JSON / 非对象文档 / 零必需样本 /
跨信号串入 / 未知顶层键 / 未知或歧义 metric 类型 / 空 datapoints / 空 scope 块
一律记入 errors 或 violations，并让 verdict=FAIL、退出码 1。
不认识的顶层结构同样判负 —— 不假装检查过没解析的结构。

本脚本只读证据文件，不连库、不发请求。真实链路对账（span↔log↔fact）由
runner 在 IsolatedIngest 模式下补充 SQL 侧输入。
"""

import argparse
import json
import os
import sys

ALLOWED = {
    "resource": {"service.name", "system_code", "deployment.environment.name",
                 "telemetry.sdk.name", "telemetry.sdk.language", "telemetry.sdk.version"},
    "scope": set(),
    "span": {"ai.metric.id"},
    "spanevent": set(),
    "spanlink": set(),
    "log": {"ai.metric.id"},
    "datapoint": {"ai.metric.id"},
}

SIGNAL_BLOCK = {"traces": "resourceSpans", "logs": "resourceLogs", "metrics": "resourceMetrics"}
BLOCK_SIGNAL = {value: key for key, value in SIGNAL_BLOCK.items()}
METRIC_DATA_KEYS = ("sum", "gauge", "histogram", "exponentialHistogram", "summary")

FILES = {
    ("traces", "entry"): "otel-entry-traces.json",
    ("traces", "proc"): "otel-proc-traces.json",
    ("logs", "entry"): "otel-entry-logs.json",
    ("logs", "proc"): "otel-proc-logs.json",
    ("metrics", "entry"): "otel-entry-metrics.json",
    ("metrics", "proc"): "otel-proc-metrics.json",
}

SAMPLE_UNIT = {"traces": "rows", "logs": "rows", "metrics": "datapoints"}


# ---------------------------------------------------------------- file layer
def read_documents(path):
    """Returns (documents, errors). A missing/empty/broken file is an error, never an empty input."""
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
                               "message": str(failure)[:200]})
                continue
            if not isinstance(document, dict):
                errors.append({"kind": "bad_document", "file": name, "line": number,
                               "actual": type(document).__name__})
                continue
            documents.append(document)

    if not documents and not errors:
        errors.append({"kind": "empty_file", "file": name})
    return documents, errors


# ------------------------------------------------------------- attr helpers
def attrs_of(container):
    """Tolerant attribute reader; malformed entries surface as key=None."""
    container = container or {}
    attributes = container.get("attributes")
    if attributes is None:
        return {}
    if not isinstance(attributes, list):
        return {None: "<attributes-not-a-list>"}
    result = {}
    for attribute in attributes:
        if not isinstance(attribute, dict):
            result[None] = "<attribute-not-an-object>"
            continue
        key = attribute.get("key")
        value = attribute.get("value")
        if isinstance(value, dict) and value:
            result[key] = list(value.values())[0]
        else:
            result[key] = None
    return result


def list_attrs(items):
    """Attribute list carried directly (exemplar.filteredAttributes / exemplar.attributes)."""
    if items is None:
        return {}
    if not isinstance(items, list):
        return {None: "<not-a-list>"}
    return attrs_of({"attributes": items})


def identity(resource, scope):
    return json.dumps({
        "service.name": resource.get("service.name"),
        "system_code": resource.get("system_code"),
        "deployment.environment.name": resource.get("deployment.environment.name"),
        "telemetry.sdk.name": resource.get("telemetry.sdk.name"),
        "telemetry.sdk.language": resource.get("telemetry.sdk.language"),
        "telemetry.sdk.version": resource.get("telemetry.sdk.version"),
        "scope.name": scope.get("name"),
        "scope.version": scope.get("version"),
    }, sort_keys=True)


def check_attributes(context, attributes, where, violations):
    allowed = ALLOWED.get(context, set())
    for key in attributes:
        if not isinstance(key, str):
            violations.append({"kind": "malformed_attribute", "where": where,
                               "context": context, "key": repr(key)[:80]})
        elif key not in allowed:
            violations.append({"kind": "attribute_violation", "where": where,
                               "context": context, "key": key})


def check_text(field, value, where, violations):
    if value in (None, ""):
        return
    violations.append({"kind": "text_residue", "where": where, "field": field,
                       "value": str(value)[:80]})


# --------------------------------------------------------------- structure
def inspect_document(document, signal, violations):
    expected = SIGNAL_BLOCK[signal]
    if expected not in document:
        violations.append({"kind": "missing_signal_block", "signal": signal,
                           "expected": expected, "keys": sorted(document.keys())[:12]})
    for key in document:
        if key not in BLOCK_SIGNAL:
            violations.append({"kind": "unknown_top_level", "signal": signal, "key": key})
        elif BLOCK_SIGNAL[key] != signal:
            violations.append({"kind": "cross_signal_block", "signal": signal, "found": key})


def inspect_span(span, violations):
    check_attributes("span", attrs_of(span), "span", violations)
    for event in span.get("events") or []:
        check_attributes("spanevent", attrs_of(event), "spanevent", violations)
    for index, link in enumerate(span.get("links") or []):
        check_attributes("spanlink", attrs_of(link), "span.links[%d]" % index, violations)
    status = span.get("status") or {}
    check_text("status.message", status.get("message"), "span", violations)


def inspect_exemplars(point, where, violations):
    for index, exemplar in enumerate(point.get("exemplars") or []):
        slot = "%s.exemplars[%d]" % (where, index)
        filtered = list_attrs(exemplar.get("filteredAttributes"))
        if filtered:
            violations.append({"kind": "exemplar_attribute_violation", "where": slot,
                               "field": "filteredAttributes", "keys": sorted(map(str, filtered))[:12]})
        check_attributes("datapoint", list_attrs(exemplar.get("attributes")), slot, violations)


def inspect_metric(metric, violations):
    """Returns the datapoint count; unknown/ambiguous types are violations, not silent zeros."""
    name = metric.get("name")
    present = [key for key in METRIC_DATA_KEYS if metric.get(key) is not None]
    check_text("description", metric.get("description"), "metric:%s" % name, violations)

    if not present:
        violations.append({"kind": "unknown_metric_type", "metric": name,
                           "keys": sorted(metric.keys())[:12]})
        return 0
    if len(present) > 1:
        violations.append({"kind": "ambiguous_metric_type", "metric": name, "types": present})

    points = 0
    for type_key in present:
        body = metric.get(type_key)
        if not isinstance(body, dict):
            violations.append({"kind": "malformed_metric_body", "metric": name, "type": type_key,
                               "actual": type(body).__name__})
            continue
        data_points = body.get("dataPoints")
        if not isinstance(data_points, list):
            violations.append({"kind": "malformed_metric_body", "metric": name, "type": type_key,
                               "field": "dataPoints", "actual": type(data_points).__name__})
            continue
        if not data_points:
            violations.append({"kind": "empty_metric", "metric": name, "type": type_key})
            continue
        for index, point in enumerate(data_points):
            where = "datapoint[%d]" % index
            check_attributes("datapoint", attrs_of(point), where, violations)
            inspect_exemplars(point, where, violations)
            points += 1
    return points


def group(documents, signal):
    """Returns (groups, violations). Combinations vs points/rows are counted separately."""
    groups = {}
    violations = []

    for document in documents:
        inspect_document(document, signal, violations)
        block_key = SIGNAL_BLOCK[signal]
        blocks = document.get(block_key)
        if blocks is None:
            continue
        if not isinstance(blocks, list):
            violations.append({"kind": "malformed_block", "block": block_key,
                               "actual": type(blocks).__name__})
            continue

        scope_key, item_key = {
            "traces": ("scopeSpans", "spans"),
            "logs": ("scopeLogs", "logRecords"),
            "metrics": ("scopeMetrics", "metrics"),
        }[signal]

        for block in blocks:
            if not isinstance(block, dict):
                violations.append({"kind": "malformed_block", "block": block_key,
                                   "actual": type(block).__name__})
                continue
            resource = attrs_of(block.get("resource"))
            check_attributes("resource", resource, block_key, violations)

            scopes = block.get(scope_key) or []
            if not isinstance(scopes, list):
                violations.append({"kind": "malformed_block", "block": scope_key,
                                   "actual": type(scopes).__name__})
                continue
            for scope_block in scopes:
                if not isinstance(scope_block, dict):
                    violations.append({"kind": "malformed_block", "block": scope_key,
                                       "actual": type(scope_block).__name__})
                    continue
                scope = scope_block.get("scope") or {}
                check_attributes("scope", attrs_of(scope), scope_key, violations)
                key = identity(resource, scope)
                entry = groups.setdefault(key, {"points": 0, "metrics": set()})

                items = scope_block.get(item_key) or []
                if not isinstance(items, list):
                    violations.append({"kind": "malformed_block", "block": item_key,
                                       "actual": type(items).__name__})
                    continue
                if not items:
                    violations.append({"kind": "empty_scope", "scope": scope_key,
                                       "scopeName": scope.get("name")})
                    continue

                for item in items:
                    if not isinstance(item, dict):
                        violations.append({"kind": "malformed_block", "block": item_key,
                                           "actual": type(item).__name__})
                        continue
                    if item_key == "spans":
                        inspect_span(item, violations)
                        entry["points"] += 1
                    elif item_key == "logRecords":
                        check_attributes("log", attrs_of(item), "log", violations)
                        body = item.get("body") or {}
                        if body:
                            value = list(body.values())[0]
                            if value not in (None, "[BODY_ELIDED]"):
                                violations.append({"kind": "body_violation", "where": "log",
                                                   "value": str(value)[:80]})
                        entry["points"] += 1
                    else:
                        entry["points"] += inspect_metric(item, violations)
                        entry["metrics"].add(item.get("name"))
    return groups, violations


# ------------------------------------------------------------------- driver
def reconcile_dir(evidence_dir):
    report = {"evidenceDir": os.path.abspath(evidence_dir), "signals": {},
              "errors": [], "violations": []}

    for (signal, side), name in FILES.items():
        documents, errors = read_documents(os.path.join(evidence_dir, name))
        report["errors"].extend(errors)
        groups, violations = group(documents, signal)
        points = sum(entry["points"] for entry in groups.values())
        report["signals"].setdefault(signal, {})[side] = {
            "file": name,
            "batches": len(documents),
            "combinations": len(groups),
            "points": points,
            "sampleUnit": SAMPLE_UNIT[signal],
            "identities": [
                {"identity": json.loads(key), "points": value["points"],
                 "metricNames": sorted(name for name in value["metrics"] if name)[:20]}
                for key, value in sorted(groups.items())
            ],
        }
        report["violations"].extend(violations)
        # No samples at all means the whitelist was never exercised for this leg.
        if points == 0 and not errors:
            report["errors"].append({"kind": "no_samples", "signal": signal, "side": side,
                                     "file": name})

    # Two exporter identities must be counted separately, never merged.
    points_by_sdk = {}
    for signal, sides in report["signals"].items():
        for side, payload in sides.items():
            for item in payload["identities"]:
                sdk = item["identity"].get("telemetry.sdk.name") or "unknown"
                bucket = points_by_sdk.setdefault(signal + "/" + side, {})
                bucket[sdk] = bucket.get(sdk, 0) + item["points"]
    report["pointsBySdk"] = points_by_sdk
    report["verdict"] = "PASS" if not report["errors"] and not report["violations"] else "FAIL"
    return report


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--evidence-dir", required=True)
    parser.add_argument("--out", default=None)
    args = parser.parse_args()

    report = reconcile_dir(args.evidence_dir)

    destination = args.out or os.path.join(args.evidence_dir, "reconciliation.json")
    with open(destination, "w", encoding="utf-8") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=2)

    for signal, sides in report["signals"].items():
        for side, payload in sides.items():
            print("%-8s %-6s batches=%d combinations=%d %s=%d"
                  % (signal, side, payload["batches"], payload["combinations"],
                     payload["sampleUnit"], payload["points"]))
    for item in report["errors"]:
        print("ERROR    %s" % json.dumps(item, ensure_ascii=False))
    for item in report["violations"][:40]:
        print("VIOLATION %s" % json.dumps(item, ensure_ascii=False))
    print("pointsBySdk=%s" % json.dumps(report["pointsBySdk"], ensure_ascii=False))
    print("errors=%d whitelist violations=%d verdict=%s"
          % (len(report["errors"]), len(report["violations"]), report["verdict"]))
    return 0 if report["verdict"] == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
