import json
import sqlite3
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "test/observability/deepagent_platform_reconciliation.py"


def evidence(tmp_path):
    outbox = tmp_path / "outbox.sqlite"
    with sqlite3.connect(outbox) as connection:
        connection.execute("CREATE TABLE session_event_outbox (event_id TEXT, session_id TEXT, sequence_no INTEGER, event_json TEXT, status TEXT, attempt INTEGER)")
        connection.executemany("INSERT INTO session_event_outbox VALUES (?, ?, ?, ?, ?, ?)", [
            ("event-a", "session-a", 1, "PRIVATE_RAW_EVENT_BODY_A", "SENT", 2),
            ("event-b", "session-b", 1, "PRIVATE_RAW_EVENT_BODY_B", "SENT", 1),
        ])
    source_events = [
        {"event_id": "event-a", "producer": "deepagent-e2e-producer", "session_id": "session-a", "turn_id": "turn-a", "sequence": 1, "trace_id": "a" * 32, "event_type": "TURN_COMPLETED", "status": "COMPLETED"},
        {"event_id": "event-b", "producer": "deepagent-e2e-producer", "session_id": "session-b", "turn_id": "turn-b", "sequence": 1, "trace_id": "b" * 32, "event_type": "TURN_COMPLETED", "status": "COMPLETED"},
    ]
    manifest = tmp_path / "identities.json"
    manifest.write_text(json.dumps({
        "schema_version": 1,
        "producer": "deepagent-e2e-producer",
        "events": source_events,
        "attempts": [source_events[0], source_events[0], source_events[1]],
        "duplicate_event_ids": ["event-a"],
    }), encoding="utf-8")
    snapshot = tmp_path / "h2-snapshot.json"
    snapshot.write_text(json.dumps({
        "schema_version": 1,
        "system_key": "deepagent-e2e",
        "producer": "deepagent-e2e-producer",
        "inbox": [
            {"event_id": e["event_id"], "producer": e["producer"], "session_id": e["session_id"], "sequence_no": e["sequence"], "status": "PROCESSED", "system_key": "deepagent-e2e"}
            for e in source_events
        ],
        "facts": [
            {"event_id": e["event_id"], "producer": e["producer"], "session_id": e["session_id"], "turn_id": e["turn_id"], "sequence_no": e["sequence"], "trace_id": e["trace_id"], "event_type": e["event_type"], "status": e["status"], "system_key": "deepagent-e2e"}
            for e in source_events
        ],
        "traces": [{"trace_id": e["trace_id"], "span_count": 3} for e in source_events],
    }), encoding="utf-8")
    return outbox, manifest, snapshot


def invoke(tmp_path, retry=True):
    outbox, manifest, snapshot = evidence(tmp_path)
    output = tmp_path / "result.json"
    args = [sys.executable, str(SCRIPT), "--outbox", str(outbox), "--manifest", str(manifest),
            "--snapshot", str(snapshot), "--output", str(output)]
    if retry:
        args.append("--retry-required")
    return subprocess.run(args, capture_output=True, text=True), output


def test_reconciles_outbox_inbox_fact_and_persisted_traces_without_payload(tmp_path):
    result, output = invoke(tmp_path)
    assert result.returncode == 0, result.stdout + result.stderr
    report = json.loads(output.read_text(encoding="utf-8"))
    assert report["status"] == "PASS"
    assert report["outbox_rows"] == report["inbox_rows"] == report["fact_rows"] == 2
    assert report["retried_event_count"] == 1
    assert report["event_json_read"] is False
    assert "PRIVATE_RAW_EVENT_BODY" not in result.stdout + result.stderr + output.read_text(encoding="utf-8")


def test_rejects_a_fact_trace_mismatch_and_does_not_emit_raw_outbox_payload(tmp_path):
    _, _, snapshot = evidence(tmp_path)
    value = json.loads(snapshot.read_text(encoding="utf-8"))
    value["facts"][0]["trace_id"] = "c" * 32
    snapshot.write_text(json.dumps(value), encoding="utf-8")
    outbox = tmp_path / "outbox.sqlite"
    manifest = tmp_path / "identities.json"
    output = tmp_path / "result.json"
    result = subprocess.run([sys.executable, str(SCRIPT), "--outbox", str(outbox), "--manifest", str(manifest),
                             "--snapshot", str(snapshot), "--output", str(output), "--retry-required"],
                            capture_output=True, text=True)
    assert result.returncode == 1
    assert "platform fact identity differs" in result.stderr
    assert "PRIVATE_RAW_EVENT_BODY" not in result.stdout + result.stderr + output.read_text(encoding="utf-8")


def test_rejects_non_allowlisted_identity_manifest_fields(tmp_path):
    outbox, manifest, snapshot = evidence(tmp_path)
    value = json.loads(manifest.read_text(encoding="utf-8"))
    value["events"][0]["event_json"] = "PRIVATE_RAW_EVENT_BODY"
    manifest.write_text(json.dumps(value), encoding="utf-8")
    output = tmp_path / "result.json"
    result = subprocess.run([sys.executable, str(SCRIPT), "--outbox", str(outbox), "--manifest", str(manifest),
                             "--snapshot", str(snapshot), "--output", str(output), "--retry-required"],
                            capture_output=True, text=True)
    assert result.returncode == 1
    assert "non-allowlisted" in result.stderr
    assert "PRIVATE_RAW_EVENT_BODY" not in result.stdout + result.stderr + output.read_text(encoding="utf-8")
