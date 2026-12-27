import asyncio
import sys
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from bank_obs.rail import BankGovernedRail
from bank_obs.session_sink import SessionSink


class _Span:
    def __init__(self, trace_id=1):
        self.attributes = {}
        self._trace_id = trace_id

    def set_attribute(self, key, value):
        self.attributes[key] = value

    def get_span_context(self):
        return SimpleNamespace(trace_id=self._trace_id)


def test_failed_and_cancelled_turns_keep_distinct_events(tmp_path, monkeypatch):
    monkeypatch.setenv("BANK_OBS_OUTBOX_PATH", str(tmp_path / "outbox.db"))
    monkeypatch.setenv("OTEL_ENABLED", "false")
    rail = BankGovernedRail()
    failed = SimpleNamespace(session_id="s-fail", inputs={"query": "转账"}, exception=RuntimeError("down"))
    cancelled = SimpleNamespace(session_id="s-cancel", inputs={}, exception=None, status="CANCELLED")
    asyncio.run(rail.before_invoke(failed))
    asyncio.run(rail.after_invoke(failed))
    asyncio.run(rail.on_model_exception(failed))
    asyncio.run(rail.after_invoke(cancelled))
    rail._sink._stop.set()
    rail._sink._wake.set()
    if rail._sink._worker is not None:
        rail._sink._worker.join(timeout=2)
    stored = _events(rail)
    rail._sink.close()
    by_session = {}
    for item in stored:
        by_session.setdefault(item["session_id"], []).append(item["event_type"])
    assert by_session["s-fail"] == ["TURN_STARTED", "TURN_FAILED"]
    assert by_session["s-cancel"] == ["SESSION_CANCELLED"]


def test_root_boundary_does_not_invent_model_attributes(tmp_path, monkeypatch, legacy_telemetry):
    monkeypatch.setenv("BANK_OBS_OUTBOX_PATH", str(tmp_path / "outbox.db"))
    monkeypatch.setenv("OTEL_ENABLED", "false")
    monkeypatch.setenv("MODEL_NAME", "native-local-model")
    rail = BankGovernedRail()
    root = _Span()
    try:
        if legacy_telemetry is not None:
            llm = _Span()
            registry = SimpleNamespace(find_latest=lambda trace_id, name=None: llm if name == "llm.call" else None)
            runtime = SimpleNamespace(span_registry=registry)
            monkeypatch.setattr(legacy_telemetry, "get_telemetry_runtime", lambda: runtime)
        rail._stamp_semantics(root)
        assert root.attributes == {"gen_ai.operation.name": "invoke_agent"}
        if legacy_telemetry is not None:
            assert llm.attributes == {}
    finally:
        rail._sink.close()


def test_sample_zero_keeps_the_durable_event_and_skips_the_log(tmp_path, monkeypatch):
    calls = []
    monkeypatch.setenv("OTEL_ENABLED", "true")
    monkeypatch.setenv("OTEL_SAMPLE_RATE", "0")
    sink = SessionSink(_zero_config(tmp_path), outbox_path=str(tmp_path / "outbox.db"), start_worker=False)

    def explode(*_args, **_kwargs):
        calls.append("log")
        raise AssertionError("sampled-out telemetry must not emit")

    monkeypatch.setattr("opentelemetry._logs.get_logger", explode, raising=False)
    event = sink.emit("TURN_COMPLETED", SimpleNamespace(session_id="s-sample", inputs={}), "turn-1", None)
    sink.close()
    assert event["event_type"] == "TURN_COMPLETED"
    assert calls == []


def _zero_config(tmp_path):
    from bank_obs.config import BankObsConfig
    return BankObsConfig(
        otel_enabled=True, exporter_type="otlp", service_name="sample-zero",
        sample_rate=0.0, redact_prompts=False, redact_completions=False, log_messages=False,
        ingest_url="http://127.0.0.1:9", ingest_token="token", producer="sample-zero",
        outbox_path=str(tmp_path / "outbox.db"),
    )


def _events(rail):
    import json
    import sqlite3
    with sqlite3.connect(rail._cfg.outbox_path) as db:
        rows = db.execute("SELECT body FROM outbox ORDER BY session_id, seq").fetchall()
    return [json.loads(row[0]) for row in rows]
