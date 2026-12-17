"""Offline contracts for the LangChain adapter. Live model and LangGraph Server stay out."""

from __future__ import annotations

import ast
import importlib.util
import os
import sys
import time
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPO = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(REPO / "demo" / "credit-mall-langchain"))

from bank_obs_lc.availability import present
from bank_obs_lc.business_events import EVENTS, bind, forbidden
from bank_obs_lc.callbacks import BankCallbackHandler
from bank_obs_lc.config import load_config, unmet_requirements, validate_manifest
from bank_obs_lc.hitl import HitlJoin
from bank_obs_lc.logs import build_log, derived_exception, mask_text
from bank_obs_lc.metrics import Recorder
from bank_obs_lc.node_map import hierarchy, node_view_status, parse_python_repr, path_kind
from bank_obs_lc.session_sink import EVENT_FIELDS, SessionSink, session_id_from, user_token
from bank_obs_lc.topology import (
    ConditionalEdgeUndeclared,
    TopologyModeBlocked,
    TopologyReporter,
    classify_edges,
)


def _load(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class _Response:
    def __init__(self, usage):
        self.llm_output = {"usage_metadata": usage}


class _LegacyResponse:
    """ChatOpenAI 的真实形状：`llm_output` 只有 `token_usage`（OpenAI **原始**键名）。

    归一后的 `input_tokens`/`output_tokens` 落在 `message.usage_metadata`，**不在** `llm_output`，
    所以 `callbacks._usage()` 必然回退到 `token_usage`（见核查报告 §3①）。
    """

    def __init__(self, usage):
        self.llm_output = {
            "token_usage": usage,
            "model_provider": "openai",
            "model_name": "gpt-test",
        }


class _Port:
    def __init__(self) -> None:
        self.rows = []

    def upsert(self, system_key, graph_id, source, payload) -> None:
        self.rows.append((system_key, graph_id, source, payload))


class ContractTest(unittest.TestCase):
    def test_cfg01_disabled_is_noop_and_chain_still_runs(self):
        chain = _load("chain_app", REPO / "demo" / "credit-mall-langchain" / "chain_app.py")
        recorder = Recorder()
        handler = BankCallbackHandler(recorder, enabled=False)
        handler.on_llm_end(_Response({"input_tokens": 3, "output_tokens": 4}))
        cfg = load_config({
            "BANK_LC_ENABLED": "false",
            "BANK_LC_INGEST_URL": "http://127.0.0.1:9090",
            "BANK_LC_INGEST_TOKEN": "token",
        })
        sink = SessionSink(cfg)
        result = chain.run_chain("余额", {"session_id": "s1"})
        self.assertEqual(recorder.points, [])
        self.assertIsNone(sink.emit("TURN_COMPLETED", {"metadata": {"session_id": "s1"}}))
        self.assertIn("余额", result["answer"])

    def test_cfg05_legacy_key_and_cfg07_hide_inputs(self):
        self.assertIn("LANGSMITH_OTEL_ENABLED", validate_manifest({"LANGSMITH_OTEL_ENABLED": "true"}))
        self.assertIn("LANGSMITH_HIDE_INPUTS", validate_manifest({"LANGSMITH_HIDE_INPUTS": "true"}))

    def test_cfg09_lock_mismatch_fails(self):
        self.assertTrue(unmet_requirements({"langgraph": "0.9.0", "langsmith": "0.13.0", "langchain_core": "1.6.4"}))
        self.assertEqual(unmet_requirements({
            "langgraph": "1.2.9",
            "langsmith": "0.13.0",
            "langchain_core": "1.6.4",
        }), [])

    def test_cfg10_missing_token_warns_and_skips_sink(self):
        cfg = load_config({"BANK_LC_ENABLED": "true", "BANK_LC_INGEST_URL": "http://127.0.0.1:9090"})
        self.assertTrue(any("INGEST_TOKEN" in item for item in cfg.warnings))
        sink = SessionSink(cfg)
        self.assertIsNone(sink.emit("TURN_COMPLETED", {"metadata": {"session_id": "s1"}}))

    def test_sampling_defaults_to_one(self):
        cfg = load_config({})
        self.assertEqual(cfg.sampling_rate, 1.0)
        self.assertEqual(cfg.service_name, "credit-mall-lc-agent")

    def test_met01_operation_count_matches_llm_ends(self):
        recorder = Recorder()
        handler = BankCallbackHandler(recorder)
        handler.on_llm_end(_Response(None))
        handler.on_llm_end(_Response(None))
        self.assertEqual(recorder.count("gen_ai.client.operation.count"), 2)

    def test_met03_error_still_records_duration(self):
        recorder = Recorder()
        handler = BankCallbackHandler(recorder)
        handler.on_llm_error(TimeoutError("slow"), duration_seconds=1.2, model="fake")
        operation = next(point for point in recorder.points if point["name"] == "gen_ai.client.operation.count")
        duration = next(point for point in recorder.points if point["name"] == "gen_ai.client.operation.duration")
        self.assertEqual(operation["attributes"]["error.type"], "TimeoutError")
        self.assertEqual(duration["value"], 1.2)
        self.assertEqual(duration["unit"], "s")

    def test_met06_fake_usage_skips_instead_of_zero(self):
        recorder = Recorder()
        BankCallbackHandler(recorder).on_llm_end(_Response(None))
        self.assertEqual(recorder.token_points(), [])
        self.assertEqual(recorder.skipped, [{"reason": "usage_missing"}])

    def test_neg07_explicit_zero_is_a_point(self):
        recorder = Recorder()
        BankCallbackHandler(recorder).on_llm_end(_Response({"input_tokens": 0, "output_tokens": 0}))
        self.assertEqual([point["value"] for point in recorder.token_points()], [0, 0])

    def test_neg08_openai_legacy_token_keys_are_not_missing(self):
        """F-1 否定面：**有** usage、但用 OpenAI 原始键名 ⇒ 必须产点，不得记 `usage_missing`。

        回归 `docs/reviews/observability/LangChain侧0值哨兵同类核查-1005.md` §3①：
        旧 `record_usage` 只认 `input_tokens`/`output_tokens`，而 ChatOpenAI 给的是
        `prompt_tokens`/`completion_tokens` ⇒ 数据明明在，却被误报成缺 usage。
        """
        # ① 直接喂录音器（旧式键名）
        recorder = Recorder()
        recorder.record_usage({"prompt_tokens": 5, "completion_tokens": 7})
        self.assertEqual(
            [(point["attributes"]["gen_ai.token.type"], point["value"])
             for point in recorder.token_points()],
            [("input", 5), ("output", 7)],
        )
        self.assertEqual(recorder.skipped, [])
        # ② 走 ChatOpenAI 的真实形状（llm_output 只有 token_usage，无 usage_metadata）
        recorder2 = Recorder()
        BankCallbackHandler(recorder2).on_llm_end(
            _LegacyResponse({"prompt_tokens": 11, "completion_tokens": 13}))
        self.assertEqual([point["value"] for point in recorder2.token_points()], [11, 13])
        self.assertEqual(recorder2.skipped, [])

    def test_met12_missing_price_is_waiting_external(self):
        recorder = Recorder()
        recorder.record_cost("fake-model", {})
        self.assertEqual(recorder.skipped[0]["status"], "WAITING_EXTERNAL")
        self.assertFalse(any(point["name"] == "gen_ai.client.cost" for point in recorder.points))

    def test_met15_duration_stays_in_seconds(self):
        recorder = Recorder()
        recorder.record_duration_seconds(1.2)
        point = recorder.points[0]
        self.assertEqual(point["unit"], "s")
        self.assertEqual(point["value"], 1.2)
        self.assertEqual(point["value"] * 1000, 1200)

    # ── 耗时产出通道（设计 58 §A1；核查报告 §5-C）────────────────────────
    # 上游 langchain-core 1.6.4 **不传** `duration_seconds`（全包命中 0 次），
    # 因此此前模型/工具耗时只在显式传值时产点。以下锁定源端计时通道；
    # 工具耗时无已批准目录映射，不能借用A1工具终态计数AGT-020。

    def test_met16_chat_model_start_to_end_yields_duration(self):
        """`on_chat_model_start` → `on_llm_end` 必须自算出 RUN-005 的产出点。"""
        recorder = Recorder()
        handler = BankCallbackHandler(recorder)
        handler.on_chat_model_start({"kwargs": {"model_name": "gpt-test"}}, [], run_id="r1")
        time.sleep(0.02)
        handler.on_llm_end(_Response(None), run_id="r1")
        durations = [p for p in recorder.points
                     if p["name"] == "gen_ai.client.operation.duration"]
        self.assertEqual(len(durations), 1)
        self.assertEqual(durations[0]["unit"], "s")
        self.assertGreater(durations[0]["value"], 0)
        self.assertEqual(durations[0]["attributes"]["model"], "gpt-test")

    def test_met17_error_path_yields_duration_without_explicit_kwarg(self):
        """异常收口同样要出耗时（此前只有显式关键字这一条死路）。"""
        recorder = Recorder()
        handler = BankCallbackHandler(recorder)
        handler.on_llm_start({"kwargs": {"model": "gpt-plain"}}, ["hi"], run_id="r2")
        time.sleep(0.02)
        handler.on_llm_error(TimeoutError("slow"), run_id="r2")
        durations = [p for p in recorder.points
                     if p["name"] == "gen_ai.client.operation.duration"]
        self.assertEqual(len(durations), 1)
        self.assertGreater(durations[0]["value"], 0)
        self.assertEqual(durations[0]["attributes"]["model"], "gpt-plain")
        operation = next(p for p in recorder.points
                         if p["name"] == "gen_ai.client.operation.count")
        self.assertEqual(operation["attributes"]["error.type"], "TimeoutError")

    def test_met19_explicit_duration_kwarg_still_wins(self):
        """向后兼容：显式 `duration_seconds=` 优先于自算值（test_met03 的同族保护）。"""
        recorder = Recorder()
        handler = BankCallbackHandler(recorder)
        handler.on_chat_model_start({"kwargs": {"model_name": "gpt-test"}}, [], run_id="r3")
        handler.on_llm_end(_Response(None), run_id="r3", duration_seconds=0.5)
        durations = [p for p in recorder.points
                     if p["name"] == "gen_ai.client.operation.duration"]
        self.assertEqual(len(durations), 1)
        self.assertEqual(durations[0]["value"], 0.5)

    def test_met20_tool_start_to_end_records_named_duration(self):
        """设计 58 §A1：工具族走 `on_tool_start`/`on_tool_end`，名字取自 serialized。"""
        recorder = Recorder()
        handler = BankCallbackHandler(recorder)
        handler.on_tool_start({"name": "points_lookup"}, "query", run_id="t1")
        time.sleep(0.02)
        handler.on_tool_end("ok", run_id="t1")
        aggregate = next(p for p in recorder.points if p["name"] == "gen_ai.tool.call.count")
        duration = next(p for p in recorder.points if p["name"] == "gen_ai.tool.duration")
        self.assertEqual(aggregate["attributes"]["gen_ai.tool.name"], "points_lookup")
        self.assertEqual(duration["attributes"]["gen_ai.tool.name"], "points_lookup")
        self.assertGreater(duration["value"], 0)

    def test_tool_instruments_stay_unmapped_while_real_catalog_has_a1_count(self):
        recorder = Recorder()
        handler = BankCallbackHandler(recorder)
        handler.on_tool_start({"name": "owned-tool"}, "query", run_id="unmapped-tool")
        handler.on_tool_error(ValueError("owned failure"), run_id="unmapped-tool", duration_seconds=0.25)
        self.assertEqual({point["name"] for point in recorder.points}, {
            "gen_ai.tool.call.count", "gen_ai.tool.duration", "gen_ai.tool.error.count",
        })
        for point in recorder.points:
            self.assertNotIn("metric_id", point)
            self.assertNotIn("ai.metric.id", point["attributes"])
            self.assertNotEqual(point["name"], "bank.jiuwen.tool.execution.count")
        profile = (REPO / "observability/backend/src/main/resources/semantic-mapping/langchain-v1.yaml").read_text(encoding="utf-8")
        active = "\n".join(line for line in profile.splitlines() if not line.lstrip().startswith("#"))
        self.assertNotIn("AGT-020", active)
        self.assertNotIn("source_name: tool.", active)
        catalog = Path(os.environ.get("OBS_METRIC_CATALOG_PATH")
                       or REPO / "observability/backend/src/main/resources/observability/metric-catalog-v1.yaml").read_text(encoding="utf-8")
        section = catalog.split('  - id: "AGT-020"\n', 1)[1].split("\n  - id:", 1)[0]
        for field in ('canonical_name: "ai.agent.tool.execution.count"', 'semantic_type: "COUNT"',
                      'instrument: "COUNTER"', 'unit: "{call}"', 'status: "WAITING_SOURCE"',
                      'allowed_tags: ["tool_name"]'):
            self.assertIn(field, section)

    def test_neg09_no_start_means_no_duration_point(self):
        """否定面：没有配对的 start，就**不得**产出耗时（不编造、不用 0 顶替）。"""
        recorder = Recorder()
        handler = BankCallbackHandler(recorder)
        handler.on_llm_end(_Response({"input_tokens": 1, "output_tokens": 2}))
        handler.on_llm_end(_Response(None), run_id="never-started")
        self.assertFalse([p for p in recorder.points
                          if p["name"] == "gen_ai.client.operation.duration"])
        handler.on_tool_end("ok", run_id="never-started-tool")
        self.assertFalse([p for p in recorder.points if p["name"] == "gen_ai.tool.duration"])

    def test_neg10_disabled_handler_tracks_nothing(self):
        """关闭态不得留下任何关联状态（与 test_cfg01 的 no-op 纪律同款）。"""
        recorder = Recorder()
        handler = BankCallbackHandler(recorder, enabled=False)
        handler.on_chat_model_start({"kwargs": {"model_name": "gpt-test"}}, [], run_id="r9")
        handler.on_llm_end(_Response(None), run_id="r9")
        self.assertEqual(recorder.points, [])
        self.assertEqual(handler._llm_starts, {})

    def test_met09_points_events_are_unmapped(self):
        self.assertEqual(len(EVENTS), 8)
        for name in EVENTS:
            bound = bind(name)
            self.assertIsNone(bound["metric_id"])
            self.assertEqual(bound["ledger"], "UNMAPPED")
            self.assertFalse(forbidden(bound["metric_id"]))
        self.assertTrue(forbidden("BUS-012"))
        self.assertTrue(forbidden("USG-001"))
        self.assertTrue(forbidden("QLT-001"))

    def test_unavailable_metrics_do_not_display_zero(self):
        for metric_id in ("RUN-004", "AGT-016", "AGT-017", "AGT-018"):
            shown = present(metric_id, 0)
            self.assertEqual(shown["status"], "NOT_IMPLEMENTED")
            self.assertIsNone(shown["value"])
            self.assertEqual(shown["display"], "-")

    def test_map03_map04_map05_python_repr(self):
        triggers = parse_python_repr("('branch:to:node_b',)")
        self.assertEqual(triggers["values"], ["branch:to:node_b"])
        self.assertFalse(triggers["fallback"])
        path = parse_python_repr("('__pregel_pull__','node_a')")
        self.assertEqual(path["values"], ["__pregel_pull__", "node_a"])
        self.assertEqual(path_kind(path["values"]), "PULL")
        broken = parse_python_repr("(branch:to:node_b,)")
        self.assertTrue(broken["fallback"])
        self.assertEqual(broken["reason"], "VALUE_FORMAT_FALLBACK")
        source = (ROOT / "bank_obs_lc" / "node_map.py").read_text(encoding="utf-8")
        self.assertNotIn("json.loads", source)
        self.assertNotIn("eval(", source)

    def test_map08_chain_has_no_node_view(self):
        self.assertEqual(node_view_status({}), "NOT_IMPLEMENTED")
        self.assertEqual(node_view_status({"langgraph_node": "balance"}), "AVAILABLE")
        self.assertEqual(hierarchy("parent|child:task"), ["parent", "child"])

    def test_session_id_ignores_langsmith_project(self):
        self.assertEqual(session_id_from({"metadata": {"session_id": "biz-1"}}, {"langsmith.trace.session_id": "project"}), "biz-1")
        self.assertIsNone(session_id_from({}, {"langsmith.trace.session_id": "project"}))
        cfg = load_config({"BANK_LC_INGEST_URL": "http://127.0.0.1:9090", "BANK_LC_INGEST_TOKEN": "token"})
        sink = SessionSink(cfg)
        body = sink.emit(
            "TURN_COMPLETED",
            {},
            trace_attributes={"langsmith.trace.session_id": "project"},
        )
        self.assertIsNone(body)
        self.assertEqual(sink.events, [])
        self.assertTrue(any("session_id" in warning for warning in sink.warnings))

    def test_oversized_projection_is_dead(self):
        cfg = load_config({"BANK_LC_INGEST_URL": "http://127.0.0.1:9090", "BANK_LC_INGEST_TOKEN": "token"})
        sink = SessionSink(cfg)
        body = sink.emit(
            "TURN_COMPLETED",
            {"metadata": {"session_id": "s1"}},
            safe_projection={"input_summary": "x" * 5000},
        )
        self.assertIsNone(body)
        self.assertEqual(sink.events, [])
        self.assertEqual(len(sink.dead), 1)

    def test_ses05_fifteen_fields_and_stable_user_hash(self):
        cfg = load_config({
            "BANK_LC_INGEST_URL": "http://127.0.0.1:9090",
            "BANK_LC_INGEST_TOKEN": "token",
        })
        sink = SessionSink(cfg)
        config = {"metadata": {"session_id": "s1", "user_id": "u-1"}}
        first = sink.emit(
            "TURN_COMPLETED",
            config,
            turn_id="t1",
            sequence=1,
            trace_id="abc",
            safe_projection={"intent": "redeem", "input_summary": "手机 13812345678"},
        )
        self.assertEqual(tuple(first.keys()), EVENT_FIELDS)
        self.assertEqual(len(EVENT_FIELDS), 15)
        self.assertNotIn("13812345678", str(first["safe_projection"]))
        self.assertEqual(first["safe_projection"]["user_id_token"], user_token("u-1"))
        self.assertNotEqual(first["safe_projection"]["user_id_token"], "u-1")
        again = sink.emit("TURN_COMPLETED", config, event_id=first["event_id"])
        self.assertEqual(len(sink.events), 1)
        self.assertEqual(again["event_id"], first["event_id"])

    def test_two_sessions_stay_apart(self):
        cfg = load_config({"BANK_LC_INGEST_URL": "http://127.0.0.1:9090", "BANK_LC_INGEST_TOKEN": "token"})
        sink = SessionSink(cfg)
        for session_id in ("s1", "s2"):
            for turn in (1, 2, 3):
                sink.emit("TURN_COMPLETED", {"metadata": {"session_id": session_id}}, turn_id=f"t{turn}", sequence=turn)
        self.assertEqual(len({event["session_id"] for event in sink.events}), 2)
        self.assertEqual(len(sink.events), 6)

    def test_hitl_resume_pointer_and_dedupe(self):
        join = HitlJoin()
        join.on_interrupt(thread_id="th", checkpoint_ns="", graph_run_id="run-a", task_id="task-1")
        previous = join.on_resume(thread_id="th", checkpoint_ns="", graph_run_id="run-b", task_id="task-1")
        self.assertEqual(previous, "run-a")
        self.assertFalse(join.duplicate("run-b", "task-1"))
        self.assertTrue(join.duplicate("run-a", "task-1"))
        join.clear()
        self.assertIsNone(join.on_resume(thread_id="th", checkpoint_ns="", graph_run_id="run-c", task_id="task-1"))
        self.assertTrue(join.warnings)

    def test_topology_path_map_classify_and_server_block(self):
        graph = _load("graph_app", REPO / "demo" / "credit-mall-langchain" / "graph_app.py")
        source = (REPO / "demo" / "credit-mall-langchain" / "graph_app.py").read_text(encoding="utf-8")
        tree = ast.parse(source)
        conditional = 0
        for node in ast.walk(tree):
            if isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute) and node.func.attr == "add_conditional_edges":
                conditional += 1
                self.assertTrue(any(kw.arg == "path_map" for kw in node.keywords))
        self.assertGreaterEqual(conditional, 2)
        self.assertIn("Send(", source)
        self.assertIn("interrupt(", source)
        self.assertIn("build_benefit_subgraph", source)
        chain_source = (REPO / "demo" / "credit-mall-langchain" / "chain_app.py").read_text(encoding="utf-8")
        self.assertNotIn("StateGraph", chain_source)
        self.assertNotIn("add_conditional_edges", chain_source)
        port = _Port()
        reporter = TopologyReporter(port)
        reporter.report(graph.TOPOLOGY, "credit-mall-lc", "credit-mall")
        again = reporter.report(graph.TOPOLOGY, "credit-mall-lc", "credit-mall")
        self.assertEqual(len(port.rows), 1)
        self.assertTrue(again["skipped"])
        self.assertEqual(port.rows[0][2], "static_api")
        broken = {"edges": [{"source": "gate", "target": "redeem", "conditional": True}]}
        with self.assertRaises(ConditionalEdgeUndeclared):
            reporter.report(broken, "credit-mall-lc", "credit-mall")
        with self.assertRaises(TopologyModeBlocked):
            reporter.report(graph.TOPOLOGY, "credit-mall-lc", "credit-mall", mode="server_api")
        rows = classify_edges(
            [{"source": "gate", "target": "redeem", "conditional": True}, {"source": "gate", "target": "recommend", "conditional": True}],
            [{"source": "gate", "target": "redeem"}],
        )
        styles = {(row["target"], row["style"], row["label"]) for row in rows}
        self.assertIn(("redeem", "solid", None), styles)
        self.assertIn(("recommend", "faint", "未走"), styles)
        push = classify_edges([], [{"source": "redeem", "target": "compare"}])
        self.assertEqual(push[0]["label"], "PUSH")
        pull = classify_edges([], [{"source": None, "target": "balance"}])
        self.assertEqual(pull[0]["label"], "来源未采集")

    def test_log_channel_masks_and_keeps_order_number(self):
        record = build_log("trace-1", "span-1", "联系 13812345678 卡 6222021234567890 单 2026092200123456789 姓名张三 sk-testkey12345678")
        self.assertEqual(record["trace_id"], "trace-1")
        self.assertNotIn("13812345678", record["body"])
        self.assertIn("138****5678", record["body"])
        self.assertNotIn("6222021234567890", record["body"])
        self.assertIn("2026092200123456789", record["body"])
        self.assertIn("张三", record["body"])
        self.assertIn("[REDACTED_KEY]", record["body"])
        self.assertFalse(record["derived"])
        derived = derived_exception("trace-1", "TimeoutError")
        self.assertTrue(derived["derived"])
        self.assertEqual(derived["status"], "WAITING_SOURCE")
        unknown = build_log("t", "s", "hello", "VERBOSE")
        self.assertTrue(unknown["severity_unmapped"])
        self.assertEqual(unknown["body"], "hello")
        masked_id = mask_text("110101199001011234")
        self.assertNotIn("110101199001011234", masked_id)
        self.assertTrue(masked_id.startswith("110"))


if __name__ == "__main__":
    unittest.main()
