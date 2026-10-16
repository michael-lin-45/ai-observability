"""Push one session event to the backend; delivery errors never escape the rail."""

from __future__ import annotations

import json
import re
import sqlite3
import threading
import time
import uuid
from collections.abc import Mapping, MutableMapping
from datetime import datetime, timezone
from pathlib import Path
from typing import Any
from urllib import error, request

from .config import BankObsConfig
from .masking import mask_text

EVENT_FIELDS = (
    "schema_version",
    "event_id",
    "event_type",
    "occurred_at",
    "producer",
    "session_id",
    "turn_id",
    "sequence",
    "trace_id",
    "graph_run_id",
    "resume_of_graph_run_id",
    "graph_id",
    "status",
    "payload_ref",
    "safe_projection",
)

_EVENT_TYPE_MAP = {
    "SESSION_ENDED": "SESSION_COMPLETED",
    "TURN_STARTED": "TURN_STARTED",
    "TURN_COMPLETED": "TURN_COMPLETED",
    "TURN_FAILED": "TURN_FAILED",
    "SESSION_STARTED": "SESSION_STARTED",
    "SESSION_COMPLETED": "SESSION_COMPLETED",
    "SESSION_CANCELLED": "SESSION_CANCELLED",
    "CONTEXT_COMMITTED": "CONTEXT_COMMITTED",
    "CONTEXT_COMPACTED": "CONTEXT_COMPACTED",
    "TRAJECTORY_RECORDED": "TRAJECTORY_RECORDED",
}

_SAFE_KEYS = {
    "input_summary",
    "output_summary",
    "intent",
    "agent_path",
    "confidence",
    "duration_ms",
    "tokens",
    "rerouted",
    "channel",
    "user_id_token",
    "business_result_code",
    "feedback_rating",
    "feedback_reason_code",
    "context_version",
    "caused_by_event_id",
    "epoch",
}

_TURN_ID_CONTEXT_KEY = "bank_obs.turn_id"


class SessionSink:
    _RETRYABLE_HTTP_CODES = {408, 425, 429}
    _LEASE_SECONDS = 30.0
    _IDLE_POLL_SECONDS = 60.0

    def __init__(
        self,
        cfg: BankObsConfig,
        outbox_path: str | None = None,
        *,
        start_worker: bool = True,
        retry_base_seconds: float = 1.0,
        retry_max_seconds: float = 60.0,
        urlopen=request.urlopen,
        clock=time.time,
    ) -> None:
        self._cfg = cfg
        self._skips = 0
        self._errors = 0
        self._lock = threading.RLock()
        self._wake = threading.Event()
        self._stop = threading.Event()
        self._clock = clock
        self._urlopen = urlopen
        self._retry_base_seconds = max(0.0, retry_base_seconds)
        self._retry_max_seconds = max(self._retry_base_seconds, retry_max_seconds)
        self._closed = False
        self._db_closed = False
        root = Path(outbox_path) if outbox_path else Path.home() / ".jiuwenswarm" / "bank_obs_outbox.db"
        root.parent.mkdir(parents=True, exist_ok=True)
        self._db = sqlite3.connect(str(root), check_same_thread=False, timeout=30)
        self._db.execute("PRAGMA busy_timeout = 30000")
        self._db.execute("PRAGMA journal_mode = WAL")
        self._db.execute(
            """
            CREATE TABLE IF NOT EXISTS outbox (
                event_id TEXT PRIMARY KEY,
                session_id TEXT NOT NULL,
                seq INTEGER NOT NULL,
                body TEXT NOT NULL,
                status TEXT NOT NULL,
                attempt INTEGER NOT NULL DEFAULT 0,
                created_at REAL NOT NULL DEFAULT 0,
                next_attempt_at REAL NOT NULL DEFAULT 0,
                lease_until REAL NOT NULL DEFAULT 0,
                last_error TEXT
            )
            """
        )
        self._migrate_outbox()
        self._db.execute(
            "CREATE TABLE IF NOT EXISTS event_sequence (session_id TEXT PRIMARY KEY, last_sequence INTEGER NOT NULL)"
        )
        for session_id, sequence in self._db.execute(
            "SELECT session_id, MAX(seq) FROM outbox GROUP BY session_id"
        ).fetchall():
            self._db.execute(
                "INSERT INTO event_sequence (session_id, last_sequence) VALUES (?, ?) "
                "ON CONFLICT(session_id) DO UPDATE SET last_sequence = MAX(last_sequence, excluded.last_sequence)",
                (session_id, sequence),
            )
        self._db.commit()
        self._worker = None
        if start_worker:
            self._worker = threading.Thread(
                target=self._retry_loop,
                name="bank-obs-session-outbox",
                daemon=True,
            )
            self._worker.start()
            self._wake.set()

    def _migrate_outbox(self) -> None:
        columns = {row[1] for row in self._db.execute("PRAGMA table_info(outbox)")}
        migrations = {
            "created_at": "REAL NOT NULL DEFAULT 0",
            "next_attempt_at": "REAL NOT NULL DEFAULT 0",
            "lease_until": "REAL NOT NULL DEFAULT 0",
            "last_error": "TEXT",
        }
        for name, definition in migrations.items():
            if name not in columns:
                self._db.execute(f"ALTER TABLE outbox ADD COLUMN {name} {definition}")

    def count_skip(self, _reason: str) -> None:
        self._skips += 1

    @property
    def skip_count(self) -> int:
        return self._skips

    @property
    def error_count(self) -> int:
        return self._errors

    def begin_turn(self, ctx: Any) -> str:
        turn_id = str(uuid.uuid4())
        extra = getattr(ctx, "extra", None)
        if isinstance(extra, MutableMapping):
            extra[_TURN_ID_CONTEXT_KEY] = turn_id
        else:
            try:
                setattr(ctx, "turn_id", turn_id)
            except Exception:
                pass
        return turn_id

    def current_turn(self, ctx: Any) -> str | None:
        extra = getattr(ctx, "extra", None)
        if isinstance(extra, Mapping):
            turn_id = extra.get(_TURN_ID_CONTEXT_KEY)
            if turn_id:
                return str(turn_id)
        return getattr(ctx, "turn_id", None)

    def pending_intent(self) -> str | None:
        return None

    def emit(self, event_type: str, ctx: Any, turn_id: str | None, span: Any) -> dict:
        with self._lock:
            if self._closed:
                raise RuntimeError("SESSION_SINK_CLOSED")
            body = build_event(self._cfg, event_type, ctx, turn_id, span, self._next_sequence(_session_id(ctx)))
            inserted = self._enqueue(body)
        if inserted:
            self._emit_boundary_log(body, span)
            if self._worker is None:
                self.retry_pending(force=True, limit=1)
            else:
                self._wake.set()
        return body

    def _emit_boundary_log(self, body: dict, span: Any) -> None:
        """Best-effort source log; the durable event, never telemetry, is truth."""
        if not self._cfg.otel_enabled or self._cfg.sample_rate == 0:
            return
        try:
            from opentelemetry import _logs, trace
            from opentelemetry._logs import SeverityNumber
            context = trace.set_span_in_context(span) if span is not None else None
            _logs.get_logger('bank_obs.lifecycle').emit(
                context=context, body=body['event_type'],
                severity_number=SeverityNumber.INFO, severity_text='INFO',
                attributes={
                    'session.id': body['session_id'], 'turn.id': body['turn_id'],
                    'event.id': body['event_id'], 'event.type': body['event_type'],
                    'producer': body['producer'],
                },
            )
        except Exception:
            # Export/import failures must not undo or suppress source delivery.
            pass

    def _next_sequence(self, session_id: str) -> int:
        with self._lock:
            self._db.execute("BEGIN IMMEDIATE")
            try:
                row = self._db.execute(
                    "SELECT last_sequence FROM event_sequence WHERE session_id = ?",
                    (session_id,),
                ).fetchone()
                if row is None:
                    previous = self._db.execute(
                        "SELECT COALESCE(MAX(seq), 0) FROM outbox WHERE session_id = ?",
                        (session_id,),
                    ).fetchone()[0]
                    sequence = int(previous) + 1
                    self._db.execute(
                        "INSERT INTO event_sequence (session_id, last_sequence) VALUES (?, ?)",
                        (session_id, sequence),
                    )
                else:
                    sequence = int(row[0]) + 1
                    self._db.execute(
                        "UPDATE event_sequence SET last_sequence = ? WHERE session_id = ?",
                        (sequence, session_id),
                    )
                self._db.commit()
                return sequence
            except Exception:
                self._db.rollback()
                raise

    def _enqueue(self, body: dict) -> bool:
        encoded = json.dumps(body, ensure_ascii=False, separators=(",", ":"))
        now = self._clock()
        with self._lock:
            existing = self._db.execute(
                "SELECT body FROM outbox WHERE event_id = ?",
                (body["event_id"],),
            ).fetchone()
            if existing is not None:
                if json.loads(existing[0]) != body:
                    raise ValueError("OUTBOX_EVENT_ID_REUSE")
                return False
            self._db.execute(
                "INSERT INTO outbox "
                "(event_id, session_id, seq, body, status, attempt, created_at, next_attempt_at, lease_until) "
                "VALUES (?, ?, ?, ?, 'PENDING', 0, ?, ?, 0)",
                (body["event_id"], body["session_id"], body["sequence"], encoded, now, now),
            )
            self._db.commit()
        return True

    def retry_pending(self, *, force: bool = False, limit: int = 32) -> int:
        processed = 0
        for _ in range(max(0, limit)):
            if self._stop.is_set():
                break
            claimed = self._claim_next(force=force)
            if claimed is None:
                break
            event_id, body, attempt = claimed
            result, reason = self._deliver(event_id, body)
            self._finish_attempt(event_id, attempt, result, reason)
            processed += 1
        return processed

    def _claim_next(self, *, force: bool) -> tuple[str, dict, int] | None:
        now = self._clock()
        with self._lock:
            self._db.execute("BEGIN IMMEDIATE")
            try:
                self._db.execute(
                    "UPDATE outbox SET status = 'PENDING', lease_until = 0, next_attempt_at = ? "
                    "WHERE status = 'IN_FLIGHT' AND lease_until <= ?",
                    (now, now),
                )
                due = "1 = 1" if force else "next_attempt_at <= ?"
                params = () if force else (now,)
                row = self._db.execute(
                    "SELECT event_id, body, attempt FROM outbox "
                    f"WHERE status = 'PENDING' AND {due} ORDER BY session_id, seq, created_at LIMIT 1",
                    params,
                ).fetchone()
                if row is None:
                    self._db.commit()
                    return None
                event_id, encoded, previous_attempt = row
                attempt = int(previous_attempt) + 1
                self._db.execute(
                    "UPDATE outbox SET status = 'IN_FLIGHT', attempt = ?, lease_until = ? "
                    "WHERE event_id = ? AND status = 'PENDING'",
                    (attempt, now + self._LEASE_SECONDS, event_id),
                )
                self._db.commit()
                return str(event_id), json.loads(encoded), attempt
            except Exception:
                self._db.rollback()
                raise

    def _deliver(self, event_id: str, body: dict) -> tuple[str, str | None]:
        url = f"{self._cfg.ingest_url}/api/v1/sessions/events"
        data = json.dumps(body).encode("utf-8")
        headers = {"Content-Type": "application/json"}
        if self._cfg.ingest_token:
            headers["Authorization"] = f"Bearer {self._cfg.ingest_token}"
        headers["Idempotency-Key"] = f"{body['producer']}:{event_id}"
        req = request.Request(url, data=data, headers=headers, method="POST")
        try:
            with self._urlopen(req, timeout=3) as resp:
                status = getattr(resp, "status", 200)
                response_body = resp.read()
            if 200 <= status < 300:
                try:
                    receipt = json.loads(response_body.decode("utf-8"))
                    details = receipt.get("data") or {}
                    accepted = (
                        receipt.get("code") in {"SESSION_EVENT_ACCEPTED", "SESSION_EVENT_DUPLICATE"}
                        and details.get("event_id") == event_id
                        and details.get("ingest_status") in {"ACCEPTED", "DUPLICATE"}
                    )
                except (UnicodeDecodeError, json.JSONDecodeError, AttributeError):
                    accepted = False
                return ("SENT", None) if accepted else ("PENDING", "INVALID_INGEST_ACK")
            if status in self._RETRYABLE_HTTP_CODES or status >= 500:
                return "PENDING", f"HTTP_{status}"
            return "DEAD", f"HTTP_{status}"
        except error.HTTPError as exc:
            if exc.code in self._RETRYABLE_HTTP_CODES or exc.code >= 500:
                return "PENDING", f"HTTP_{exc.code}"
            return "DEAD", f"HTTP_{exc.code}"
        except Exception as exc:
            return "PENDING", f"TRANSPORT_{type(exc).__name__}"

    def _finish_attempt(self, event_id: str, attempt: int, status: str, reason: str | None) -> None:
        now = self._clock()
        if status == "PENDING":
            delay = min(self._retry_max_seconds, self._retry_base_seconds * (2 ** min(attempt - 1, 16)))
            next_attempt = now + delay
            self._errors += 1
        else:
            next_attempt = 0
            if status == "DEAD":
                self._errors += 1
        with self._lock:
            self._db.execute(
                "UPDATE outbox SET status = ?, next_attempt_at = ?, lease_until = 0, last_error = ? "
                "WHERE event_id = ?",
                (status, next_attempt, reason, event_id),
            )
            self._db.commit()
        if status == "PENDING":
            self._wake.set()

    def _retry_loop(self) -> None:
        try:
            while not self._stop.is_set():
                processed = self.retry_pending(limit=32)
                if self._stop.is_set():
                    return
                if processed:
                    continue
                delay = self._next_wait_seconds()
                self._wake.wait(delay)
                self._wake.clear()
        finally:
            if self._closed:
                self._close_database()

    def _next_wait_seconds(self) -> float:
        now = self._clock()
        with self._lock:
            row = self._db.execute(
                "SELECT MIN(due_at) FROM ("
                "SELECT next_attempt_at AS due_at FROM outbox WHERE status = 'PENDING' "
                "UNION ALL SELECT lease_until AS due_at FROM outbox WHERE status = 'IN_FLIGHT')"
            ).fetchone()
        if row is None or row[0] is None:
            return self._IDLE_POLL_SECONDS
        return max(0.01, min(self._IDLE_POLL_SECONDS, float(row[0]) - now))

    def close(self) -> None:
        with self._lock:
            if self._closed:
                return
            self._closed = True
        self._stop.set()
        self._wake.set()
        if self._worker is not None:
            self._worker.join(timeout=4)
            if self._worker.is_alive():
                # A slow request still owns the DB until its ACK is persisted.
                # The worker's finally closes it; shutdown remains bounded.
                return
        self._close_database()

    def _close_database(self) -> None:
        with self._lock:
            if self._db_closed:
                return
            self._db.commit()
            self._db.close()
            self._db_closed = True


def build_event(cfg: BankObsConfig, event_type: str, ctx: Any, turn_id: str | None, span: Any, sequence: int) -> dict:
    source_event = str(event_type or "").strip().upper()
    mapped = _EVENT_TYPE_MAP.get(source_event)
    if mapped is None:
        raise ValueError(f"unsupported lifecycle event: {source_event or '<empty>'}")
    projection = _projection(ctx)
    body = {
        "schema_version": "1.0",
        "event_id": f"evt_{uuid.uuid4()}",
        "event_type": mapped,
        "occurred_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ"),
        "producer": cfg.producer,
        "session_id": _session_id(ctx),
        "turn_id": turn_id or "",
        "sequence": sequence,
        "trace_id": _trace_id(span),
        "graph_run_id": _attr(ctx, "graph_run_id"),
        "resume_of_graph_run_id": _attr(ctx, "resume_of_graph_run_id"),
        "graph_id": _attr(ctx, "graph_id"),
        "status": _status_for(mapped),
        "payload_ref": _safe_payload_ref(ctx),
        "safe_projection": projection,
    }
    missing = [name for name in EVENT_FIELDS if name not in body]
    if missing:
        raise RuntimeError(f"session event missing fields: {missing}")
    return body


def _safe_payload_ref(ctx: Any) -> str | None:
    value = getattr(ctx, "payload_ref", None)
    if not isinstance(value, str) or not value or len(value) > 128:
        return None
    if not re.fullmatch(r"[A-Za-z0-9_.:-]+", value) or mask_text(value) != value:
        return None
    return value


def _session_id(ctx: Any) -> str:
    session = getattr(ctx, "session", None)
    getter = getattr(session, "get_session_id", None)
    if callable(getter):
        session_id = getter()
        if session_id is not None and str(session_id).strip():
            return str(session_id).strip()
    session_id = getattr(ctx, "session_id", None)
    if session_id is not None and str(session_id).strip():
        return str(session_id).strip()
    inputs = getattr(ctx, "inputs", None)
    if isinstance(inputs, Mapping):
        session_id = inputs.get("conversation_id") or inputs.get("session_id")
    else:
        session_id = getattr(inputs, "conversation_id", None) or getattr(inputs, "session_id", None)
    if session_id is None or not str(session_id).strip():
        raise ValueError("SESSION_ID_REQUIRED")
    return str(session_id).strip()


def _trace_id(span: Any) -> str | None:
    context = getattr(span, "get_span_context", None)
    if callable(context):
        ctx = context()
        trace_id = getattr(ctx, "trace_id", None)
        if isinstance(trace_id, int) and trace_id:
            return f"{trace_id:032x}"
    return None


def _attr(ctx: Any, name: str) -> str | None:
    value = getattr(ctx, name, None)
    return None if value in (None, "") else str(value)


def _status_for(event_type: str) -> str:
    if event_type == "SESSION_CANCELLED":
        return "CANCELLED"
    if event_type.endswith("FAILED"):
        return "FAILED"
    if event_type.endswith("STARTED"):
        return "RUNNING"
    return "COMPLETED"


def _projection(ctx: Any) -> dict:
    raw = getattr(ctx, "safe_projection", None)
    inputs = getattr(ctx, "inputs", None)
    if not isinstance(raw, Mapping) or not raw:
        if isinstance(inputs, Mapping):
            raw = inputs.get("safe_projection")
        else:
            raw = getattr(inputs, "safe_projection", None)
    if not isinstance(raw, Mapping) or not raw:
        if isinstance(inputs, Mapping):
            run_context = inputs.get("run_context")
        else:
            run_context = getattr(inputs, "run_context", None)
        if isinstance(run_context, Mapping):
            extra = run_context.get("extra")
        else:
            extra = getattr(run_context, "extra", None)
        if isinstance(extra, Mapping):
            raw = extra.get("bank_obs.safe_projection") or extra.get("safe_projection")
    if not isinstance(raw, Mapping) or not raw:
        raw = _projection_from_source(ctx, inputs)
    if not isinstance(raw, Mapping):
        return {}
    kept = {}
    for key, value in raw.items():
        if key not in _SAFE_KEYS or value is None:
            continue
        text = value if isinstance(value, (int, float, bool)) else str(value)
        if isinstance(text, str):
            text = mask_text(text)[:512]
        kept[key] = text
    return kept


def _projection_from_source(ctx: Any, inputs: Any) -> dict:
    """Copy fields the source actually carried. Missing numbers stay absent, never 0."""
    derived = {}
    query = _user_text(_named(inputs, "query") or _named(ctx, "query"))
    if query:
        derived["input_summary"] = query
    reply = _visible_reply(_named(inputs, "result") or _named(ctx, "result"))
    if not reply:
        reply = _exception_reply(ctx)
    if reply:
        derived["output_summary"] = reply
    channel = _named(inputs, "channel") or _named(ctx, "channel")
    if channel:
        derived["channel"] = channel
    return derived


def _visible_reply(result: Any) -> Any:
    """The text the user was shown. Cancel tokens are status, not a reply."""
    if isinstance(result, Mapping):
        if set(result) == {"error"}:
            value = result.get("error")
            if isinstance(value, str):
                text = value.strip()
                if text and text not in {"aborted", "cancelled"}:
                    return text
            return None
        return result.get("content") or result.get("output") or None
    return result or None


def _exception_reply(ctx: Any) -> str | None:
    error = getattr(ctx, "exception", None)
    if error is None or type(error).__name__ == "CancelledError":
        return None
    text = str(error).strip()
    return text or None


def _user_text(value: Any) -> str:
    if value is None:
        return ""
    text = str(value).strip()
    blob = text
    marker = text.find("{")
    if marker >= 0:
        blob = text[marker:]
    try:
        parsed = json.loads(blob)
    except json.JSONDecodeError:
        parsed = None
    if isinstance(parsed, Mapping):
        content = parsed.get("content")
        if content:
            text = str(content).strip()
    return text


def _named(source: Any, name: str) -> Any:
    if isinstance(source, Mapping):
        return source.get(name)
    return getattr(source, name, None)
