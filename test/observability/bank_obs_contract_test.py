"""Contract checks for the in-repo bank_obs extension. Does not modify jiuwenswarm."""

from __future__ import annotations

import os
import re
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent
REPO_ROOT = ROOT.parents[1]
ADAPTER_ROOT = REPO_ROOT / "adapters" / "openjiuwen-python"
sys.path.insert(0, str(ADAPTER_ROOT))

from bank_obs.config import load_config  # noqa: E402
from bank_obs.session_sink import EVENT_FIELDS, build_event  # noqa: E402


class _Session:
    def get_session_id(self) -> str:
        return "sess-1"


class _Ctx:
    def __init__(self) -> None:
        self.session = _Session()
        self.safe_projection = {"intent": "balance_query", "channel": "app"}


class BankObsContractTest(unittest.TestCase):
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


if __name__ == "__main__":
    unittest.main()
