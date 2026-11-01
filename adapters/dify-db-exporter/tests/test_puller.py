"""Contract tests for the pull loop (74 §A1).

The DB surface is faked: no PostgreSQL, no psycopg. The same ``MessagePuller``
code path that runs live is driven here with an in-memory gateway that filters,
orders and limits exactly like the SQL does.
"""

from __future__ import annotations

import sys
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from dify_obs_exporter.config import load_config
from dify_obs_exporter.cursor import IncrementalCursor
from dify_obs_exporter.mask import BodyMasker
from dify_obs_exporter.projector import CANONICAL_DURATION, CANONICAL_TOKEN_USAGE
from dify_obs_exporter.puller import MessagePuller, db_instant, fingerprint
from dify_obs_exporter.schema_check import SCHEMA, SchemaMismatch
from dify_obs_exporter.session_sink import DifySessionSink, SessionMapping

T0 = datetime(2026, 10, 5, 12, 0, 0, tzinfo=timezone.utc)


def _full_actual_with_optional() -> dict[str, set[str]]:
    actual = {t: {c for exp in exps for c in exp.candidates} for t, exps in SCHEMA.items()}
    actual["messages"].add("workflow_run_id")  # optional column, present in D1
    return actual


def _message(**over) -> dict:
    row = {
        "id": "m1",
        "conversation_id": "c1",
        "query": "我的额度是多少",
        "answer": "您的额度是 50000",
        "message_tokens": 10,
        "answer_tokens": 20,
        "provider_response_latency": 1.5,
        "created_at": T0 - timedelta(minutes=5),
        "from_account_id": "u1",
        "status": "normal",
        "workflow_run_id": None,
    }
    row.update(over)
    return row


class FakeGateway:
    """Mimics ``PgGateway``: filter on the key column, order, then limit."""

    def __init__(self, tables=None, rows=None) -> None:
        self.tables = tables if tables is not None else _full_actual_with_optional()
        self.rows = rows or {}
        self.calls: list[tuple] = []

    def column_map(self, tables):
        return {t: set(self.tables[t]) for t in tables if t in self.tables}

    def select_rows(self, table, columns, key_col, start_iso, end_iso, limit):
        self.calls.append((table, tuple(columns), key_col, start_iso, end_iso, limit))
        start, end = _dt(start_iso), _dt(end_iso)
        keep = [
            row
            for row in self.rows.get(table, [])
            if start <= _dt(row[key_col]) <= end
        ]
        keep.sort(key=lambda row: _dt(row[key_col]))
        keep = keep[:limit]
        return [{c: row.get(c) for c in columns} for row in keep]


def _dt(value) -> datetime:
    """Parse either flavour of bound instant; a naive value is read as UTC."""
    if isinstance(value, datetime):
        return value if value.tzinfo else value.replace(tzinfo=timezone.utc)
    parsed = datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    return parsed if parsed.tzinfo else parsed.replace(tzinfo=timezone.utc)


def _cfg(**over):
    env = {
        "DIFY_PG_DSN": "postgres://readonly",
        "BANK_DFY_SESSION_SINK_URL": "http://sink",
        "BANK_DFY_SESSION_SINK_TOKEN": "token",
    }
    env.update(over)
    return load_config(env)


def _puller(gateway, *, cfg=None, cursor=None, sink=None, masker=None, pusher=None):
    mapping = SessionMapping()
    mapping.bind("c1", "S-biz-1")
    if sink is None:
        sink = DifySessionSink(_cfg() if cfg is None else cfg, mapping)
    return MessagePuller(
        cfg or _cfg(),
        gateway,
        cursor=cursor or IncrementalCursor(watermark="2026-10-05T11:00:00Z", lookback_seconds=1800),
        masker=masker,
        sink=sink,
        pusher=pusher,
        now_fn=lambda: T0,
    )


class FingerprintTest(unittest.TestCase):
    def test_stable_and_row_specific(self):
        self.assertEqual(fingerprint("messages", "m1", T0), fingerprint("messages", "m1", T0))
        self.assertNotEqual(fingerprint("messages", "m1", T0), fingerprint("messages", "m2", T0))
        self.assertEqual(len(fingerprint("messages", "m1", T0)), 32)


class SchemaGateTest(unittest.TestCase):
    def test_missing_table_refuses_startup(self):
        tables = _full_actual_with_optional()
        del tables["workflow_runs"]
        puller = _puller(FakeGateway(tables=tables))
        with self.assertRaises(SchemaMismatch) as ctx:
            puller.pull_once()
        self.assertIn("workflow_runs", str(ctx.exception))

    def test_missing_column_refuses_startup(self):
        tables = _full_actual_with_optional()
        tables["messages"].discard("provider_response_latency")
        with self.assertRaises(SchemaMismatch):
            _puller(FakeGateway(tables=tables)).pull_once()

    def test_no_select_happens_when_schema_fails(self):
        tables = _full_actual_with_optional()
        del tables["messages"]
        gateway = FakeGateway(tables=tables)
        with self.assertRaises(SchemaMismatch):
            _puller(gateway).pull_once()
        self.assertEqual(gateway.calls, [])


class HappyPathTest(unittest.TestCase):
    def setUp(self):
        self.gateway = FakeGateway(rows={"messages": [_message()], "message_feedbacks": []})
        self.puller = _puller(self.gateway)
        self.result = self.puller.pull_once()

    def test_metrics_projected_with_canonical_names(self):
        names = {p["name"] for p in self.result.metrics}
        self.assertIn(CANONICAL_DURATION, names)
        self.assertIn(CANONICAL_TOKEN_USAGE, names)
        duration = next(p for p in self.result.metrics if p["name"] == CANONICAL_DURATION)
        self.assertEqual(duration["value"], 1500.0)
        self.assertEqual(duration["unit"], "ms")

    def test_session_event_emitted_with_business_session(self):
        self.assertEqual(len(self.result.session_events), 1)
        body = self.result.session_events[0]
        self.assertEqual(body["session_id"], "S-biz-1")
        self.assertEqual(body["event_type"], "TURN_COMPLETED")
        self.assertEqual(self.result.session_refused, 0)

    def test_cursor_advanced_to_max_created_at(self):
        self.assertTrue(self.result.advanced)
        self.assertEqual(self.puller.cursor.watermark, T0 - timedelta(minutes=5))

    def test_optional_column_requested_when_present(self):
        _, columns, *_ = self.gateway.calls[0]
        self.assertIn("workflow_run_id", columns)

    def test_no_errors_and_ok(self):
        self.assertTrue(self.result.ok)
        self.assertEqual(self.result.errors, [])


class MaskingTest(unittest.TestCase):
    def test_bodies_are_masked_before_they_leave(self):
        row = _message(query="卡 6222020200112233", answer="手机 13812345678")
        gateway = FakeGateway(rows={"messages": [row], "message_feedbacks": []})
        result = _puller(gateway).pull_once()
        blob = str(result.session_events)
        self.assertNotIn("6222020200112233", blob)
        self.assertNotIn("13812345678", blob)

    def test_disabled_masker_is_loud_but_not_silent(self):
        row = _message(answer="手机 13812345678")
        gateway = FakeGateway(rows={"messages": [row], "message_feedbacks": []})
        result = _puller(gateway, masker=BodyMasker(enabled=False)).pull_once()
        self.assertTrue(any("masking disabled" in w for w in result.warnings))


class IdempotencyTest(unittest.TestCase):
    def test_lookback_rereads_are_recognised_not_recounted(self):
        gateway = FakeGateway(rows={"messages": [_message()], "message_feedbacks": []})
        puller = _puller(gateway)
        first = puller.pull_once()
        second = puller.pull_once()
        self.assertEqual(first.messages_seen, 1)
        self.assertEqual(second.messages_seen, 1)  # lookback re-reads the row
        self.assertEqual(len(second.duplicates), 1)
        self.assertEqual(len(second.metrics), 0)
        self.assertEqual(len(second.session_events), 0)

    def test_non_advancing_watermark_is_noted(self):
        gateway = FakeGateway(rows={"messages": [], "message_feedbacks": []})
        puller = _puller(gateway)
        first = puller.pull_once()
        self.assertFalse(first.advanced)  # empty window never moves the watermark


class BatchLimitTest(unittest.TestCase):
    def test_limit_hit_is_recorded(self):
        rows = [_message(id=f"m{i}", created_at=T0 - timedelta(minutes=5 - i)) for i in range(3)]
        gateway = FakeGateway(rows={"messages": rows, "message_feedbacks": []})
        result = _puller(gateway, cfg=_cfg(BANK_DFY_BATCH_LIMIT="1")).pull_once()
        self.assertTrue(result.limit_hit)
        self.assertEqual(result.messages_seen, 1)

    def test_limit_hit_with_zero_lookback_warns(self):
        rows = [_message(id=f"m{i}", created_at=T0 - timedelta(minutes=5 - i)) for i in range(3)]
        gateway = FakeGateway(rows={"messages": rows, "message_feedbacks": []})
        cursor = IncrementalCursor(watermark="2026-10-05T11:00:00Z", lookback_seconds=0)
        result = _puller(gateway, cfg=_cfg(BANK_DFY_BATCH_LIMIT="1"), cursor=cursor).pull_once()
        self.assertTrue(any("lookback=0" in w for w in result.warnings))


class NonNormalTurnTest(unittest.TestCase):
    """An errored turn is still a request, but never a 0-token / 0 ms measurement."""

    def _run(self, **over):
        gateway = FakeGateway(rows={"messages": [_message(**over)], "message_feedbacks": []})
        return _puller(gateway).pull_once()

    def test_error_turn_contributes_request_but_no_tokens(self):
        result = self._run(
            status="error", message_tokens=0, answer_tokens=0, provider_response_latency=0
        )
        self.assertFalse(any(p["name"].endswith("token.usage") for p in result.metrics))
        self.assertFalse(any(p["name"] == CANONICAL_DURATION for p in result.metrics))
        self.assertTrue(any(p["name"] == "dify.request.count" for p in result.metrics))
        self.assertTrue(any(s["status"] == "SOURCE_NOT_NORMAL" for s in result.skipped))

    def test_error_turn_is_reported_as_a_failed_session_event(self):
        result = self._run(status="error", answer="")
        self.assertEqual(len(result.session_events), 1)
        event = result.session_events[0]
        self.assertEqual(event["event_type"], "TURN_FAILED")
        self.assertEqual(event["status"], "FAILED")

    def test_stopped_turn_maps_to_the_stopped_status(self):
        result = self._run(status="stopped")
        self.assertEqual(result.session_events[0]["status"], "STOPPED")

    def test_normal_turn_still_maps_to_completed(self):
        result = self._run(status="normal")
        self.assertEqual(result.session_events[0]["event_type"], "TURN_COMPLETED")
        self.assertEqual(result.session_events[0]["status"], "COMPLETED")

    def test_status_is_carried_in_the_row_facts(self):
        result = self._run(status="error")
        self.assertEqual(result.facts[0]["status"], "error")


class NaiveUtcBindingTest(unittest.TestCase):
    """Dify's ``created_at`` is ``timestamp without time zone`` (UTC wall clock).

    Binding an ISO string with ``Z`` lets PostgreSQL silently drop the offset, so
    the puller binds a naive UTC string instead. These tests pin that choice.
    """

    def test_db_instant_has_no_offset_suffix(self):
        bound = db_instant(T0)
        self.assertEqual(bound, "2026-10-05T12:00:00.000000")
        self.assertNotIn("Z", bound)
        self.assertNotIn("+", bound)

    def test_db_instant_normalises_any_offset_to_utc(self):
        other = datetime(2026, 10, 5, 20, 0, 0, tzinfo=timezone(timedelta(hours=8)))
        self.assertEqual(db_instant(other), "2026-10-05T12:00:00.000000")

    def test_bound_window_is_naive_for_both_tables(self):
        gateway = FakeGateway(rows={"messages": [_message()], "message_feedbacks": []})
        _puller(gateway).pull_once()
        self.assertTrue(gateway.calls)
        for _table, _cols, _key, start, end, _limit in gateway.calls:
            for bound in (start, end):
                self.assertNotIn("Z", bound)
                self.assertNotIn("+", bound)

    def test_window_still_finds_the_row_after_the_binding_change(self):
        gateway = FakeGateway(rows={"messages": [_message()], "message_feedbacks": []})
        self.assertEqual(_puller(gateway).pull_once().messages_seen, 1)


class ZeroLatencyTest(unittest.TestCase):
    """``provider_response_latency`` 0 is Dify's "no latency" sentinel, not 0 ms."""

    def test_zero_latency_is_not_reported_as_a_zero_ms_duration(self):
        row = _message(provider_response_latency=0)
        gateway = FakeGateway(rows={"messages": [row], "message_feedbacks": []})
        result = _puller(gateway).pull_once()
        self.assertFalse(any(p["name"] == CANONICAL_DURATION for p in result.metrics))
        self.assertTrue(any(s["status"] == "NOT_IMPLEMENTED" for s in result.skipped))
        self.assertEqual(result.errors, [])

    def test_the_turn_is_still_counted_as_a_request(self):
        row = _message(provider_response_latency=0)
        gateway = FakeGateway(rows={"messages": [row], "message_feedbacks": []})
        result = _puller(gateway).pull_once()
        self.assertTrue(any(p["name"] == "dify.request.count" for p in result.metrics))
        self.assertEqual(len(result.session_events), 1)
        self.assertIsNone(result.session_events[0]["safe_projection"].get("duration_ms"))


class ErrorDisciplineTest(unittest.TestCase):
    def test_unprojectable_row_is_recorded_not_swallowed(self):
        bad = _message(id="bad", provider_response_latency="not-a-number")
        good = _message(id="good", created_at=T0 - timedelta(minutes=4))
        gateway = FakeGateway(rows={"messages": [bad, good], "message_feedbacks": []})
        result = _puller(gateway).pull_once()
        self.assertFalse(result.ok)
        self.assertEqual(len(result.errors), 1)
        self.assertEqual(result.errors[0]["message_id"], "bad")
        self.assertEqual(len(result.session_events), 1)  # the good row still went through

    def test_no_sink_counts_as_refused(self):
        gateway = FakeGateway(rows={"messages": [_message()], "message_feedbacks": []})
        mapping = SessionMapping()
        mapping.bind("c1", "S-biz-1")
        sink = DifySessionSink(_cfg(), mapping)
        puller = MessagePuller(_cfg(), gateway, sink=None, now_fn=lambda: T0)
        result = puller.pull_once()
        self.assertEqual(result.session_refused, 1)
        self.assertEqual(result.session_events, [])
        self.assertEqual(sink.events, [])

    def test_unmapped_conversation_is_refused_with_warning(self):
        gateway = FakeGateway(rows={"messages": [_message()], "message_feedbacks": []})
        sink = DifySessionSink(_cfg(), SessionMapping())  # no channel D binding
        result = _puller(gateway, sink=sink).pull_once()
        self.assertEqual(result.session_refused, 1)
        self.assertTrue(any("channel D mapping missing" in w for w in result.warnings))


class FeedbackTest(unittest.TestCase):
    def test_coverage_is_waiting_without_a_denominator(self):
        rows = [{"message_id": "m1", "rating": "like", "created_at": T0 - timedelta(minutes=1)}]
        gateway = FakeGateway(rows={"messages": [], "message_feedbacks": rows})
        result = _puller(gateway).pull_once()
        self.assertEqual(result.messages_seen, 0)
        self.assertEqual(result.feedback_coverage_status, "WAITING_SOURCE")
        self.assertFalse(any(p["name"].endswith("coverage") for p in result.feedback_points))

    def test_coverage_uses_messages_in_window_as_denominator(self):
        messages = [
            _message(id="m1", created_at=T0 - timedelta(minutes=3)),
            _message(id="m2", created_at=T0 - timedelta(minutes=2)),
        ]
        feedbacks = [{"message_id": "m1", "rating": "like", "created_at": T0 - timedelta(minutes=1)}]
        gateway = FakeGateway(rows={"messages": messages, "message_feedbacks": feedbacks})
        result = _puller(gateway).pull_once()
        coverage = next(p for p in result.feedback_points if p["name"].endswith("coverage"))
        self.assertEqual(coverage["value"], 0.5)
        self.assertEqual(result.feedback_coverage_status, "OK")

    def test_unknown_rating_is_an_anomaly(self):
        rows = [{"message_id": "m1", "rating": "meh", "created_at": T0 - timedelta(minutes=1)}]
        gateway = FakeGateway(rows={"messages": [], "message_feedbacks": rows})
        result = _puller(gateway).pull_once()
        self.assertEqual(len(result.feedback_anomalies), 1)


class PushWiringTest(unittest.TestCase):
    """74 §A1 循环末段：投影出来的点要经 pusher 推出去（未接线时留空，不伪造计数）。"""

    def _gateway(self):
        return FakeGateway(rows={"messages": [_message()], "message_feedbacks": []})

    def test_without_a_pusher_the_report_stays_empty(self):
        result = _puller(self._gateway()).pull_once()
        self.assertEqual(result.push, {})
        self.assertEqual(result.to_dict()["push"], {})
        self.assertFalse(any("push" in w for w in result.warnings))

    def test_with_a_pusher_the_projected_points_leave_with_the_source_label(self):
        from dify_obs_exporter.otlp_push import (
            SOURCE_LABEL,
            SOURCE_VALUE,
            MetricPusher,
            RecordingPushGateway,
        )

        push_gw = RecordingPushGateway()
        result = _puller(
            self._gateway(), pusher=MetricPusher(_cfg(), push_gw)
        ).pull_once()

        self.assertEqual(len(push_gw.batches), 1)
        batch = push_gw.batches[0]
        self.assertEqual(batch["resource"][SOURCE_LABEL], SOURCE_VALUE)
        self.assertEqual(result.push["pushed"], len(batch["points"]))
        # 计时点按毫秒推出去，与本模块"不做单位换算"的声明一致。
        durations = [p for p in batch["points"] if p["name"] == CANONICAL_DURATION]
        self.assertEqual(len(durations), 1)
        self.assertEqual(durations[0]["unit"], "ms")
        self.assertEqual(durations[0]["attributes"][SOURCE_LABEL], SOURCE_VALUE)
        # 缺数不伪造：非 normal 轮次根本不产 token 点，这里也不该凭空多出来。
        self.assertTrue(all(p["value"] is not None for p in batch["points"]))

    def test_a_non_normal_turn_still_pushes_request_volume_only(self):
        from dify_obs_exporter.otlp_push import MetricPusher, RecordingPushGateway

        rows = [_message(status="error")]
        push_gw = RecordingPushGateway()
        result = _puller(
            FakeGateway(rows={"messages": rows, "message_feedbacks": []}),
            pusher=MetricPusher(_cfg(), push_gw),
        ).pull_once()

        names = [p["name"] for p in push_gw.batches[0]["points"]]
        self.assertIn("dify.request.count", names)
        self.assertNotIn(CANONICAL_DURATION, names)
        self.assertNotIn(CANONICAL_TOKEN_USAGE, names)
        # 请求量 + 反馈族的 up/down/coverage（本轮 0 赞 0 踩是**真实测量值**，照推）。
        self.assertEqual(result.push["pushed"], 4)
        self.assertEqual(
            sorted(n for n in names if n.startswith("dify.")),
            [
                "dify.feedback.rating.coverage",
                "dify.feedback.rating.down.count",
                "dify.feedback.rating.up.count",
                "dify.request.count",
            ],
        )


class ToolNodePullTest(unittest.TestCase):
    """73 §130：`workflow_node_executions` 的 `node_type=tool` 行要进指标流。"""

    def _node_row(self, **over):
        row = {
            "workflow_run_id": "run-1",
            "node_id": "tool_node_1",
            "node_type": "tool",
            "predecessor_node_id": "llm_node_1",
            "created_at": T0 - timedelta(minutes=2),
            "elapsed_time": 0.4,
            "error": None,
        }
        row.update(over)
        return row

    def _gateway(self, node_rows, *, with_optional=True):
        tables = _full_actual_with_optional()
        if with_optional:
            tables["workflow_node_executions"] |= {"elapsed_time", "error"}
        return FakeGateway(
            tables=tables,
            rows={
                "messages": [],
                "message_feedbacks": [],
                "workflow_node_executions": node_rows,
            },
        )

    def test_tool_rows_become_tool_points(self):
        result = _puller(self._gateway([self._node_row()])).pull_once()
        names = [m["name"] for m in result.metrics]
        self.assertIn("gen_ai.tool.call.count", names)
        self.assertIn("gen_ai.tool.duration", names)
        duration = next(m for m in result.metrics if m["name"] == "gen_ai.tool.duration")
        self.assertEqual(duration["value"], 0.4)
        self.assertEqual(duration["unit"], "s")

    def test_missing_tool_duration_skip_keeps_source_name_through_puller(self):
        result = _puller(self._gateway([self._node_row(elapsed_time=0)])).pull_once()
        self.assertNotIn("gen_ai.tool.duration", [m["name"] for m in result.metrics])
        self.assertEqual(len(result.skipped), 1)
        skipped = result.skipped[0]
        self.assertEqual(set(skipped), {"metric", "status", "reason"})
        self.assertEqual(skipped["metric"], "gen_ai.tool.duration")
        self.assertEqual(skipped["status"], "NOT_IMPLEMENTED")
        self.assertIn("no approved metric_id", skipped["reason"])

    def test_non_tool_rows_are_not_tool_metrics(self):
        result = _puller(self._gateway([self._node_row(node_type="llm")])).pull_once()
        self.assertFalse([m for m in result.metrics if m["name"].startswith("gen_ai.tool")])

    def test_without_the_optional_columns_only_the_count_survives(self):
        """elapsed_time / error 不在实例上时不拒启，只是没有耗时与错误点位。"""
        result = _puller(
            self._gateway([self._node_row()], with_optional=False)
        ).pull_once()
        names = [m["name"] for m in result.metrics]
        self.assertIn("gen_ai.tool.call.count", names)
        self.assertNotIn("gen_ai.tool.duration", names)
        self.assertNotIn("gen_ai.tool.error.count", names)

    def test_tool_points_go_out_through_the_pusher_too(self):
        from dify_obs_exporter.otlp_push import MetricPusher, RecordingPushGateway

        push_gw = RecordingPushGateway()
        _puller(
            self._gateway([self._node_row()]), pusher=MetricPusher(_cfg(), push_gw)
        ).pull_once()
        names = [p["name"] for p in push_gw.batches[0]["points"]]
        self.assertIn("gen_ai.tool.call.count", names)


if __name__ == "__main__":
    unittest.main()
