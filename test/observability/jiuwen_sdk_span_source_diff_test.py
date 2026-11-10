#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""`jiuwen_sdk_span_source_diff.py` 的判定力回归（P06 / N9-MT06）。

这份测试证明的是**差分器本身能判红**，不是任何一次真实运行通过：
* 正控：四层同一组 ID ⇒ PASS；
* 负控（逐条对应 79 §5「正控和空源、错 run、等数却缺失、多发抵消、缺 ID/重复 ID 分别能判红」）：
  空源、错 run、总数相等但缺 ID、多发+缺失相互抵消、缺 ID、同层重复 ID、adapter 增量、
  未批准过滤、缺层输入 ⇒ 各自给出预期的 RED/UNDECIDED 与理由码。

真实链路的正控证据必须来自真实 SDK 导出 + 真实 collector/ingest/persistence 原件；
本文件不生成、也不代替那种证据。跑法：
  python -X utf8 test/observability/jiuwen_sdk_span_source_diff_test.py
退出码：0 全绿；1 有失败。
"""

from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "test" / "observability"))

from jiuwen_sdk_span_source_diff import RED, PASS, UNDECIDED, classify  # noqa: E402

RUN = "run-1102-a"


def span(span_id, *, run=RUN, name="tool.query_balance", scope="core.tracerotel", **extra):
    entry = {"spanId": span_id, "name": name, "_scope": scope, "runId": run}
    entry.update(extra)
    return entry


def layers(export, collector, ingest, persist):
    return {"export": export, "collector": collector, "ingest": ingest, "persist": persist}


def reconcile(export, collector, ingest, persist, **kwargs):
    data = layers(export, collector, ingest, persist)
    kwargs.setdefault("run_id", RUN)
    # The allowlist gate is part of the verdict; sample spans use one SDK scope.
    kwargs.setdefault("allowed_scopes", ["core.tracerotel"])
    return classify(data["export"], data["collector"], data["ingest"], data["persist"], **kwargs)


def reasons_of(report, span_id):
    return report["perId"][span_id]["reasons"]


class SpanSourceDiffTest(unittest.TestCase):

    def test_positive_identical_identity_sets_across_all_layers(self):
        spans = [span("aa01"), span("aa02", name="tool.query_products")]
        report = reconcile(spans, spans, spans, spans)
        self.assertEqual(PASS, report["verdict"], report["summary"])
        self.assertTrue(report["totalsAreEqual"])
        self.assertEqual([], report["findings"])

    def test_empty_source_with_downstream_spans_is_red(self):
        report = reconcile([], [span("aa01")], [span("aa01")], [span("aa01")])
        self.assertEqual(RED, report["verdict"])
        self.assertEqual(["UNEXPECTED_ID"], reasons_of(report, "aa01"))

    def test_empty_everything_is_undecided_not_pass(self):
        report = reconcile([], [], [], [])
        self.assertEqual(UNDECIDED, report["verdict"])
        self.assertIn("zero-sample", report["summary"])

    def test_absent_layer_is_undecided_not_pass(self):
        spans = [span("aa01")]
        report = classify(spans, None, spans, spans, run_id=RUN)
        self.assertEqual(UNDECIDED, report["verdict"])
        self.assertIn("COLLECTOR", report["summary"])
        self.assertFalse(report["layersProvided"]["collector"])

    def test_wrong_run_is_red(self):
        other = [span("aa01", run="run-other")]
        report = reconcile(other, other, other, other)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("RUN_MISMATCH@run-other", reasons_of(report, "aa01"))

    def test_equal_totals_with_missing_id_is_red(self):
        export = [span("aa01"), span("aa02")]
        downstream = [span("aa01"), span("aa03")]
        report = reconcile(export, downstream, downstream, downstream)
        self.assertEqual(RED, report["verdict"])
        self.assertTrue(report["totalsAreEqual"], "totals must be equal here")
        self.assertIn("MISSING_AT_COLLECTOR", reasons_of(report, "aa02"))
        self.assertIn("UNEXPECTED_ID", reasons_of(report, "aa03"))

    def test_multi_send_and_missing_cancel_out_is_still_red(self):
        export = [span("aa01"), span("aa02"), span("aa03"), span("aa05")]
        # aa02 lost while aa04 is delivered twice: totals stay 4 vs 4
        collector = [span("aa01"), span("aa03"), span("aa04"), span("aa05")]
        report = reconcile(export, collector, collector, collector)
        self.assertEqual(RED, report["verdict"])
        self.assertTrue(report["totalsAreEqual"])
        self.assertIn("MISSING_AT_COLLECTOR", reasons_of(report, "aa02"))
        self.assertEqual("UNEXPECTED_ID", reasons_of(report, "aa04")[0])

    def test_missing_at_each_downstream_layer_is_reported_per_layer(self):
        full = [span("aa01")]
        report = reconcile(full, full, [], full)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("MISSING_AT_INGEST", reasons_of(report, "aa01"))

        report = reconcile(full, full, full, [])
        self.assertIn("MISSING_AT_PERSISTENCE", reasons_of(report, "aa01"))

    def test_duplicate_id_inside_one_layer_is_red(self):
        export = [span("aa01")]
        collector = [span("aa01"), span("aa01")]
        report = reconcile(export, collector, export, export)
        self.assertEqual(RED, report["verdict"])
        self.assertTrue(any(reason.startswith("DUPLICATE_ID@COLLECTOR")
                            for reason in reasons_of(report, "aa01")))

    def test_adapter_scope_increment_is_red(self):
        spans = [span("aa01")]
        adapter = [span("aa01"), span("bb02", scope="bank.adapter")]
        report = reconcile(spans, adapter, adapter, adapter, adapter_scope="bank.adapter")
        self.assertEqual(RED, report["verdict"])
        self.assertEqual(1, len(report["adapterHits"]))
        self.assertTrue(any(reason.startswith("ADAPTER_SPAN_INCREMENT")
                            for finding in report["findings"]
                            for reason in finding["reasons"]))

    def test_adapter_scope_absent_leaves_verdict_pass(self):
        spans = [span("aa01")]
        report = reconcile(spans, spans, spans, spans, adapter_scope="bank.adapter")
        self.assertEqual(PASS, report["verdict"])
        self.assertEqual([], report["adapterHits"])

    def test_approved_filter_is_attributed_not_red(self):
        export = [span("aa01", filteredBy="APPROVED_SAMPLER_DROP")]
        report = reconcile(export, [], [], [], approved_filters=["APPROVED_SAMPLER_DROP"])
        self.assertEqual(PASS, report["verdict"], report["summary"])
        self.assertIn("FILTERED_APPROVED:APPROVED_SAMPLER_DROP", reasons_of(report, "aa01"))

    def test_unapproved_filter_is_red(self):
        export = [span("aa01", filteredBy="SOME_DROP")]
        report = reconcile(export, [], [], [])
        self.assertEqual(RED, report["verdict"])
        self.assertIn("FILTERED_UNAPPROVED:SOME_DROP", reasons_of(report, "aa01"))

    def test_approved_rule_does_not_excuse_a_loss_after_the_collector(self):
        export = [span("aa01", filteredBy="APPROVED_SAMPLER_DROP")]
        report = reconcile(export, export, [], [], approved_filters=["APPROVED_SAMPLER_DROP"])
        self.assertEqual(RED, report["verdict"])
        self.assertIn("MISSING_AT_INGEST", reasons_of(report, "aa01"))
        self.assertIn("APPROVED_RULE_DOES_NOT_EXPLAIN_LATER_LOSS", reasons_of(report, "aa01"))

    def test_otlp_json_shape_is_accepted(self):
        def otlp(span_id):
            return {"resourceSpans": [{"scopeSpans": [{"scope": {"name": "core.tracerotel"},
                    "spans": [{"spanId": span_id, "name": "tool.x", "runId": RUN}]}]}]}
        report = reconcile(otlp("aa01"), otlp("aa01"), otlp("aa01"), otlp("aa01"))
        self.assertEqual(PASS, report["verdict"], report["summary"])

    def test_otlp_jsonl_batch_list_is_accepted(self):
        # Collector JSONL loads as a list of resourceSpans batches, one per line.
        def otlp(span_ids):
            return {"resourceSpans": [{"scopeSpans": [{"scope": {"name": "core.tracerotel"},
                    "spans": [{"spanId": span_id, "name": "tool.x", "runId": RUN}
                              for span_id in span_ids]}]}]}
        export = [span("aa01"), span("aa02")]
        collector = [otlp(["aa01"]), otlp(["aa02"])]
        report = reconcile(export, collector, export, export)
        self.assertEqual(PASS, report["verdict"], report["summary"])
        self.assertEqual([], report["findings"])

    def test_cli_exit_codes(self):
        script = ROOT / "test" / "observability" / "jiuwen_sdk_span_source_diff.py"
        spans = [span("aa01")]
        with tempfile.TemporaryDirectory() as tmp:
            paths = {}
            for name in ("export", "collector", "ingest", "persist"):
                path = Path(tmp) / f"{name}.json"
                path.write_text(json.dumps(spans), encoding="utf-8")
                paths[name] = str(path)
            base = [sys.executable, "-X", "utf8", str(script),
                    "--export", paths["export"], "--collector", paths["collector"],
                    "--ingest", paths["ingest"], "--persist", paths["persist"], "--run-id", RUN,
                    "--allowed-scope", "core.tracerotel"]
            ok = subprocess.run(base, capture_output=True, text=True)
            self.assertEqual(0, ok.returncode, ok.stderr[-800:])
            self.assertEqual(PASS, json.loads(ok.stdout)["verdict"])

            broken = list(spans) + [span("bb02")]
            Path(paths["persist"]).write_text(json.dumps(broken), encoding="utf-8")
            red = subprocess.run(base, capture_output=True, text=True)
            self.assertEqual(1, red.returncode, red.stderr[-800:])
            self.assertEqual(RED, json.loads(red.stdout)["verdict"])

            Path(paths["ingest"]).write_text(json.dumps([]), encoding="utf-8")
            lost = subprocess.run(base, capture_output=True, text=True)
            self.assertEqual(1, lost.returncode, lost.stderr[-800:])
            self.assertEqual(RED, json.loads(lost.stdout)["verdict"])

            for name in ("export", "collector", "ingest", "persist"):
                Path(paths[name]).write_text(json.dumps([]), encoding="utf-8")
            zero_sample = subprocess.run(base, capture_output=True, text=True)
            self.assertEqual(2, zero_sample.returncode, zero_sample.stderr[-800:])
            self.assertEqual(UNDECIDED, json.loads(zero_sample.stdout)["verdict"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
