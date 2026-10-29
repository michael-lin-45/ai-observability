#!/usr/bin/env python3
"""诊断对账器的离线契约测试（AR-03）。

不连 Collector、不连库、不发请求：在本进程内构造 OTLP JSON 文件，直接调用
`reconcile.reconcile_dir()` 纯函数，断言它对下列情形**显式判负**：
  * 缺文件 / 空文件 / 坏 JSON 行 / 非法文档（非对象）
  * 零必需样本（每信号每侧都必须有点/行）
  * 跨信号串入（traces 文件里出现 resourceLogs 等）
  * 未知顶层键 / 未知 metric 类型 / 同 metric 多类型 / 空 datapoints / 空 scope 块
  * span.links 属性、exemplar.filteredAttributes 泄漏
  * span.status.message、metric.description 残留文本

运行：python test/observability/ai-insight-closure/test_reconcile.py
退出码：0 全绿；1 有失败。
"""

import copy
import json
import os
import shutil
import sys
import tempfile
import time
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import reconcile  # noqa: E402

NOW = str(int(time.time() * 1_000_000_000))
PREV = str(int(time.time() * 1_000_000_000) - 60_000_000_000)
TRACE_ID = "a" * 32
SPAN_ID = "b" * 16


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
        return {"key": key, "value": {"kvlistValue": {"values": [attr(k, v) for k, v in value.items()]}}}
    return {"key": key, "value": {"stringValue": str(value)}}


def resource(service_name="mobile-ai-demo", sdk="opentelemetry"):
    return {"attributes": [
        attr("service.name", service_name),
        attr("telemetry.sdk.name", sdk),
        attr("telemetry.sdk.language", "java"),
        attr("telemetry.sdk.version", "1.0.0"),
    ]}


def span(**overrides):
    base = {
        "traceId": TRACE_ID, "spanId": SPAN_ID, "name": "POST /api/bank/chat",
        "startTimeUnixNano": NOW, "endTimeUnixNano": NOW,
        "attributes": [attr("ai.metric.id", "AGT-001")],
        "events": [], "links": [], "status": {"code": 1},
    }
    base.update(overrides)
    return base


def datapoint(**overrides):
    base = {"attributes": [attr("ai.metric.id", "AGT-001")],
            "startTimeUnixNano": PREV, "timeUnixNano": NOW, "asInt": "7"}
    base.update(overrides)
    return base


def traces_document(spans=None):
    return {"resourceSpans": [{"resource": resource(), "scopeSpans": [
        {"scope": {"name": "aic-probe", "version": "1"},
         "spans": [span()] if spans is None else spans}]}]}


def logs_document(records=None):
    default = [{"timeUnixNano": NOW, "body": {"stringValue": "[BODY_ELIDED]"},
                "attributes": [attr("ai.metric.id", "AGT-001")]}]
    return {"resourceLogs": [{"resource": resource(), "scopeLogs": [
        {"scope": {"name": "aic-probe", "version": "1"},
         "logRecords": default if records is None else records}]}]}


def metrics_document(metrics=None):
    default = [{"name": "probe.counter", "unit": "1",
                "sum": {"dataPoints": [datapoint()], "aggregationTemporality": 2, "isMonotonic": True}}]
    return {"resourceMetrics": [{"resource": resource(sdk="io.micrometer"), "scopeMetrics": [
        {"scope": {"name": "aic-probe", "version": "1"},
         "metrics": default if metrics is None else metrics}]}]}


def clean_bundle():
    return {
        ("traces", "entry"): [traces_document()],
        ("traces", "proc"): [traces_document()],
        ("logs", "entry"): [logs_document()],
        ("logs", "proc"): [logs_document()],
        ("metrics", "entry"): [metrics_document()],
        ("metrics", "proc"): [metrics_document()],
    }


def write_bundle(directory, documents):
    """Only the keys present in `documents` are written; missing keys mean a missing file."""
    for key, name in reconcile.FILES.items():
        if key not in documents:
            continue
        path = os.path.join(directory, name)
        with open(path, "w", encoding="utf-8") as handle:
            for document in documents[key]:
                handle.write(json.dumps(document, ensure_ascii=False) + "\n")


class ReconcileContract(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.mkdtemp(prefix="aic-reconcile-")

    def tearDown(self):
        shutil.rmtree(self.directory, ignore_errors=True)

    def run_reconcile(self, documents):
        write_bundle(self.directory, documents)
        return reconcile.reconcile_dir(self.directory)

    @staticmethod
    def kinds(report):
        found = set()
        for bucket in ("errors", "violations"):
            for item in report.get(bucket) or []:
                found.add(item.get("kind"))
        return found

    def assert_fails(self, report, kind):
        self.assertEqual("FAIL", report["verdict"],
                         "expected FAIL, got %s: %s" % (report["verdict"],
                                                        json.dumps(report.get("errors"), ensure_ascii=False)))
        self.assertIn(kind, self.kinds(report),
                      "expected error kind %r, got %s" % (kind, sorted(self.kinds(report))))

    # ---------- baseline ----------
    def test_clean_bundle_passes(self):
        report = self.run_reconcile(clean_bundle())
        self.assertEqual("PASS", report["verdict"],
                         json.dumps(report.get("errors"), ensure_ascii=False))
        self.assertEqual([], report["violations"])
        self.assertEqual(1, report["signals"]["traces"]["entry"]["points"])
        self.assertEqual(1, report["signals"]["logs"]["proc"]["points"])
        self.assertEqual(1, report["signals"]["metrics"]["entry"]["points"])

    # ---------- file level ----------
    def test_missing_file_is_not_an_empty_pass(self):
        documents = clean_bundle()
        del documents[("logs", "proc")]
        self.assert_fails(self.run_reconcile(documents), "missing_file")

    def test_empty_file_is_not_an_empty_pass(self):
        documents = clean_bundle()
        documents[("metrics", "entry")] = []
        self.assert_fails(self.run_reconcile(documents), "empty_file")

    def test_bad_json_is_not_swallowed(self):
        documents = clean_bundle()
        write_bundle(self.directory, documents)
        with open(os.path.join(self.directory, "otel-proc-logs.json"), "a", encoding="utf-8") as handle:
            handle.write('{"resourceLogs": [ broken\n')
        self.assert_fails(reconcile.reconcile_dir(self.directory), "bad_json")

    def test_non_object_document_is_reported(self):
        documents = clean_bundle()
        documents[("traces", "entry")] = [[]]
        self.assert_fails(self.run_reconcile(documents), "bad_document")

    # ---------- structure ----------
    def test_zero_samples_fails(self):
        documents = clean_bundle()
        documents[("traces", "entry")] = [{}]
        self.assert_fails(self.run_reconcile(documents), "missing_signal_block")
        self.assertIn("no_samples", self.kinds(self.run_reconcile(documents)))

    def test_cross_signal_block_fails(self):
        documents = clean_bundle()
        documents[("traces", "entry")] = [logs_document()]
        self.assert_fails(self.run_reconcile(documents), "cross_signal_block")

    def test_unknown_top_level_key_fails(self):
        documents = clean_bundle()
        document = traces_document()
        document["somethingElse"] = []
        documents[("traces", "entry")] = [document]
        self.assert_fails(self.run_reconcile(documents), "unknown_top_level")

    def test_empty_scope_block_fails(self):
        documents = clean_bundle()
        documents[("traces", "entry")] = [{"resourceSpans": [
            {"resource": resource(), "scopeSpans": [{"scope": {"name": "aic-probe"}, "spans": []}]}]}]
        self.assert_fails(self.run_reconcile(documents), "empty_scope")

    # ---------- metric types ----------
    def test_all_five_metric_types_are_parsed(self):
        metrics = [
            {"name": "m.sum", "unit": "1",
             "sum": {"dataPoints": [datapoint()], "aggregationTemporality": 2, "isMonotonic": True}},
            {"name": "m.gauge", "unit": "1", "gauge": {"dataPoints": [datapoint()]}},
            {"name": "m.histogram", "unit": "ms", "histogram": {
                "dataPoints": [{"attributes": [attr("ai.metric.id", "AGT-001")], "timeUnixNano": NOW,
                                "count": "1", "sum": 1.0, "bucketCounts": ["1"], "explicitBounds": []}],
                "aggregationTemporality": 2}},
            {"name": "m.expo", "unit": "1", "exponentialHistogram": {
                "dataPoints": [{"attributes": [attr("ai.metric.id", "AGT-001")], "timeUnixNano": NOW,
                                "count": "1", "sum": 1.0, "scale": 0, "zeroCount": "0",
                                "positive": {"offset": 0, "bucketCounts": ["1"]}}],
                "aggregationTemporality": 2}},
            {"name": "m.summary", "unit": "1", "summary": {
                "dataPoints": [{"attributes": [attr("ai.metric.id", "AGT-001")], "timeUnixNano": NOW,
                                "count": "1", "sum": 1.0, "quantileValues": []}]}},
        ]
        documents = clean_bundle()
        documents[("metrics", "entry")] = [metrics_document(metrics)]
        report = self.run_reconcile(documents)
        self.assertEqual("PASS", report["verdict"], json.dumps(report.get("errors"), ensure_ascii=False))
        self.assertEqual(5, report["signals"]["metrics"]["entry"]["points"])

    def test_unknown_metric_type_fails(self):
        documents = clean_bundle()
        documents[("metrics", "entry")] = [metrics_document([{"name": "m.unknown", "unit": "1"}])]
        self.assert_fails(self.run_reconcile(documents), "unknown_metric_type")

    def test_ambiguous_metric_type_fails(self):
        documents = clean_bundle()
        documents[("metrics", "entry")] = [metrics_document([{
            "name": "m.both", "unit": "1",
            "sum": {"dataPoints": [datapoint()], "aggregationTemporality": 2},
            "gauge": {"dataPoints": [datapoint()]},
        }])]
        self.assert_fails(self.run_reconcile(documents), "ambiguous_metric_type")

    def test_metric_without_datapoints_fails(self):
        documents = clean_bundle()
        documents[("metrics", "entry")] = [metrics_document([{
            "name": "m.empty", "unit": "1",
            "sum": {"dataPoints": [], "aggregationTemporality": 2}}])]
        self.assert_fails(self.run_reconcile(documents), "empty_metric")

    # ---------- AR-03: links / exemplar / text residue ----------
    def test_span_link_attributes_are_checked(self):
        documents = clean_bundle()
        documents[("traces", "proc")] = [traces_document([span(links=[{
            "traceId": "c" * 32, "spanId": "d" * 16,
            "attributes": [attr("probe.map", {"nested": "PROBE_SECRET_NESTED", "n": 2})],
        }])])]
        self.assert_fails(self.run_reconcile(documents), "attribute_violation")

    def test_exemplar_filtered_attributes_are_checked(self):
        documents = clean_bundle()
        documents[("metrics", "proc")] = [metrics_document([{
            "name": "m.exemplar", "unit": "1",
            "sum": {"dataPoints": [datapoint(exemplars=[{
                "timeUnixNano": NOW, "asDouble": 1.0,
                "filteredAttributes": [attr("probe.array", ["PROBE_SECRET_STRING", "b"])],
            }])], "aggregationTemporality": 2, "isMonotonic": True},
        }])]
        self.assert_fails(self.run_reconcile(documents), "exemplar_attribute_violation")

    def test_status_message_is_checked(self):
        documents = clean_bundle()
        documents[("traces", "entry")] = [traces_document([
            span(status={"code": 2, "message": "PROBE_SECRET_STRING"})])]
        self.assert_fails(self.run_reconcile(documents), "text_residue")

    def test_metric_description_is_checked(self):
        documents = clean_bundle()
        documents[("metrics", "entry")] = [metrics_document([{
            "name": "m.desc", "unit": "1", "description": "PROBE_SECRET_STRING",
            "sum": {"dataPoints": [datapoint()], "aggregationTemporality": 2}}])]
        self.assert_fails(self.run_reconcile(documents), "text_residue")

    def test_log_body_must_be_elided(self):
        documents = clean_bundle()
        documents[("logs", "proc")] = [logs_document([
            {"timeUnixNano": NOW, "body": {"stringValue": "PROBE_SECRET_BODY"},
             "attributes": [attr("ai.metric.id", "AGT-001")]}])]
        self.assert_fails(self.run_reconcile(documents), "body_violation")

    # ---------- SDK accounting ----------
    def test_points_are_split_by_sdk(self):
        documents = clean_bundle()
        documents[("metrics", "entry")] = [
            metrics_document([{"name": "m.micro", "unit": "1",
                               "sum": {"dataPoints": [datapoint()], "aggregationTemporality": 2}}]),
            {"resourceMetrics": [{"resource": resource(sdk="opentelemetry"), "scopeMetrics": [
                {"scope": {"name": "aic-probe"}, "metrics": [
                    {"name": "m.otel", "unit": "1",
                     "sum": {"dataPoints": [datapoint(), datapoint()], "aggregationTemporality": 2}}]}]}]},
        ]
        report = self.run_reconcile(documents)
        self.assertEqual("PASS", report["verdict"], json.dumps(report.get("errors"), ensure_ascii=False))
        bucket = report["pointsBySdk"]["metrics/entry"]
        self.assertEqual(1, bucket.get("io.micrometer"))
        self.assertEqual(2, bucket.get("opentelemetry"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
