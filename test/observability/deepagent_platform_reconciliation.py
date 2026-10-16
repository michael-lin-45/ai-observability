#!/usr/bin/env python3
"""Reconcile safe DeepAgent outbox identities with stopped-platform snapshots."""

from __future__ import annotations

import argparse
import json
import sqlite3
import sys
from pathlib import Path
from urllib.parse import quote


IDENTITY_FIELDS = {
    "event_id", "producer", "session_id", "turn_id", "sequence", "trace_id", "event_type", "status"
}
OUTBOX_FIELDS = {"event_id", "session_id", "sequence_no", "status", "attempt"}
FACT_FIELDS = {
    "event_id", "producer", "session_id", "turn_id", "sequence_no", "trace_id", "event_type", "status", "system_key"
}
INBOX_FIELDS = {"event_id", "producer", "session_id", "sequence_no", "status", "system_key"}


def read_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def read_outbox(path: Path) -> list[dict]:
    uri = "file:" + quote(str(path.resolve()).replace("\\", "/"), safe="/:.") + "?mode=ro"
    with sqlite3.connect(uri, uri=True) as connection:
        connection.row_factory = sqlite3.Row
        return [dict(row) for row in connection.execute(
            "SELECT event_id, session_id, sequence_no, status, attempt "
            "FROM session_event_outbox ORDER BY session_id, sequence_no"
        )]


def require_unique(rows: list[dict], label: str) -> dict[str, dict]:
    indexed = {str(row["event_id"]): row for row in rows}
    if len(indexed) != len(rows):
        raise ValueError(f"{label} has duplicate event identity")
    return indexed


def reconcile(outbox_path: Path, manifest_path: Path, snapshot_path: Path, retry_required: bool) -> dict:
    manifest = read_json(manifest_path)
    snapshot = read_json(snapshot_path)
    if manifest.get("schema_version") != 1 or snapshot.get("schema_version") != 1:
        raise ValueError("unsupported evidence schema")
    system_key = snapshot.get("system_key")
    producer = snapshot.get("producer")
    if system_key != "deepagent-e2e" or producer != "deepagent-e2e-producer" or manifest.get("producer") != producer:
        raise ValueError("temporary system/producer identity mismatch")

    events = manifest.get("events")
    attempts = manifest.get("attempts")
    if not isinstance(events, list) or not isinstance(attempts, list) or len(events) != 2:
        raise ValueError("expected two identity events and an attempt list")
    for event in events + attempts:
        if set(event) != IDENTITY_FIELDS:
            raise ValueError("event identity projection contains missing or non-allowlisted fields")
    if any(event["producer"] != producer for event in events + attempts):
        raise ValueError("event producer does not match the isolated producer")
    event_by_id = require_unique(events, "manifest events")
    outbox = require_unique(read_outbox(outbox_path), "outbox")
    if set(outbox) != set(event_by_id):
        raise ValueError("outbox and accepted event identities differ")
    for event_id, event in event_by_id.items():
        row = outbox[event_id]
        if row["status"] != "SENT" or row["session_id"] != event["session_id"] or row["sequence_no"] != event["sequence"]:
            raise ValueError("outbox terminal identity differs from the recorded source event")

    inbox = snapshot.get("inbox")
    facts = snapshot.get("facts")
    traces = snapshot.get("traces")
    if not all(isinstance(value, list) for value in (inbox, facts, traces)):
        raise ValueError("H2 safe snapshot is missing an identity query result")
    for row in inbox:
        if set(row) != INBOX_FIELDS:
            raise ValueError("inbox snapshot contains a non-allowlisted column")
    for row in facts:
        if set(row) != FACT_FIELDS:
            raise ValueError("fact snapshot contains a non-allowlisted column")
    fact_by_id = require_unique(facts, "platform facts")
    inbox_by_id = require_unique(inbox, "platform inbox")
    if set(inbox_by_id) != set(event_by_id) or set(fact_by_id) != set(event_by_id):
        raise ValueError("outbox, inbox, and fact event identities are not one-to-one")

    trace_by_id = {str(row["trace_id"]): row for row in traces}
    if len(trace_by_id) != len(traces):
        raise ValueError("trace snapshot has duplicate trace identities")
    for event_id, event in event_by_id.items():
        fact = fact_by_id[event_id]
        inbox_row = inbox_by_id[event_id]
        expected = {
            "producer": producer,
            "system_key": system_key,
            "session_id": event["session_id"],
            "turn_id": event["turn_id"],
            "sequence_no": event["sequence"],
            "trace_id": event["trace_id"],
            "event_type": event["event_type"],
            "status": event["status"],
        }
        if any(fact.get(key) != value for key, value in expected.items()):
            raise ValueError("platform fact identity differs from the real source event")
        if any(inbox_row.get(key) != value for key, value in {
            "producer": producer, "system_key": system_key, "session_id": event["session_id"],
            "sequence_no": event["sequence"], "status": "PROCESSED",
        }.items()):
            raise ValueError("platform inbox identity differs from the real source event")
        trace = trace_by_id.get(event["trace_id"])
        if not trace or trace.get("span_count", 0) < 1:
            raise ValueError("source event does not have a persisted platform trace")

    attempt_ids = [str(attempt["event_id"]) for attempt in attempts]
    retried_ids = {event_id for event_id in attempt_ids if attempt_ids.count(event_id) > 1}
    if retry_required:
        if len(retried_ids) != 1:
            raise ValueError("expected exactly one real event_id to be retried")
        retried_id = next(iter(retried_ids))
        if outbox[retried_id]["attempt"] < 2:
            raise ValueError("outbox attempt counter did not record the retry")
        if manifest.get("duplicate_event_ids") != [retried_id]:
            raise ValueError("platform did not acknowledge the repeated event as an idempotent duplicate")
    elif retried_ids:
        raise ValueError("unexpected retry appeared in a no-retry run")

    return {
        "status": "PASS",
        "system_key": system_key,
        "producer": producer,
        "outbox_rows": len(outbox),
        "inbox_rows": len(inbox_by_id),
        "fact_rows": len(fact_by_id),
        "trace_count": len({event["trace_id"] for event in events}),
        "persisted_span_count": sum(trace_by_id[event["trace_id"]]["span_count"] for event in events),
        "retried_event_count": len(retried_ids),
        "event_json_read": False,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--outbox", type=Path, required=True)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--snapshot", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--retry-required", action="store_true")
    args = parser.parse_args()
    try:
        result = reconcile(args.outbox, args.manifest, args.snapshot, args.retry_required)
        args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(result, separators=(",", ":")))
        return 0
    except Exception as exc:  # Evidence output must not include payloads or SQL row contents.
        safe_error = f"{type(exc).__name__}: {exc}"
        result = {"status": "FAIL", "error": safe_error, "event_json_read": False}
        args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(result, separators=(",", ":")), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
