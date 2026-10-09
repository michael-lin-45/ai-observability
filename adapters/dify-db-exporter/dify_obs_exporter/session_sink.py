"""15-field session events for Dify.

Unlike LangChain (where the session id rides in config metadata), Dify's
``conversation_id`` is a server-side uuid4 and is **not** the business session.
The business session is resolved through channel D: the gateway persists a
``biz_session_id -> conversation_id`` mapping after the first answer (74 §A5).

Missing mapping => refuse and warn. Never emit ``UNKNOWN``, never fall back to
``conversation_id`` (same discipline as 58 DD-L11 / DFY-Q2).
"""

from __future__ import annotations

import hashlib
import json
import sqlite3
import uuid
from datetime import datetime, timezone
from pathlib import Path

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

SAFE_KEYS = {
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
}


def user_token(user_id: str | None) -> str | None:
    if not user_id:
        return None
    return hashlib.sha256(str(user_id).encode("utf-8")).hexdigest()[:16]


class SessionMapping:
    """Channel D: ``conversation_id -> biz_session_id``.

    Populated by the gateway on the first answer, and replayed to the sink each
    turn. A one-way map is enough: the trace query page jumps to a session via
    ``conversation_id`` as an intermediate key (73 §1).
    """

    def __init__(self, pairs: dict[str, str] | None = None) -> None:
        self._by_conversation: dict[str, str] = dict(pairs or {})

    def bind(self, conversation_id: str, biz_session_id: str) -> None:
        if not conversation_id or not biz_session_id:
            return
        self._by_conversation[str(conversation_id)] = str(biz_session_id)

    def resolve(self, conversation_id: str | None) -> str | None:
        if not conversation_id:
            return None
        return self._by_conversation.get(str(conversation_id))


class DifySessionSink:
    def __init__(self, cfg, mapping: SessionMapping | None = None, outbox_path: str | None = None) -> None:
        self._cfg = cfg
        self._mapping = mapping or SessionMapping()
        self._seen: set[str] = set()
        self.events: list[dict] = []
        self.dead: list[dict] = []
        self.warnings: list[str] = []
        self._db = None
        if outbox_path:
            path = Path(outbox_path)
            path.parent.mkdir(parents=True, exist_ok=True)
            self._db = sqlite3.connect(str(path))
            self._db.execute(
                """
                CREATE TABLE IF NOT EXISTS outbox (
                    event_id TEXT PRIMARY KEY,
                    body TEXT NOT NULL,
                    status TEXT NOT NULL
                )
                """
            )
            self._db.commit()

    def close(self) -> None:
        if self._db is not None:
            self._db.close()
            self._db = None

    def emit(
        self,
        event_type: str,
        *,
        conversation_id: str | None,
        message_id: str | None = None,
        trace_id: str | None = None,
        graph_run_id: str | None = None,
        user_id: str | None = None,
        safe_projection: dict | None = None,
        **fields,
    ) -> dict | None:
        if not getattr(self._cfg, "enabled", True):
            return None
        if not getattr(self._cfg, "session_sink_ready", False):
            self.warnings.append("session sink closed: url/token missing")
            return None

        session_id = self._mapping.resolve(conversation_id)
        if not session_id:
            self.warnings.append(
                f"channel D mapping missing for conversation {conversation_id!r}; "
                "session event not emitted"
            )
            return None

        resolved_trace = trace_id
        if not resolved_trace:
            # We cannot invent a trace id. Mark it explicitly so a reader knows why.
            resolved_trace = f"NO_TRACE:{message_id or 'unknown'}"
            # str(), not repr(): psycopg hands back uuid.UUID objects and the
            # warning must read like an id a human can grep for.
            self.warnings.append(f"traceparent missing for message {message_id or 'unknown'}")

        if not graph_run_id:
            graph_run_id = "CHAT_ONLY"

        event_id = fields.get("event_id") or f"evt_{uuid.uuid4()}"
        if event_id in self._seen:
            return next(item for item in self.events if item["event_id"] == event_id)
        body = {
            "schema_version": "1.0",
            "event_id": event_id,
            "event_type": event_type,
            "occurred_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ"),
            "producer": self._cfg.service_name,
            "session_id": session_id,
            "turn_id": fields.get("turn_id") or "",
            "sequence": int(fields.get("sequence") or (len(self.events) + 1)),
            "trace_id": resolved_trace,
            "graph_run_id": graph_run_id,
            "resume_of_graph_run_id": fields.get("resume_of_graph_run_id"),
            "graph_id": fields.get("graph_id") or "credit-mall-dify",
            "status": fields.get("status") or "COMPLETED",
            "payload_ref": fields.get("payload_ref"),
            "safe_projection": _projection(safe_projection or {}, user_id),
        }
        missing = [name for name in EVENT_FIELDS if name not in body]
        if missing:
            raise RuntimeError(f"session event missing fields: {missing}")
        if len(json.dumps(body["safe_projection"], ensure_ascii=False)) > 4096:
            self.dead.append(body)
            self.warnings.append("safe_projection exceeds 4096 bytes; event dropped to DEAD")
            return None
        self._seen.add(event_id)
        self.events.append(body)
        if self._db is not None:
            self._db.execute(
                "INSERT OR IGNORE INTO outbox (event_id, body, status) VALUES (?, ?, 'PENDING')",
                (event_id, json.dumps(body, ensure_ascii=False)),
            )
            self._db.commit()
        return body


def _projection(raw: dict, user_id: str | None) -> dict:
    token = user_token(user_id)
    kept: dict = {}
    if token:
        kept["user_id_token"] = token
    for key, value in raw.items():
        if key not in SAFE_KEYS or value is None or key == "user_id_token":
            continue
        kept[key] = value
    return kept
