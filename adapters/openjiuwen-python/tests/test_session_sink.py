from __future__ import annotations

import json
import sqlite3
import pytest
import sys
from types import SimpleNamespace
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from bank_obs.config import BankObsConfig
from bank_obs.session_sink import SessionSink


def test_real_persisted_boundary_emits_correlated_log_once_and_not_on_retry(tmp_path, monkeypatch):
    from opentelemetry import _logs
    from opentelemetry.sdk._logs import LoggerProvider
    from opentelemetry.sdk._logs.export import SimpleLogRecordProcessor, InMemoryLogRecordExporter
    from opentelemetry.sdk.trace import TracerProvider
    exporter = InMemoryLogRecordExporter()
    provider = LoggerProvider()
    provider.add_log_record_processor(SimpleLogRecordProcessor(exporter))
    monkeypatch.setattr(_logs, 'get_logger', provider.get_logger)
    traces = TracerProvider()
    sink = SessionSink(_config(), outbox_path=str(tmp_path / 'logged.sqlite3'), start_worker=False,
                       urlopen=lambda *a, **kw: (_ for _ in ()).throw(TimeoutError('offline')),
                       retry_base_seconds=0, retry_max_seconds=0)
    try:
        with traces.get_tracer('source-boundary').start_as_current_span('actual-agent') as span:
            event = sink.emit('TURN_STARTED', SimpleNamespace(session_id='native-real', inputs={}), 'real-turn', span)
        sink.retry_pending(force=True)
        records = exporter.get_finished_logs()
        assert len(records) == 1
        record = records[0].log_record
        assert record.body == 'TURN_STARTED'
        assert record.attributes['session.id'] == 'native-real'
        assert record.attributes['event.id'] == event['event_id']
        assert record.trace_id == int(event['trace_id'], 16)
        assert record.span_id == span.get_span_context().span_id
    finally:
        sink.close(); provider.shutdown(); traces.shutdown()


def test_log_failure_cannot_prevent_durable_source_event(tmp_path, monkeypatch):
    from opentelemetry import _logs
    def fail(*a, **kw): raise RuntimeError('export unavailable')
    monkeypatch.setattr(_logs, 'get_logger', fail)
    path = tmp_path / 'log-failure.sqlite3'
    sink = SessionSink(_config(), outbox_path=str(path), start_worker=False,
                       urlopen=lambda *a, **kw: (_ for _ in ()).throw(TimeoutError('offline')))
    try:
        event = sink.emit('TURN_COMPLETED', SimpleNamespace(session_id='native-durable', inputs={}), 'turn', None)
    finally: sink.close()
    with sqlite3.connect(path) as db:
        assert json.loads(db.execute('SELECT body FROM outbox').fetchone()[0]) == event


def test_telemetry_disabled_does_not_emit_boundary_log(tmp_path, monkeypatch):
    from dataclasses import replace
    from opentelemetry import _logs
    calls = []
    monkeypatch.setattr(_logs, 'get_logger', lambda *a, **kw: calls.append(True))
    sink = SessionSink(replace(_config(), otel_enabled=False), outbox_path=str(tmp_path / 'off.sqlite3'),
                       start_worker=False, urlopen=lambda *a, **kw: (_ for _ in ()).throw(TimeoutError('offline')))
    try: sink.emit('TURN_COMPLETED', SimpleNamespace(session_id='native-off', inputs={}), 'turn', None)
    finally: sink.close()
    assert calls == []


@pytest.mark.parametrize('session_id', [None, '', '   '])
def test_missing_source_identity_never_emits_placeholder_or_reserves_sequence(tmp_path, session_id):
    outbox = tmp_path / 'no-identity.sqlite3'
    sink = SessionSink(_config(), outbox_path=str(outbox), start_worker=False)
    try:
        with pytest.raises(ValueError, match='SESSION_ID_REQUIRED'):
            sink.emit('TURN_STARTED', SimpleNamespace(session_id=session_id, inputs={}), 'turn-real', None)
    finally:
        sink.close()
    with sqlite3.connect(outbox) as db:
        assert db.execute('SELECT COUNT(*) FROM outbox').fetchone()[0] == 0
        assert db.execute('SELECT COUNT(*) FROM event_sequence').fetchone()[0] == 0


class _Response:
    status = 200

    def __init__(self, body: dict) -> None:
        self._body = json.dumps(body).encode("utf-8")

    def __enter__(self):
        return self

    def __exit__(self, *_args):
        return False

    def read(self) -> bytes:
        return self._body


def _config() -> BankObsConfig:
    return BankObsConfig(
        otel_enabled=True,
        exporter_type="otlp",
        service_name="openjiuwen-retry-test",
        sample_rate=1.0,
        redact_prompts=False,
        redact_completions=False,
        log_messages=True,
        ingest_url="http://127.0.0.1:9090",
        ingest_token="test-machine-token",
        producer="jiuwenswarm-retry-test",
        outbox_path="",
    )


def test_real_query_and_result_fill_projection_without_inventing_zero_tokens() -> None:
    from bank_obs.session_sink import build_event

    event = build_event(
        _config(),
        "TURN_COMPLETED",
        SimpleNamespace(session_id="session-proj", inputs={"query": "你收到一条消息：\n{\"content\": \"Please reply\"}", "result": {"content": "100"}}),
        "turn-1",
        None,
        1,
    )
    assert event["safe_projection"]["input_summary"] == "Please reply"
    assert event["safe_projection"]["output_summary"] == "100"
    assert "tokens" not in event["safe_projection"]
    assert "duration_ms" not in event["safe_projection"]


def test_pending_business_event_survives_sink_restart_and_reuses_idempotency_key(tmp_path) -> None:
    outbox = tmp_path / "reliable-session-events.db"
    first_requests: list[tuple[dict, bytes]] = []

    def transient_failure(req, timeout):
        first_requests.append((dict(req.header_items()), req.data))
        raise TimeoutError("temporary ingest outage")

    first_process = SessionSink(
        _config(), outbox_path=str(outbox), start_worker=False,
        retry_base_seconds=0, retry_max_seconds=0, urlopen=transient_failure,
        clock=lambda: 1000.0,
    )
    event = first_process.emit(
        "TURN_COMPLETED", SimpleNamespace(session_id="session-retry-1", inputs={}), "turn-1", None
    )
    first_process.close()

    with sqlite3.connect(outbox) as database:
        first_row = database.execute(
            "SELECT status, attempt, body, last_error FROM outbox WHERE event_id = ?",
            (event["event_id"],),
        ).fetchone()
    assert first_row is not None
    assert first_row[0:2] == ("PENDING", 1)
    assert "TimeoutError" in first_row[3]
    assert json.loads(first_row[2]) == event

    accepted_requests: list[tuple[dict, bytes]] = []

    def accept_after_restart(req, timeout):
        headers = dict(req.header_items())
        accepted_requests.append((headers, req.data))
        retry_event = json.loads(req.data)
        return _Response({
            "code": "SESSION_EVENT_ACCEPTED",
            "data": {"event_id": retry_event["event_id"], "ingest_status": "ACCEPTED"},
        })

    restarted_process = SessionSink(
        _config(), outbox_path=str(outbox), start_worker=False,
        retry_base_seconds=0, retry_max_seconds=0, urlopen=accept_after_restart,
        clock=lambda: 1000.0,
    )
    assert restarted_process.retry_pending() == 1
    restarted_process.close()

    with sqlite3.connect(outbox) as database:
        final_row = database.execute(
            "SELECT status, attempt, body FROM outbox WHERE event_id = ?",
            (event["event_id"],),
        ).fetchone()
    assert final_row is not None
    assert final_row[0:2] == ("SENT", 2)
    assert json.loads(final_row[2]) == event
    assert len(first_requests) == len(accepted_requests) == 1
    assert first_requests[0][1] == accepted_requests[0][1]
    first_headers = {name.lower(): value for name, value in first_requests[0][0].items()}
    retry_headers = {name.lower(): value for name, value in accepted_requests[0][0].items()}
    assert first_headers["idempotency-key"] == retry_headers["idempotency-key"]
    assert first_headers["idempotency-key"] == f"{event['producer']}:{event['event_id']}"
