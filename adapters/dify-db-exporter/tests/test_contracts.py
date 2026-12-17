"""Offline contracts for the Dify DB exporter.

No PostgreSQL and no Docker are needed: the pure-logic core is exercised here and
the live puller stays behind an injectable adapter. A cross-artifact test also
locks the exporter's emitted metric names against ``semantic-mapping/dify-v1.yaml``
so code and design cannot drift apart.
"""

from __future__ import annotations

import json
import os
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPO = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT))

from dify_obs_exporter.config import (
    FIXED_SERVICE_NAME,
    load_config,
    validate_server_flags,
)
from dify_obs_exporter.cursor import BadCursor, IncrementalCursor, parse_instant
from dify_obs_exporter.feedback import project_feedback
from dify_obs_exporter.mask import BodyMasker, GOVERNED_IO_KEYS, mask_text
from dify_obs_exporter.projector import (
    CANONICAL_DURATION,
    CANONICAL_TOKEN_USAGE,
    DIFY_REQUEST_COUNT,
    NOT_EMITTED,
    project_message,
)
from dify_obs_exporter.schema_check import (
    SCHEMA,
    SchemaMismatch,
    assert_schema,
    check_schema,
)
from dify_obs_exporter.session_sink import (
    EVENT_FIELDS,
    DifySessionSink,
    SessionMapping,
)
from dify_obs_exporter.topology import (
    ConditionalEdgeUndeclared,
    TopologyReporter,
    dsl_to_document,
    merge_paths,
    to_graph_definition,
)

PROFILE = (
    REPO
    / "observability"
    / "backend"
    / "src"
    / "main"
    / "resources"
    / "semantic-mapping"
    / "dify-v1.yaml"
)

RESOLVED = {
    "id": "id",
    "conversation_id": "conversation_id",
    "query_body": "query",
    "answer_body": "answer",
    "input_tokens": "message_tokens",
    "output_tokens": "answer_tokens",
    "elapsed": "provider_response_latency",
    "created_at": "created_at",
    "user": "from_account_id",
    "status": "status",
}

MESSAGE_ROW = {
    "id": "m1",
    "conversation_id": "c1",
    "query": "我的额度是多少",
    "answer": "您的额度是 50000",
    "message_tokens": 10,
    "answer_tokens": 20,
    "provider_response_latency": 1.5,
    "created_at": "2026-10-05T00:00:00Z",
    "from_account_id": "u1",
    "status": "normal",
}


def _full_actual() -> dict[str, set[str]]:
    return {table: {c for exp in exps for c in exp.candidates} for table, exps in SCHEMA.items()}


class ConfigTest(unittest.TestCase):
    def test_missing_values_warn_and_stay_closed(self):
        cfg = load_config({})
        self.assertFalse(cfg.can_start)
        self.assertFalse(cfg.session_sink_ready)
        joined = " ".join(cfg.warnings)
        self.assertIn("DIFY_PG_DSN", joined)
        self.assertIn("SESSION_SINK", joined)

    def test_service_name_must_stay_distinct(self):
        cfg = load_config({"DIFY_PG_DSN": "dsn", "DIFY_EXPORTER_SERVICE": "credit-mall-dify"})
        self.assertEqual(cfg.service_name, "credit-mall-dify")
        self.assertTrue(any(FIXED_SERVICE_NAME in w for w in cfg.warnings))

    def test_mask_disabled_is_loud(self):
        cfg = load_config({"DIFY_PG_DSN": "dsn", "BANK_DFY_MASK_ENABLED": "false"})
        self.assertFalse(cfg.mask_enabled)
        self.assertTrue(any("MASK_ENABLED is false" in w for w in cfg.warnings))

    def test_server_flags_default_sampling_is_caught(self):
        problems = validate_server_flags({})
        self.assertEqual(len(problems), 2)
        self.assertTrue(any("OTEL_SAMPLING_RATE=0.1" in p for p in problems))
        self.assertTrue(any("ENABLE_OTEL" in p for p in problems))

    def test_server_flags_ok(self):
        self.assertEqual(
            validate_server_flags({"ENABLE_OTEL": "true", "OTEL_SAMPLING_RATE": "1.0"}),
            [],
        )


class MaskTest(unittest.TestCase):
    def test_masks_four_value_classes(self):
        raw = "手机 13812345678 身份证 11010119900307437X 卡 6222020200112233 密钥 sk-abcdef123456"
        out = mask_text(raw)
        self.assertNotIn("13812345678", out)
        self.assertNotIn("11010119900307437X", out)
        self.assertNotIn("6222020200112233", out)
        self.assertNotIn("sk-abcdef123456", out)

    def test_non_sensitive_body_is_untouched(self):
        raw = "查询余额：1000 元，无敏感信息"
        self.assertEqual(mask_text(raw), raw)

    def test_disabled_masker_warns(self):
        masker = BodyMasker(enabled=False)
        out = masker.apply("13812345678")
        self.assertEqual(out, "13812345678")
        self.assertTrue(masker.warnings)

    def test_apply_io_only_governs_body_keys(self):
        masker = BodyMasker()
        payload = {
            "input.value": "手机 13812345678",
            "model": "gpt-x",
            "output.value": "正常内容",
        }
        out = masker.apply_io(payload)
        self.assertNotIn("13812345678", out["input.value"])
        self.assertEqual(out["model"], "gpt-x")
        self.assertEqual(out["output.value"], "正常内容")
        self.assertEqual(set(GOVERNED_IO_KEYS) >= {"input.value", "output.value"}, True)

    def test_apply_message_masks_query_and_answer(self):
        masker = BodyMasker()
        row = {"query": "卡 6222020200112233", "answer": "手机 13812345678"}
        out = masker.apply_message(row, query_key="query", answer_key="answer")
        self.assertNotIn("6222020200112233", out["query"])
        self.assertNotIn("13812345678", out["answer"])


class SchemaCheckTest(unittest.TestCase):
    def test_full_schema_passes(self):
        report = assert_schema(_full_actual())
        self.assertTrue(report.ok)
        self.assertEqual(report.resolved["messages"]["elapsed"], "provider_response_latency")

    def test_missing_table_fails(self):
        actual = _full_actual()
        del actual["workflow_runs"]
        report = check_schema(actual)
        self.assertFalse(report.ok)
        self.assertIn("workflow_runs", report.missing_tables)

    def test_missing_column_reports_diff(self):
        actual = _full_actual()
        actual["message_feedbacks"].discard("rating")
        report = check_schema(actual)
        self.assertFalse(report.ok)
        self.assertIn("message_feedbacks", report.missing_columns)

    def test_assert_raises_with_diff(self):
        actual = _full_actual()
        del actual["messages"]
        with self.assertRaises(SchemaMismatch) as ctx:
            assert_schema(actual)
        self.assertIn("messages", str(ctx.exception))

    def test_d1_has_frozen_the_expectations(self):
        # D1（2026-10-05，真实 1.17.1 实例）之后 PROVISIONAL 必须为 False。
        # 若有人把它改回 True，说明 D1 回填被回退了 —— 这里必须报红。
        from dify_obs_exporter.schema_check import PROVISIONAL

        self.assertFalse(PROVISIONAL)
        self.assertFalse(assert_schema(_full_actual()).provisional)


class CursorTest(unittest.TestCase):
    def test_parse_rejects_naive_and_garbage(self):
        with self.assertRaises(BadCursor):
            parse_instant("2026-10-05T00:00:00")
        with self.assertRaises(BadCursor):
            parse_instant("not-a-time")

    def test_window_uses_lookback(self):
        now = datetime(2026, 10, 5, 12, 0, tzinfo=timezone.utc)
        cursor = IncrementalCursor(watermark="2026-10-05T11:00:00Z", lookback_seconds=1800)
        window = cursor.window(now)
        self.assertEqual(window.end, now)
        self.assertEqual(window.start, datetime(2026, 10, 5, 10, 30, tzinfo=timezone.utc))

    def test_first_run_bounded_by_now(self):
        now = datetime(2026, 10, 5, 12, 0, tzinfo=timezone.utc)
        cursor = IncrementalCursor(lookback_seconds=600)
        window = cursor.window(now)
        self.assertEqual(window.start, now - timedelta(seconds=600))

    def test_advance_only_moves_forward(self):
        cursor = IncrementalCursor(watermark="2026-10-05T11:00:00Z")
        moved_back = cursor.advance(datetime(2026, 10, 5, 10, 0, tzinfo=timezone.utc))
        self.assertFalse(moved_back)
        self.assertEqual(cursor.watermark, datetime(2026, 10, 5, 11, 0, tzinfo=timezone.utc))
        self.assertTrue(cursor.notes)
        self.assertTrue(cursor.advance(datetime(2026, 10, 5, 12, 0, tzinfo=timezone.utc)))

    def test_state_roundtrip(self):
        cursor = IncrementalCursor(watermark="2026-10-05T11:00:00Z", lookback_seconds=900)
        restored = IncrementalCursor.from_state(cursor.to_state())
        self.assertEqual(restored.watermark, cursor.watermark)
        self.assertEqual(restored.lookback_seconds, 900)

    def test_bad_state_version(self):
        with self.assertRaises(BadCursor):
            IncrementalCursor.from_state({"cursor_version": 2})


class ProjectorTest(unittest.TestCase):
    def test_seconds_become_milliseconds(self):
        proj = project_message(MESSAGE_ROW, RESOLVED)
        duration = next(p for p in proj.points if p.name == CANONICAL_DURATION)
        self.assertEqual(duration.value, 1500.0)
        self.assertEqual(duration.unit, "ms")

    def test_tokens_carry_type_attribute(self):
        proj = project_message(MESSAGE_ROW, RESOLVED)
        tokens = [p for p in proj.points if p.name == CANONICAL_TOKEN_USAGE]
        by_type = {p.attributes["gen_ai.token.type"]: p.value for p in tokens}
        self.assertEqual(by_type, {"input": 10, "output": 20})

    def test_request_count_uses_dify_namespace(self):
        proj = project_message(MESSAGE_ROW, RESOLVED)
        self.assertTrue(any(p.name == DIFY_REQUEST_COUNT and p.value == 1 for p in proj.points))

    def test_missing_elapsed_is_not_zero(self):
        row = dict(MESSAGE_ROW)
        row["provider_response_latency"] = None
        proj = project_message(row, RESOLVED)
        self.assertFalse(any(p.name == CANONICAL_DURATION for p in proj.points))
        self.assertTrue(any(s["status"] == "NOT_IMPLEMENTED" for s in proj.skipped))

    def test_zero_latency_is_the_no_latency_sentinel_not_a_real_zero(self):
        # ★ D1 实测：provider_response_latency 是 nullable=False / server_default=0，
        #   Dify 用 0 表示"没测到耗时"。把它当真实 0ms 上报即伪造数据（I-4）。
        row = dict(MESSAGE_ROW)
        row["provider_response_latency"] = 0
        proj = project_message(row, RESOLVED)
        self.assertFalse(any(p.name == CANONICAL_DURATION for p in proj.points))
        self.assertTrue(any(s["status"] == "NOT_IMPLEMENTED" for s in proj.skipped))
        self.assertIsNone(proj.facts["elapsed_ms"])

    def test_negative_latency_is_no_signal(self):
        row = dict(MESSAGE_ROW)
        row["provider_response_latency"] = -1.0
        proj = project_message(row, RESOLVED)
        self.assertFalse(any(p.name == CANONICAL_DURATION for p in proj.points))

    def test_request_count_survives_a_missing_latency(self):
        row = dict(MESSAGE_ROW)
        row["provider_response_latency"] = 0
        proj = project_message(row, RESOLVED)
        self.assertTrue(any(p.name == DIFY_REQUEST_COUNT for p in proj.points))

    def test_model_call_count_is_intentionally_absent(self):
        proj = project_message(MESSAGE_ROW, RESOLVED)
        for name in NOT_EMITTED:
            self.assertFalse(any(p.name == name for p in proj.points))

    def test_facts_carry_user_and_conversation(self):
        proj = project_message(MESSAGE_ROW, RESOLVED)
        self.assertEqual(proj.facts["user"], "u1")
        self.assertEqual(proj.facts["conversation_id"], "c1")
        self.assertEqual(proj.facts["tokens"], {"input": 10, "output": 20})


class NonNormalStatusTest(unittest.TestCase):
    """status != normal ⇒ token/耗时列里的 0 是 Dify 的「未测到」哨兵，不是测量值。"""

    def _row(self, status, **over):
        row = dict(MESSAGE_ROW)
        row["status"] = status
        row.update(over)
        return row

    def test_error_turn_emits_no_tokens_and_no_duration(self):
        row = self._row(
            "error", message_tokens=0, answer_tokens=0, provider_response_latency=0
        )
        proj = project_message(row, RESOLVED, status_key="status")
        self.assertFalse(any(p.name == CANONICAL_DURATION for p in proj.points))
        self.assertFalse(any(p.name == CANONICAL_TOKEN_USAGE for p in proj.points))
        self.assertTrue(any(p.name == DIFY_REQUEST_COUNT for p in proj.points))
        self.assertTrue(any(s["status"] == "SOURCE_NOT_NORMAL" for s in proj.skipped))
        self.assertIsNone(proj.facts["elapsed_ms"])
        self.assertEqual(proj.facts["tokens"], {})
        self.assertEqual(proj.facts["status"], "error")

    def test_stopped_turn_is_excluded_too(self):
        proj = project_message(self._row("stopped"), RESOLVED, status_key="status")
        self.assertFalse(any(p.name == CANONICAL_TOKEN_USAGE for p in proj.points))
        self.assertTrue(any(s["status"] == "SOURCE_NOT_NORMAL" for s in proj.skipped))

    def test_normal_turn_is_unaffected(self):
        proj = project_message(self._row("normal"), RESOLVED, status_key="status")
        self.assertTrue(any(p.name == CANONICAL_DURATION for p in proj.points))
        self.assertEqual(proj.facts["status"], "normal")
        self.assertEqual(proj.skipped, [])

    def test_absent_status_key_behaves_as_before(self):
        row = dict(MESSAGE_ROW)
        row.pop("status")
        proj = project_message(row, RESOLVED)
        self.assertIsNone(proj.facts["status"])
        self.assertTrue(any(p.name == CANONICAL_DURATION for p in proj.points))


class FeedbackTest(unittest.TestCase):
    def test_counts_and_coverage(self):
        rows = [{"rating": "like"}, {"rating": "dislike"}, {"rating": "like"}]
        proj = project_feedback(rows, total_answers=6)
        self.assertEqual((proj.up, proj.down, proj.rated), (2, 1, 3))
        coverage = next(p for p in proj.points if p["name"].endswith("coverage"))
        self.assertEqual(coverage["value"], 0.5)

    def test_no_denominator_is_waiting_not_zero(self):
        proj = project_feedback([{"rating": "like"}], total_answers=None)
        self.assertEqual(proj.coverage_status, "WAITING_SOURCE")
        self.assertFalse(any(p["name"].endswith("coverage") for p in proj.points))

    def test_unknown_rating_is_an_anomaly(self):
        proj = project_feedback([{"rating": "meh"}, {"rating": None}])
        self.assertEqual(len(proj.anomalies), 2)
        self.assertEqual((proj.up, proj.down), (0, 0))


class SessionSinkTest(unittest.TestCase):
    def _cfg(self):
        return load_config(
            {
                "DIFY_PG_DSN": "postgres://readonly",
                "BANK_DFY_SESSION_SINK_URL": "http://sink",
                "BANK_DFY_SESSION_SINK_TOKEN": "token",
            }
        )

    def test_unmapped_conversation_is_refused(self):
        sink = DifySessionSink(self._cfg(), SessionMapping())
        self.assertIsNone(sink.emit("TURN_COMPLETED", conversation_id="c1", message_id="m1"))
        self.assertTrue(any("channel D mapping missing" in w for w in sink.warnings))
        self.assertEqual(sink.events, [])

    def test_bound_conversation_emits_15_fields(self):
        mapping = SessionMapping()
        mapping.bind("c1", "S-biz-1")
        sink = DifySessionSink(self._cfg(), mapping)
        body = sink.emit(
            "TURN_COMPLETED",
            conversation_id="c1",
            message_id="m1",
            user_id="u1",
            safe_projection={"duration_ms": 1500, "tokens": {"input": 10}},
        )
        self.assertIsNotNone(body)
        self.assertEqual(body["session_id"], "S-biz-1")
        self.assertEqual(body["trace_id"], "NO_TRACE:m1")
        self.assertEqual(body["graph_run_id"], "CHAT_ONLY")
        self.assertEqual(set(body), set(EVENT_FIELDS))
        self.assertIn("user_id_token", body["safe_projection"])
        self.assertNotIn("u1", str(body))

    def test_graph_run_id_kept_when_present(self):
        mapping = SessionMapping({"c1": "S1"})
        sink = DifySessionSink(self._cfg(), mapping)
        body = sink.emit("TURN_COMPLETED", conversation_id="c1", graph_run_id="run-9")
        self.assertEqual(body["graph_run_id"], "run-9")

    def test_oversized_projection_goes_dead(self):
        mapping = SessionMapping({"c1": "S1"})
        sink = DifySessionSink(self._cfg(), mapping)
        body = sink.emit(
            "TURN_COMPLETED",
            conversation_id="c1",
            safe_projection={"output_summary": "x" * 5000},
        )
        self.assertIsNone(body)
        self.assertEqual(len(sink.dead), 1)

    def test_outbox_persistence(self):
        mapping = SessionMapping({"c1": "S1"})
        with tempfile.TemporaryDirectory() as tmp:
            sink = DifySessionSink(self._cfg(), mapping, outbox_path=f"{tmp}/outbox.sqlite3")
            sink.emit("TURN_COMPLETED", conversation_id="c1", message_id="m1")
            rows = sink._db.execute("SELECT event_id, status FROM outbox").fetchall()
            self.assertEqual(len(rows), 1)
            self.assertEqual(rows[0][1], "PENDING")
            sink.close()


class _Port:
    def __init__(self) -> None:
        self.rows = []

    def upsert(self, system_key, graph_id, source, payload) -> None:
        self.rows.append((system_key, graph_id, source, payload))


class TopologyTest(unittest.TestCase):
    def _dsl(self, handle: str | None = "true") -> dict:
        return {
            "workflow": {
                "graph": {
                    "nodes": [
                        {"id": "start", "data": {"type": "start", "title": "开始"}},
                        {"id": "branch", "data": {"type": "if-else", "title": "分支"}},
                        {"id": "end", "data": {"type": "end", "title": "结束"}},
                    ],
                    "edges": [
                        {"source": "start", "target": "branch"},
                        {"source": "branch", "target": "end", "sourceHandle": handle},
                    ],
                }
            }
        }

    def test_dsl_normalised_with_conditional_flag(self):
        doc = dsl_to_document(self._dsl())
        self.assertEqual(len(doc["nodes"]), 3)
        branch_edge = next(e for e in doc["edges"] if e["source"] == "branch")
        self.assertTrue(branch_edge["conditional"])

    def test_conditional_without_branch_fails(self):
        reporter = TopologyReporter(_Port())
        with self.assertRaises(ConditionalEdgeUndeclared):
            reporter.report(self._dsl(handle=None), "credit-mall-dify", "chatflow-1")

    def test_report_is_idempotent(self):
        port = _Port()
        reporter = TopologyReporter(port)
        first = reporter.report(self._dsl(), "credit-mall-dify", "chatflow-1")
        second = reporter.report(self._dsl(), "credit-mall-dify", "chatflow-1")
        self.assertFalse(first["skipped"])
        self.assertTrue(second["skipped"])
        self.assertEqual(len(port.rows), 1)
        self.assertEqual(port.rows[0][2], "workflow_snapshot")
        stored = json.loads(port.rows[0][3])
        self.assertIn("nodes", stored)
        self.assertEqual(stored["edges"][1]["cond"]["true"], "end")

    def test_failed_upsert_is_retried(self):
        class Boom(_Port):
            def upsert(self, system_key, graph_id, source, payload) -> None:
                raise RuntimeError("down")

        reporter = TopologyReporter(Boom())
        with self.assertRaises(RuntimeError):
            reporter.report(self._dsl(), "credit-mall-dify", "chatflow-1")
        port = _Port()
        reporter._port = port
        reporter.report(self._dsl(), "credit-mall-dify", "chatflow-1")
        self.assertEqual(len(port.rows), 1)

    def test_graph_definition_keeps_topology_and_drops_node_config(self):
        converted = to_graph_definition(self._dsl(), "chatflow-1")
        definition = converted["definition"]
        self.assertEqual(definition["graphId"], "chatflow-1")
        self.assertEqual(definition["nodes"][0], {"id": "start", "label": "开始"})
        self.assertEqual(definition["edges"][1]["cond"], {"true": "end"})
        self.assertIn("node.data except title", converted["dropped"])
        self.assertNotIn("prompt", json.dumps(definition))

    def test_credit_mall_chatflow_becomes_platform_definition(self):
        try:
            import yaml
        except ImportError:
            self.skipTest("PyYAML not installed")
        raw = yaml.safe_load((REPO / "demo" / "credit-mall-dify" / "chatflow.yml").read_text(encoding="utf-8"))
        converted = to_graph_definition(raw, "credit-mall-dify")
        definition = converted["definition"]
        labels = {node["id"]: node["label"] for node in definition["nodes"]}
        self.assertEqual(labels["kb"], "检索分期规则")
        branch = next(edge for edge in definition["edges"] if edge.get("from") == "branch" and "cond" in edge)
        self.assertEqual(branch["cond"], {"case_hit": "llm", "case_miss": "tool"})
        encoded = json.dumps(definition, ensure_ascii=False)
        self.assertNotIn("gpt-4o-mini", encoded)
        self.assertNotIn("你是信用卡商城助手", encoded)
        self.assertLessEqual(len(encoded), 8192)

    def test_merge_paths_marks_walked_and_undeclared(self):
        declared = [{"source": "start", "target": "branch", "sourceHandle": None, "conditional": False},
                    {"source": "branch", "target": "end", "sourceHandle": "true", "conditional": True}]
        executions = [
            {"node_id": "branch", "predecessor_node_id": "start"},
            {"node_id": "end", "predecessor_node_id": "branch"},
            {"node_id": "ghost", "predecessor_node_id": "nowhere"},
        ]
        rows = merge_paths(declared, executions)
        walked = [r for r in rows if r["style"] == "solid"]
        undeclared = [r for r in rows if r["style"] == "dashed"]
        self.assertEqual(len(walked), 2)
        self.assertEqual(len(undeclared), 1)
        self.assertEqual(undeclared[0]["label"], "DSL 未声明")


class ProfileAlignmentTest(unittest.TestCase):
    """Code and profile must not drift apart."""

    def setUp(self):
        self.text = PROFILE.read_text(encoding="utf-8")

    def test_no_ghost_id(self):
        # A comment may name the id to say it is absent; no YAML value may use it.
        values = "\n".join(
            line for line in self.text.splitlines() if not line.lstrip().startswith("#")
        )
        self.assertNotIn("RUN-013", values)

    def test_strip_covers_all_projector_namespaces(self):
        self.assertIn('"dify."', self.text)
        self.assertIn('"gen_ai."', self.text)

    def test_projector_metric_names_survive_stripping_to_match_rules(self):
        prefixes = ("dify.", "node.", "gen_ai.")
        emitted = (CANONICAL_DURATION, CANONICAL_TOKEN_USAGE, DIFY_REQUEST_COUNT)
        for name in emitted:
            stripped = name
            for prefix in prefixes:
                if stripped.startswith(prefix):
                    stripped = stripped[len(prefix):]
                    break
            self.assertIn(f"source_name: {stripped}", self.text)

    def test_redaction_uses_real_key_names(self):
        self.assertIn("mask_value_patterns", self.text)
        self.assertNotIn("pii_value_mask", self.text)
        self.assertIn("governed_io_keys", self.text)

    def test_forbidden_excludes_absent_ids_and_unapproved_tool_count(self):
        line = next(l for l in self.text.splitlines() if l.startswith("forbidden_metrics:"))
        for ghost in ("RUN-013", "AGT-021", "AGT-022"):
            self.assertNotIn(ghost, line)
        # AGT-020 exists; this source is not approved to map it, independently of forbidden IDs.
        self.assertNotIn("AGT-020", line)

    def test_tool_instruments_stay_unmapped_while_real_catalog_has_a1_count(self):
        catalog = Path(os.environ.get("OBS_METRIC_CATALOG_PATH")
                       or REPO / "observability/backend/src/main/resources/observability/metric-catalog-v1.yaml").read_text(encoding="utf-8")
        section = catalog.split('  - id: "AGT-020"\n', 1)[1].split("\n  - id:", 1)[0]
        for field in ('canonical_name: "ai.agent.tool.execution.count"', 'semantic_type: "COUNT"',
                      'instrument: "COUNTER"', 'unit: "{call}"', 'status: "WAITING_SOURCE"',
                      'allowed_tags: ["tool_name"]'):
            self.assertIn(field, section)
        active = "\n".join(line for line in self.text.splitlines() if not line.lstrip().startswith("#"))
        self.assertNotIn("AGT-020", active)
        self.assertNotIn("source_name: tool.", active)


if __name__ == "__main__":
    unittest.main()
