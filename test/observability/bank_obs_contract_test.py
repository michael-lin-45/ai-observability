"""Contract checks for the in-repo bank_obs extension. Does not modify jiuwenswarm."""

from __future__ import annotations

import os
import re
import sys
import json
import tempfile
import threading
import unittest
from unittest.mock import patch
from dataclasses import replace
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from types import SimpleNamespace

ROOT = Path(__file__).resolve().parent
REPO_ROOT = ROOT.parents[1]
ADAPTER_ROOT = REPO_ROOT / "adapters" / "openjiuwen-python"
sys.path.insert(0, str(ADAPTER_ROOT))

from bank_obs.config import load_config  # noqa: E402
from bank_obs.preflight import assess  # noqa: E402
from bank_obs.session_sink import EVENT_FIELDS, SessionSink, build_event  # noqa: E402


class _Session:
    def get_session_id(self) -> str:
        return "sess-1"


class _Ctx:
    def __init__(self) -> None:
        self.session = _Session()
        self.safe_projection = {"intent": "balance_query", "channel": "app"}


class BankObsContractTest(unittest.TestCase):
    def test_source_projection_masks_chinese_adjacent_secret_without_copying_transport_credentials(self) -> None:
        ctx = SimpleNamespace(session=_Session(), inputs={
            "headers": {"Authorization": "Bearer fixture-transport-secret"},
            "path": "/fixture?key=sk-transportNOTREAL", "query_params": {"api_key": "sk-queryNOTREAL"},
            "safe_projection": {"input_summary": "密钥sk-chineseFixtureNOTREAL 手机13800138000",
                                "output_summary": "保留普通正文", "channel": "local46"}})
        body = build_event(load_config(), "TURN_COMPLETED", ctx, "safe-turn", None, 1)
        self.assertEqual(body['safe_projection']['input_summary'], "密钥[REDACTED_KEY] 手机138****8000")
        self.assertEqual(body['safe_projection']['output_summary'], "保留普通正文")
        self.assertEqual(body['turn_id'], 'safe-turn')
        self.assertNotIn('fixture-transport-secret', json.dumps(body))
        self.assertNotIn('sk-transportNOTREAL', json.dumps(body))
        self.assertNotIn('sk-queryNOTREAL', json.dumps(body))

    def test_default_off_preflight_names_the_switch_and_does_not_blame_the_platform(self) -> None:
        os.environ.pop("OTEL_ENABLED", None)
        report = assess()
        self.assertTrue(report["blocked"])
        self.assertEqual(report["switch"], "OTEL_ENABLED")
        self.assertEqual(report["reason"], "TELEMETRY_SWITCH_OFF")
        self.assertIn("OTEL_ENABLED", report["message"])
        self.assertFalse(report["platform_has_no_data"])
        self.assertNotEqual(report["reason"], "PLATFORM_NO_DATA")

    def test_context_events_keep_version_and_causal_reference(self) -> None:
        ctx = SimpleNamespace(
            session=_Session(),
            safe_projection={
                "context_version": "v2",
                "caused_by_event_id": "evt-commit",
                "epoch": 2,
                "openjiuwen.trajectory.payload": "must-not-enter-the-fact",
            },
        )
        body = build_event(load_config(), "CONTEXT_COMPACTED", ctx, "turn-2", None, 3)
        self.assertEqual(body["event_type"], "CONTEXT_COMPACTED")
        self.assertEqual(body["safe_projection"]["context_version"], "v2")
        self.assertEqual(body["safe_projection"]["caused_by_event_id"], "evt-commit")
        self.assertEqual(body["safe_projection"]["epoch"], 2)
        self.assertNotIn("openjiuwen.trajectory.payload", body["safe_projection"])

    def test_otel_stays_off_until_the_case_enables_it(self) -> None:
        os.environ.pop("OTEL_ENABLED", None)
        os.environ.pop("OTEL_REDACT_PROMPTS", None)
        os.environ.pop("OTEL_REDACT_COMPLETIONS", None)
        cfg = load_config()
        self.assertFalse(cfg.otel_enabled)
        self.assertFalse(cfg.redact_prompts)
        self.assertFalse(cfg.redact_completions)
        self.assertEqual(cfg.sample_rate, 1.0)
        self.assertFalse(cfg.telemetry_ready)

        os.environ["OTEL_ENABLED"] = "true"
        os.environ["OTEL_EXPORTER_TYPE"] = "otlp"
        os.environ["OTEL_SAMPLE_RATE"] = "1.0"
        os.environ["OTEL_REDACT_PROMPTS"] = "false"
        os.environ["OTEL_REDACT_COMPLETIONS"] = "false"
        try:
            ready = load_config()
            self.assertTrue(ready.telemetry_ready)
        finally:
            os.environ.pop("OTEL_ENABLED", None)
            os.environ.pop("OTEL_EXPORTER_TYPE", None)

    def test_session_event_has_the_fifteen_fields(self) -> None:
        cfg = load_config()
        body = build_event(cfg, "TURN_STARTED", _Ctx(), "turn-1", None, 1)
        self.assertEqual(list(body.keys()), list(EVENT_FIELDS))
        self.assertEqual(len(EVENT_FIELDS), 15)
        self.assertEqual(body["schema_version"], "1.0")
        self.assertEqual(body["event_type"], "TURN_STARTED")
        self.assertEqual(body["producer"], "jiuwenswarm-mobile-bank-agent")
        self.assertEqual(body["safe_projection"]["intent"], "balance_query")

    def test_safe_projection_can_come_from_explicit_invoke_input(self) -> None:
        ctx = SimpleNamespace(
            session=_Session(),
            inputs={
                "conversation_id": "sess-1",
                "safe_projection": {
                    "input_summary": "Check checking account balance.",
                    "intent": "BALANCE_CHECK",
                    "channel": "e2e",
                    "authorization": "must-not-be-projected",
                },
            },
        )

        body = build_event(load_config(), "TURN_STARTED", ctx, "turn-1", None, 1)

        self.assertEqual(
            body["safe_projection"],
            {
                "input_summary": "Check checking account balance.",
                "intent": "BALANCE_CHECK",
                "channel": "e2e",
            },
        )

    def test_safe_projection_can_come_from_jiuwen_run_context_extra(self) -> None:
        ctx = SimpleNamespace(
            session=_Session(),
            inputs=SimpleNamespace(
                run_context=SimpleNamespace(
                    extra={
                        "bank_obs.safe_projection": {
                            "input_summary": "Safe run-context summary.",
                            "intent": "BALANCE_CHECK",
                        }
                    }
                )
            ),
        )

        body = build_event(load_config(), "TURN_STARTED", ctx, "turn-1", None, 1)

        self.assertEqual(
            body["safe_projection"],
            {
                "input_summary": "Safe run-context summary.",
                "intent": "BALANCE_CHECK",
            },
        )

    def test_invoke_conversation_id_is_used_when_sdk_session_is_absent(self) -> None:
        ctx = SimpleNamespace(
            session=None,
            inputs=SimpleNamespace(conversation_id="invoke-session-1"),
        )
        body = build_event(load_config(), "TURN_STARTED", ctx, "turn-1", None, 1)
        self.assertEqual(body["session_id"], "invoke-session-1")

    def test_turn_id_is_kept_in_callback_extra_for_later_lifecycle_hook(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            sink = SessionSink(
                load_config(),
                outbox_path=str(Path(temp_dir) / "turn-context.db"),
                start_worker=False,
            )
            try:
                ctx = SimpleNamespace(extra={})
                turn_id = sink.begin_turn(ctx)
                self.assertEqual(sink.current_turn(ctx), turn_id)
            finally:
                sink.close()

    def test_unknown_lifecycle_event_is_not_inferred_as_turn_success(self) -> None:
        with self.assertRaisesRegex(ValueError, "unsupported lifecycle event"):
            build_event(load_config(), "SSE_CONNECTION_CLOSED", _Ctx(), "turn-1", None, 1)

    def test_rail_file_satisfies_import_extension_checks(self) -> None:
        text = (ADAPTER_ROOT / "bank_obs" / "rail.py").read_text(encoding="utf-8")
        compile(text, "rail.py", "exec")
        self.assertIn("DeepAgentRail", text)
        self.assertRegex(text, r"class\s+(\w+Rail)\s*\(\s*(DeepAgentRail|AgentRail)\s*\)")
        match = re.search(r"priority\s*:\s*int\s*=\s*(\d+)", text)
        self.assertIsNotNone(match)
        self.assertEqual(match.group(1), "30")
        self.assertNotIn("SwarmFlow", text)

        jiuwen = Path(r"D:\GitHub\jiuwenswarm")
        if not (jiuwen / "jiuwenswarm").is_dir():
            return
        sys.path.insert(0, str(jiuwen))
        try:
            from jiuwenswarm.agents.harness.common.plugins.rail_manager import RailManager
        except ModuleNotFoundError:
            return
        RailManager._validate_rail_file(text, "bank_obs")
        self.assertEqual(RailManager._extract_class_name(text, "bank_obs"), "BankGovernedRail")
        self.assertEqual(RailManager._extract_priority(text), 30)

    def test_transient_delivery_survives_restart_and_retries_same_idempotent_event(self) -> None:
        received = []

        class Handler(BaseHTTPRequestHandler):
            def do_POST(self) -> None:
                length = int(self.headers.get("Content-Length", "0"))
                body = json.loads(self.rfile.read(length))
                received.append((body, self.headers.get("Idempotency-Key")))
                if len(received) == 1:
                    status = 503
                    payload = {"code": "TEMPORARY_UNAVAILABLE", "data": {}}
                else:
                    status = 202
                    payload = {
                        "code": "SESSION_EVENT_ACCEPTED",
                        "data": {"event_id": body["event_id"], "ingest_status": "ACCEPTED"},
                    }
                encoded = json.dumps(payload).encode("utf-8")
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(encoded)))
                self.end_headers()
                self.wfile.write(encoded)

            def log_message(self, _format: str, *_args) -> None:
                return

        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        server_thread = threading.Thread(target=server.serve_forever, daemon=True)
        server_thread.start()
        try:
            with tempfile.TemporaryDirectory() as temp_dir:
                cfg = replace(
                    load_config(),
                    ingest_url=f"http://127.0.0.1:{server.server_port}",
                    producer="test-producer",
                )
                outbox_path = str(Path(temp_dir) / "facts.db")
                first_process = SessionSink(cfg, outbox_path=outbox_path, start_worker=False)
                event = first_process.emit("TURN_STARTED", _Ctx(), "turn-1", None)
                failed = first_process._db.execute(
                    "SELECT status, attempt, body FROM outbox WHERE event_id = ?",
                    (event["event_id"],),
                ).fetchone()
                self.assertEqual((failed[0], failed[1]), ("PENDING", 1))
                first_process.close()

                restarted = SessionSink(cfg, outbox_path=outbox_path, start_worker=False)
                self.assertEqual(restarted.retry_pending(force=True), 1)
                delivered = restarted._db.execute(
                    "SELECT status, attempt, body FROM outbox WHERE event_id = ?",
                    (event["event_id"],),
                ).fetchone()
                self.assertEqual((delivered[0], delivered[1]), ("SENT", 2))
                self.assertEqual(json.loads(failed[2]), event)
                self.assertEqual(json.loads(delivered[2]), event)
                self.assertEqual(len(received), 2)
                self.assertEqual(received[0][0], received[1][0])
                self.assertEqual(received[0][1], f"test-producer:{event['event_id']}")
                self.assertEqual(received[1][1], received[0][1])
                restarted.close()
        finally:
            server.shutdown()
            server.server_close()
            server_thread.join(timeout=2)

    def test_rail_outbox_path_is_configurable_for_isolated_runtime_state(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            outbox_path = str(Path(temp_dir) / "rail-outbox.db")
            os.environ["BANK_OBS_OUTBOX_PATH"] = outbox_path
            try:
                cfg = load_config()
                self.assertEqual(cfg.outbox_path, outbox_path)
                sink = SessionSink(cfg, outbox_path=cfg.outbox_path, start_worker=False)
                try:
                    actual_path = sink._db.execute("PRAGMA database_list").fetchone()[2]
                    self.assertEqual(actual_path, outbox_path)
                finally:
                    sink.close()
                rail_text = (ADAPTER_ROOT / "bank_obs" / "rail.py").read_text(encoding="utf-8")
                self.assertIn("outbox_path=self._cfg.outbox_path", rail_text)
            finally:
                os.environ.pop("BANK_OBS_OUTBOX_PATH", None)

    def test_import_extension_records_version_outside_the_swarm_tree(self) -> None:
        jiuwen = Path(r"D:\GitHub\jiuwenswarm")
        if not (jiuwen / "jiuwenswarm").is_dir():
            self.fail("jiuwenswarm checkout is required for OJ-PY-03")
        sys.path.insert(0, str(jiuwen))
        from jiuwenswarm.agents.harness.common.plugins.rail_manager import RailManager
        manifest = {}
        for line in (ADAPTER_ROOT / "bank_obs" / "extension.yaml").read_text(encoding="utf-8").splitlines():
            if ":" in line and not line.startswith(" "):
                key, value = line.split(":", 1)
                manifest[key.strip()] = value.strip()
        self.assertEqual(manifest["version"], "0.1.0")
        with tempfile.TemporaryDirectory() as temp_dir:
            with patch(
                "jiuwenswarm.agents.harness.common.plugins.rail_manager.get_agent_workspace_dir",
                return_value=Path(temp_dir),
            ):
                loaded = RailManager().import_extension(str(ADAPTER_ROOT / "bank_obs"))
            self.assertEqual(loaded["name"], "bank_obs")
            self.assertEqual(loaded["class_name"], "BankGovernedRail")
            copied = Path(temp_dir) / "extensions" / "bank_obs" / "rail.py"
            self.assertTrue(copied.is_file())
            self.assertFalse(str(copied).startswith(str(jiuwen)))
            self.assertEqual(manifest["name"], "bank_obs")


if __name__ == "__main__":
    unittest.main()
