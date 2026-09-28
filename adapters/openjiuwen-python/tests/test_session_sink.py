from __future__ import annotations

import json
import sqlite3
import sys
from types import SimpleNamespace
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from bank_obs.config import BankObsConfig
from bank_obs.session_sink import SessionSink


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
