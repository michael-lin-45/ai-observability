#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""p06_span_layers_collect 的判定力测试：装配不补层，缺层判 UNDECIDED，缺 ID 判 RED。"""

import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from p06_span_layers_collect import collect, collect_by_session  # noqa: E402

RUN = "run-p06"
TRACE = "0af7651916cd43dd8448eb211c80319c"


def span(span_id, name="agent.run", scope="bank.agent", service="bank-svc"):
    return {
        "spanId": span_id, "traceId": TRACE, "parentSpanId": "",
        "name": name, "startNanos": 1, "endNanos": 2,
        "_scope": scope, "serviceName": service,
        "attributes": {"run.id": RUN},
    }


def otlp_doc(span_dict):
    return {"resourceSpans": [{
        "resource": {"attributes": [{"key": "service.name",
                                     "value": {"stringValue": span_dict.get("serviceName")}}]},
        "scopeSpans": [{"scope": {"name": span_dict["_scope"]},
                        "spans": [{"spanId": span_dict["spanId"], "traceId": span_dict["traceId"],
                                   "name": span_dict["name"]}]}],
    }]}


class CollectTest(unittest.TestCase):

    def _dir(self, tmp, export, collector, ingest, persist_rows, tap_errors=()):
        directory = Path(tmp)
        (directory / "export-tap.jsonl").write_text(
            json.dumps({"label": "sdk-export", "spans": export,
                        **({"parseError": tap_errors[0]} if tap_errors else {})}) + "\n",
            encoding="utf-8")
        (directory / "ingest-tap.jsonl").write_text(
            json.dumps({"label": "ingest-delivered", "spans": ingest}) + "\n", encoding="utf-8")
        if collector is None:
            (directory / "collector-traces.jsonl").unlink(missing_ok=True)
        else:
            (directory / "collector-traces.jsonl").write_text(
                "\n".join(json.dumps(otlp_doc(s)) for s in collector) + "\n", encoding="utf-8")
        csv_path = directory / "spans.csv"
        with io.open(csv_path, "w", encoding="utf-8", newline="") as handle:
            handle.write("SPAN_ID,TRACE_ID,PARENT_SPAN_ID,OPERATION_NAME,SERVICE_NAME\n")
            for row in persist_rows:
                handle.write(f"{row['spanId']},{row['traceId']},,{row['name']},bank-svc\n")
        return directory, csv_path

    def test_all_four_layers_complete_is_pass(self):
        with tempfile.TemporaryDirectory() as tmp:
            spans = [span("aa01"), span("aa02")]
            directory, csv_path = self._dir(tmp, spans, spans, spans, spans)
            report = collect(directory, csv_path, RUN, allowed_scopes=["bank.agent"])
        self.assertEqual("PASS", report["verdict"], report)
        self.assertEqual({"export": 2, "collector": 2, "ingest": 2, "persist": 2}, report["layerCounts"])

    def test_missing_persist_row_is_red(self):
        with tempfile.TemporaryDirectory() as tmp:
            spans = [span("aa01"), span("aa02")]
            directory, csv_path = self._dir(tmp, spans, spans, spans, spans[:1])
            report = collect(directory, csv_path, RUN, allowed_scopes=["bank.agent"])
        self.assertEqual("RED", report["verdict"], report)
        reasons = [f["reasons"] for f in report["findings"] if f["spanId"] == "aa02"]
        self.assertIn("MISSING_AT_PERSISTENCE", reasons[0])

    def test_absent_collector_file_is_undecided_not_pass(self):
        with tempfile.TemporaryDirectory() as tmp:
            spans = [span("aa01")]
            directory, csv_path = self._dir(tmp, spans, None, spans, spans)
            report = collect(directory, csv_path, RUN, allowed_scopes=["bank.agent"])
        self.assertEqual("UNDECIDED", report["verdict"], report)
        self.assertIsNone(report["layerCounts"]["collector"])
        self.assertTrue(any("collector file missing" in note for note in report["notes"]))

    def test_tap_parse_error_is_reported(self):
        with tempfile.TemporaryDirectory() as tmp:
            spans = [span("aa01")]
            directory, csv_path = self._dir(tmp, spans, spans, spans, spans,
                                            tap_errors=("IllegalArgumentException: boom",))
            report = collect(directory, csv_path, RUN, allowed_scopes=["bank.agent"])
        self.assertTrue(any("parseError" in note for note in report["notes"]), report["notes"])
        self.assertEqual("RED", report["verdict"], report)
        self.assertTrue(any("PARSE_ERROR" in f["reasons"] for f in report["findings"]))

    def test_wrong_run_is_red(self):
        with tempfile.TemporaryDirectory() as tmp:
            spans = [span("aa01")]
            for entry in spans:
                entry["attributes"] = {"run.id": "another-run"}
            directory, csv_path = self._dir(tmp, spans, spans, spans, spans)
            report = collect(directory, csv_path, RUN, allowed_scopes=["bank.agent"])
        self.assertEqual("RED", report["verdict"], report)
        reasons = [f["reasons"] for f in report["findings"] if f["spanId"] == "aa01"]
        self.assertIn("RUN_MISMATCH@another-run", reasons[0])


def otlp_with_session(span_dict, session):
    return {"resourceSpans": [{
        "resource": {"attributes": [{"key": "service.name",
                                     "value": {"stringValue": span_dict.get("serviceName")}}]},
        "scopeSpans": [{"scope": {"name": span_dict["_scope"]},
                        "spans": [{
                            "spanId": span_dict["spanId"],
                            "traceId": span_dict["traceId"],
                            "name": span_dict["name"],
                            "attributes": [{"key": "session.id", "value": {"stringValue": session}}],
                        }]}],
    }]}


def write_round(directory, session, spans, parse_error=None, collector_extra=()):
    directory = Path(directory)
    directory.mkdir(parents=True, exist_ok=True)
    owned = []
    for item in spans:
        entry = dict(item)
        attributes = dict(entry.get("attributes") or {})
        attributes["session.id"] = session
        attributes["run.id"] = session
        entry["attributes"] = attributes
        owned.append(entry)
    record = {"label": "sdk-export", "spans": owned}
    if parse_error:
        record["parseError"] = parse_error
    (directory / "export-tap.jsonl").write_text(json.dumps(record) + "\n", encoding="utf-8")
    (directory / "ingest-tap.jsonl").write_text(
        json.dumps({"label": "ingest-delivered", "spans": owned}) + "\n", encoding="utf-8")
    collector_spans = list(owned) + list(collector_extra)
    lines = [json.dumps(otlp_with_session(entry, entry["attributes"]["session.id"]))
             for entry in collector_spans]
    (directory / "collector-traces.jsonl").write_text("\n".join(lines) + "\n", encoding="utf-8")
    csv_path = directory / "spans.csv"
    with io.open(csv_path, "w", encoding="utf-8", newline="") as handle:
        handle.write("SPAN_ID,TRACE_ID,PARENT_SPAN_ID,OPERATION_NAME,SERVICE_NAME\n")
        for row in owned:
            handle.write(f"{row['spanId']},{row['traceId']},,{row['name']},bank-svc\n")
    return csv_path


class SessionAssemblyTest(unittest.TestCase):

    def test_complete_expected_round_still_passes(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            spans = [span("aa01"), span("aa02")]
            csv_path = write_round(root / "round-a", "session-a", spans)
            result = collect_by_session([root / "round-a"], csv_path, expected_sessions=["session-a"],
                                        allowed_scopes=["bank.agent"])
        self.assertEqual("PASS", result["verdict"], result)
        self.assertEqual([], result["blockers"])

    def test_complete_round_without_expected_sessions_is_not_pass(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            csv_path = write_round(root / "round-a", "session-a", [span("aa01")])
            result = collect_by_session([root / "round-a"], csv_path, allowed_scopes=["bank.agent"])
        self.assertEqual("UNDECIDED", result["verdict"], result)
        self.assertTrue(any("expected sessions were not declared" in note for note in result["notes"]))

    def test_missing_expected_round_is_red(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            csv_path = write_round(root / "round-a", "session-a", [span("aa01")])
            result = collect_by_session(
                [root / "round-a"], csv_path, expected_sessions=["session-a", "session-b"],
                allowed_scopes=["bank.agent"])
        self.assertEqual("RED", result["verdict"], result)
        self.assertEqual("RED", result["reports"]["session-b"]["verdict"])
        self.assertTrue(any(item == "MISSING_ROUND:session-b" for item in result["blockers"]))

    def test_parse_error_beside_complete_round_is_red(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            csv_path = write_round(root / "round-a", "session-a", [span("aa01")],
                                   parse_error="IllegalArgumentException: boom")
            result = collect_by_session([root / "round-a"], csv_path, expected_sessions=["session-a"],
                                        allowed_scopes=["bank.agent"])
        self.assertEqual("RED", result["verdict"], result)
        self.assertTrue(any("parseError" in item for item in result["blockers"]))

    def test_downstream_only_session_is_red(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            foreign = span("bb01")
            foreign["attributes"] = {"session.id": "session-b", "run.id": "session-b"}
            foreign["traceId"] = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
            csv_path = write_round(root / "round-a", "session-a", [span("aa01")],
                                   collector_extra=(foreign,))
            result = collect_by_session([root / "round-a"], csv_path, allowed_scopes=["bank.agent"])
        self.assertEqual("RED", result["verdict"], result)
        self.assertIn("session-b", result["reports"])
        self.assertEqual("RED", result["reports"]["session-b"]["verdict"])

    def test_unattributed_span_is_red(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            csv_path = write_round(root / "round-a", "session-a", [span("aa01")])
            export_path = root / "round-a" / "export-tap.jsonl"
            record = json.loads(export_path.read_text(encoding="utf-8"))
            stray = span("cc01")
            stray["attributes"] = {"run.id": RUN}
            record["spans"].append(stray)
            export_path.write_text(json.dumps(record) + "\n", encoding="utf-8")
            result = collect_by_session([root / "round-a"], csv_path, expected_sessions=["session-a"],
                                        allowed_scopes=["bank.agent"])
        self.assertEqual("RED", result["verdict"], result)
        self.assertTrue(any("cannot be attributed" in item for item in result["blockers"]))

    def test_missing_ledger_in_requested_directory_is_red(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            csv_path = write_round(root / "round-a", "session-a", [span("aa01")])
            empty = root / "round-b"
            empty.mkdir()
            result = collect_by_session([root / "round-a", empty], csv_path,
                                        expected_sessions=["session-a"],
                                        allowed_scopes=["bank.agent"])
        self.assertEqual("RED", result["verdict"], result)
        self.assertTrue(any("ledger missing" in item for item in result["blockers"]))


if __name__ == "__main__":
    unittest.main(verbosity=2)
