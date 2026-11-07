"""Synthetic converter contracts; never native EVT-10 evidence."""
import csv
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from jiuwen_evt10_evidence import freeze, mapping_config, platform_rows, source_rows
from jiuwen_evt10_span_oracle import OracleFailure, oracle


TRACE = "1" * 32
MAPPING = {"identity": "execution.id", "attempt": "execution.attempt", "phase": "execution.phase"}
HEADER = ["SPAN_ID", "TRACE_ID", "PARENT_SPAN_ID", "SERVICE_NAME", "ATTRIBUTES",
          "START_TIME", "END_TIME", "STATUS_CODE", "INSTRUMENTATION_SCOPE"]
NS = "1700000000000000001"


def attrs():
    return {"execution.id": "request-1", "execution.attempt": 1, "execution.phase": "server",
            "gen_ai.prompt": "Do not project arbitrary payload into row evidence."}


def csv_bytes(**changes):
    values = dict(zip(HEADER, ["2" * 16, TRACE, "", "intent-agent", json.dumps(attrs()),
                              NS, "1700000000000000002", "OK", "sdk.scope"]))
    values.update(changes)
    stream = io.StringIO(newline="")
    writer = csv.writer(stream)
    writer.writerow(HEADER)
    writer.writerow([values[key] for key in HEADER])
    return stream.getvalue().encode("utf-8")


def tap(**changes):
    value = {"traceId": TRACE, "spanId": "2" * 16, "parentSpanId": "0" * 16,
             "name": "name-does-not-select-execution", "serviceName": "intent-agent", "_scope": "sdk.scope",
             "startNanos": NS, "endNanos": "1700000000000000002", "statusCode": "OK", "attributes": attrs()}
    value.update(changes)
    return {"label": "tapA", "spans": [value]}


def source(value=None):
    return source_rows(json.dumps(tap() if value is None else value).encode(), MAPPING, "tapA")


def spec():
    return {"schema_version": 2, "trace_id": TRACE, "unit": "epoch_ns", "phases": [["server", 1]],
            "expected_executions": [{"identity": "request-1", "attempt": 1, "phase": "server",
                                     "service": "intent-agent", "instrumentation_scope": "sdk.scope"}],
            "external_parent_ids": []}


class ProjectionTest(unittest.TestCase):
    def test_independent_rows_compare_in_real_v2_oracle(self):
        platform = platform_rows(csv_bytes(), MAPPING, "epoch_ns")
        sdk = source()
        self.assertEqual(oracle(spec(), platform, sdk)["spans"], 1)
        self.assertEqual(platform[0]["start_time"], NS)
        self.assertNotIn("attributes", platform[0])
        self.assertNotIn("gen_ai.prompt", json.dumps(platform))

    def test_sql_iso_nine_digits_are_not_rounded(self):
        data = csv_bytes(START_TIME="2023-11-15T06:13:20.000000001+08:00",
                         END_TIME="2023-11-14T22:13:20.000000002Z")
        self.assertEqual(platform_rows(data, MAPPING, "iso"), source())

    def test_naive_sql_time_and_legacy_six_columns_reject(self):
        with self.assertRaises(OracleFailure):
            platform_rows(csv_bytes(START_TIME="2023-11-14 22:13:20.000001"), MAPPING, "iso")
        old = b"SPAN_ID,TRACE_ID,PARENT_SPAN_ID,OPERATION_NAME,SERVICE_NAME,ATTRIBUTES\na,b,,op,service,{}\n"
        with self.assertRaisesRegex(OracleFailure, "missing time/status/scope"):
            platform_rows(old, MAPPING, "iso")

    def test_missing_tap_status_is_not_defaulted_to_ok_or_unset(self):
        value = tap()
        del value["spans"][0]["statusCode"]
        with self.assertRaisesRegex(OracleFailure, "explicit status"):
            source(value)

    def test_actual_scope_status_and_nanosecond_changes_reach_the_oracle(self):
        for changes in [{"_scope": "adapter.scope"}, {"statusCode": "ERROR"},
                        {"startNanos": "1700000000000000002"}]:
            with self.subTest(changes=changes), self.assertRaises(OracleFailure):
                oracle(spec(), platform_rows(csv_bytes(), MAPPING, "epoch_ns"), source(tap(**changes)))

    def test_duplicates_are_preserved_so_oracle_rejects_instrumentation_twice(self):
        value = tap()
        value["spans"].append(dict(value["spans"][0], spanId="3" * 16))
        converted = source(value)
        self.assertEqual(len(converted), 2)
        with self.assertRaisesRegex(OracleFailure, "duplicate execution"):
            oracle(spec(), converted, converted)

    def test_execution_fields_cannot_be_borrowed_from_name_or_spec(self):
        for missing in MAPPING.values():
            value = tap()
            del value["spans"][0]["attributes"][missing]
            with self.subTest(missing=missing), self.assertRaisesRegex(OracleFailure, "source attributes missing"):
                source(value)

    def test_bad_attempts_json_duplicate_attributes_and_empty_rows_reject(self):
        for attempt in [True, 0, -1, "1.0", ""]:
            value = tap()
            value["spans"][0]["attributes"]["execution.attempt"] = attempt
            with self.subTest(attempt=attempt), self.assertRaises(OracleFailure):
                source(value)
        with self.assertRaises(OracleFailure):
            source_rows(b'{"label":"tapA","spans":[],"spans":[]}', MAPPING, "tapA")
        with self.assertRaises(OracleFailure):
            platform_rows(b"TRACE_ID,trace_id\na,b\n", MAPPING, "epoch_ns")
        with self.assertRaises(OracleFailure):
            source({"label": "tapB", "spans": tap()["spans"]})

    def test_mapping_only_names_three_real_attributes_not_constant_values(self):
        self.assertEqual(mapping_config({"schema_version": 1, "execution_attributes": MAPPING}), MAPPING)
        for value in [{"schema_version": 1, "execution_attributes": MAPPING, "scope": "sdk.scope"},
                      {"schema_version": 1, "execution_attributes": dict(MAPPING, phase="execution.id")}]:
            with self.assertRaises(OracleFailure):
                mapping_config(value)


class FreezeAndCliTest(unittest.TestCase):
    def test_three_cli_steps_feed_the_unchanged_oracle(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            tool = str(Path(__file__).with_name("jiuwen_evt10_evidence.py"))
            harness = str(Path(__file__).with_name("jiuwen_evt10_span_oracle.py"))
            (root / "plan.json").write_text(json.dumps(spec()))
            (root / "release.json").write_text('{"role":"synthetic-component-fixture"}')
            commands = [[sys.executable, tool, "freeze", "--plan", str(root / "plan.json"),
                         "--manifest", str(root / "release.json"), "--run-id", "unit-round-1",
                         "--platform-path", str(root / "spans.csv"), "--platform-path", str(root / "platform.json"),
                         "--output-dir", str(root / "frozen")]]
            self.assertEqual(subprocess.run(commands[0], capture_output=True).returncode, 0)
            (root / "mapping.json").write_text(json.dumps({"schema_version": 1, "execution_attributes": MAPPING}))
            (root / "spans.csv").write_bytes(csv_bytes())
            (root / "tap.jsonl").write_text(json.dumps(tap()))
            for origin, extra in [("platform", ["--input", str(root / "spans.csv"), "--time-unit", "epoch_ns"]),
                                  ("source", ["--input", str(root / "tap.jsonl"), "--label", "tapA"])]:
                commands.append([sys.executable, tool, origin, *extra, "--mapping", str(root / "mapping.json"),
                                 "--output", str(root / (origin + ".json")), "--receipt", str(root / (origin + "-receipt.json"))])
                self.assertEqual(subprocess.run(commands[-1], capture_output=True).returncode, 0)
            commands.append([sys.executable, harness, "--spec", str(root / "frozen/spec.json"),
                             "--platform", str(root / "platform.json"), "--source", str(root / "source.json"),
                             "--output", str(root / "verdict.json")])
            self.assertEqual(subprocess.run(commands[-1], capture_output=True).returncode, 0)
            self.assertEqual(json.loads((root / "verdict.json").read_bytes())["verdict"], "ROW_COMPARISON_PASS")

    def test_freeze_real_v2_shape_and_create_only_binding(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            receipt = freeze(json.dumps(spec()).encode(), b'{"release":"unit-fixture"}', "round-1",
                             root / "frozen", [root / "spans.csv", root / "platform.json"])
            self.assertEqual(receipt["runId"], "round-1")
            self.assertEqual(json.loads((root / "frozen/spec.json").read_bytes()), spec())
            with self.assertRaises(FileExistsError):
                freeze(json.dumps(spec()).encode(), b'{}', "round-1", root / "frozen", [root / "spans.csv"])

    def test_cannot_freeze_after_platform_capture_or_without_trace_identity(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "spans.csv").write_text("already read", encoding="utf-8")
            with self.assertRaisesRegex(OracleFailure, "already exists"):
                freeze(json.dumps(spec()).encode(), b'{}', "round-1", root / "late", [root / "spans.csv"])
            self.assertFalse((root / "late").exists())
            bad = spec()
            bad["trace_id"] = "TBD"
            with self.assertRaises(OracleFailure):
                freeze(json.dumps(bad).encode(), b'{}', "round-1", root / "fake", [root / "future.csv"])

    def test_cli_conversion_and_missing_status_exit_are_real(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "mapping.json").write_text(json.dumps({"schema_version": 1, "execution_attributes": MAPPING}))
            value = tap()
            path = root / "tap.jsonl"
            path.write_text(json.dumps(value))
            command = [sys.executable, str(Path(__file__).with_name("jiuwen_evt10_evidence.py")), "source",
                       "--input", str(path), "--mapping", str(root / "mapping.json"), "--label", "tapA"]
            good = subprocess.run(command + ["--output", str(root / "good.json"), "--receipt", str(root / "good-receipt.json")], capture_output=True)
            self.assertEqual(good.returncode, 0)
            self.assertEqual(json.loads((root / "good.json").read_bytes()), source())
            del value["spans"][0]["statusCode"]
            path.write_text(json.dumps(value))
            bad = subprocess.run(command + ["--output", str(root / "bad.json"), "--receipt", str(root / "bad-receipt.json")], capture_output=True)
            self.assertEqual(bad.returncode, 1)
            self.assertFalse((root / "bad.json").exists())


class SourceEnvelopeProjectionTest(unittest.TestCase):
    def stored_csv(self, **metadata_changes):
        metadata = {"version": 1, "trace_id": TRACE, "span_id": "2" * 16, "parent_span_id": None,
                    "instrumentation_scope": "sdk.scope", "scope_version": "1.0",
                    "start_time_unix_nano": NS, "end_time_unix_nano": "1700000000000000002", "status_code": "OK"}
        metadata.update(metadata_changes)
        data = attrs()
        data["obs.otlp.source.v1"] = metadata
        return csv_bytes(ATTRIBUTES=json.dumps(data), START_TIME="0", END_TIME="0", INSTRUMENTATION_SCOPE="ignored")

    def test_explicit_envelope_mode_keeps_exact_source_and_ignores_normalized_display_time(self):
        self.assertEqual(platform_rows(self.stored_csv(), MAPPING, "epoch_ns", True), source())

    def test_legacy_rows_cannot_implicitly_fill_missing_envelope(self):
        with self.assertRaisesRegex(OracleFailure, "envelope v1 missing"):
            platform_rows(csv_bytes(), MAPPING, "epoch_ns", True)

    def test_wrong_version_binding_status_or_raw_time_reject(self):
        for change in [{"version": True}, {"version": 2}, {"trace_id": "a" * 32},
                       {"span_id": "b" * 16}, {"parent_span_id": "a" * 16}, {"status_code": "ERROR"},
                       {"start_time_unix_nano": "18446744073709551616"}, {"start_time_unix_nano": 1},
                       {"start_time_unix_nano": "1.2"}, {"instrumentation_scope": ""}]:
            with self.subTest(change=change), self.assertRaises(OracleFailure):
                platform_rows(self.stored_csv(**change), MAPPING, "epoch_ns", True)

    def test_scope_and_one_nanosecond_differences_still_fail_the_unmodified_oracle(self):
        for change in [{"instrumentation_scope": "wrong.scope"}, {"start_time_unix_nano": "1700000000000000002"}]:
            with self.subTest(change=change), self.assertRaises(OracleFailure):
                oracle(spec(), platform_rows(self.stored_csv(**change), MAPPING, "epoch_ns", True), source())


if __name__ == "__main__":
    unittest.main()
