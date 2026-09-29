"""15-field session events. session_id is metadata.session_id only."""

from __future__ import annotations

import hashlib
import json
import sqlite3
import uuid
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from .config import TRACE_SESSION_KEY
from .logs import mask_text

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


def session_id_from(config: dict | None, trace_attributes: dict | None = None) -> str | None:
    metadata = {}
    if isinstance(config, dict) and isinstance(config.get("metadata"), dict):
        metadata = config["metadata"]
    session_id = metadata.get("session_id")
    if session_id:
        return str(session_id)
    if trace_attributes and TRACE_SESSION_KEY in trace_attributes:
        return None
    return None


def user_token(user_id: str | None) -> str | None:
    if not user_id:
        return None
    return hashlib.sha256(user_id.encode("utf-8")).hexdigest()[:16]


class SessionSink:
    def __init__(self, cfg, outbox_path: str | None = None) -> None:
        self._cfg = cfg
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

    def emit(self, event_type: str, config: dict, **fields) -> dict | None:
        if not getattr(self._cfg, "enabled", True):
            return None
        if not getattr(self._cfg, "ingest_ready", False):
            self.warnings.append("BANK_LC_INGEST_TOKEN missing; session sink closed")
            return None
        session_id = session_id_from(config, fields.get("trace_attributes"))
        if not session_id:
            self.warnings.append("metadata.session_id missing; session event not emitted")
            return None
        event_id = fields.get("event_id") or f"evt_{uuid.uuid4()}"
        if event_id in self._seen:
            return next(item for item in self.events if item["event_id"] == event_id)
        body = {
            "schema_version": "1.0",
            "event_id": event_id,
            "event_type": event_type,
            "occurred_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ"),
            "producer": self._cfg.producer,
            "session_id": session_id,
            "turn_id": fields.get("turn_id") or "",
            "sequence": int(fields.get("sequence") or (len(self.events) + 1)),
            "trace_id": fields.get("trace_id"),
            "graph_run_id": fields.get("graph_run_id"),
            "resume_of_graph_run_id": fields.get("resume_of_graph_run_id"),
            "graph_id": fields.get("graph_id") or "credit-mall",
            "status": fields.get("status") or "COMPLETED",
            "payload_ref": fields.get("payload_ref"),
            "safe_projection": _projection(fields.get("safe_projection") or {}, config),
        }
        missing = [name for name in EVENT_FIELDS if name not in body]
        if missing:
            raise RuntimeError(f"session event missing fields: {missing}")
        if len(json.dumps(body["safe_projection"])) > 4096:
            self.dead.append(body)
            return None
        self._seen.add(event_id)
        self.events.append(body)
        if self._db is not None:
            self._db.execute(
                "INSERT OR IGNORE INTO outbox (event_id, body, status) VALUES (?, ?, 'PENDING')",
                (event_id, json.dumps(body)),
            )
            self._db.commit()
        return body


def _projection(raw: dict, config: dict) -> dict:
    metadata = config.get("metadata") if isinstance(config, dict) else {}
    if not isinstance(metadata, dict):
        metadata = {}
    token = user_token(metadata.get("user_id"))
    kept = {}
    if token:
        kept["user_id_token"] = token
    for key, value in raw.items():
        if key not in SAFE_KEYS or value is None or key == "user_id_token":
            continue
        text = value if isinstance(value, (int, float, bool)) else mask_text(str(value))
        kept[key] = text
    return kept
