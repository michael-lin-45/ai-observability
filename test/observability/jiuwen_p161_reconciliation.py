"""Read-only native input -> source SQL -> platform SQL/inbox -> Replay oracle.

Input expectations come from the original bank UI/SSE manifest, never from row counts.
This module does not create business events or sign a missing native scenario.
"""
import argparse
import csv
import hashlib
import json
import pathlib
import sqlite3
import struct


def reconcile(manifest, source_rows, platform_rows, api_details):
    states = {"COMPLETE": ("COMPLETED", "TURN_COMPLETED", "1.1"),
              "INTERRUPTED": ("WAITING_USER", "TURN_WAITING_USER", "1.1"),
              "DISAMBIGUATION": ("WAITING_USER", "TURN_WAITING_USER", "1.1"),
              "ERROR": ("FAILED", "TURN_FAILED", "1.1"),
              "CANCELLED": ("CANCELLED", "SESSION_CANCELLED", "1.0")}
    producer, system = manifest["producer"], manifest["systemKey"]
    checked, all_ids, all_turns = [], set(), set()
    for scenario in manifest["sessions"]:
        sid, terminals = scenario["sessionId"], scenario["terminals"]
        assert terminals, "No accepted input manifest"
        source = sorted([row for row in source_rows if json.loads(row["event_json"])["session_id"] == sid],
                        key=lambda row: int(row["sequence_no"]))
        facts = sorted([row for row in platform_rows if row["session_id"] == sid], key=lambda row: int(row["sequence_no"]))
        detail = api_details[sid]
        assert detail["systemKey"] == system and detail["producer"] == producer, "API identity mismatch"
        assert len(source) == len(facts) == detail["turnCount"] == len(detail["turns"]) == len(terminals), "Settlement cardinality mismatch"
        for index, terminal in enumerate(terminals):
            state, event_type, version = states[terminal]
            row, fact, turn = source[index], facts[index], detail["turns"][index]
            event = json.loads(row["event_json"])
            assert row["status"] == "SENT", "Delivery is not acknowledged"
            assert event["producer"] == fact["producer"] == producer, "Producer mismatch"
            assert fact["system_key"] == system and fact["inbox_status"] == "PROCESSED", "Unprocessed or unowned fact"
            assert event["schema_version"] == fact["schema_version"] == version
            assert event["event_type"] == fact["event_type"] == event_type
            assert event["status"] == fact["status"] == state and turn["status"].upper() == state
            assert event["turn_id"] == fact["turn_id"] == turn["turnId"] and event["turn_id"], "Input identity mismatch"
            assert event["sequence"] == int(row["sequence_no"]) == int(fact["sequence_no"]) == index + 1
            assert turn["turnNumber"] == index + 1
            digest = hashlib.sha256()
            for value in (producer, sid, event["turn_id"]):
                encoded = value.encode("utf-8")
                digest.update(struct.pack(">I", len(encoded)))
                digest.update(encoded)
            eid = digest.hexdigest()
            assert row["event_id"] == event["event_id"] == fact["event_id"] == eid, "Stable 64hex identity mismatch"
            assert eid not in all_ids and event["turn_id"] not in all_turns, "Reused input identity"
            all_ids.add(eid)
            all_turns.add(event["turn_id"])
            if state == "WAITING_USER":
                projected = json.loads(fact["safe_projection_json"])
                assert event["safe_projection"]["outcome_reason"] == projected["outcome_reason"] == turn.get("outcomeReason") == "WAITING_USER"
                assert event["safe_projection"].get("output_summary"), "Missing actual visible waiting summary"
                assert turn.get("aiResponse") == projected["output_summary"], "Replay waiting summary differs from stored fact"
            checked.append({"sessionId": sid, "turnId": event["turn_id"], "eventId": eid,
                            "sequence": index + 1, "status": state})
    return {"pass": True, "inputCount": len(checked), "sessions": len(manifest["sessions"]), "settlements": checked}


def read_source(directory, sessions):
    result = []
    for database in pathlib.Path(directory).resolve().glob("*.db"):
        with sqlite3.connect(database.as_uri() + "?mode=ro", uri=True) as connection:
            connection.row_factory = sqlite3.Row
            placeholders = ",".join("?" for _ in sessions)
            rows = connection.execute("SELECT event_id,sequence_no,status,event_json FROM session_event_outbox WHERE session_id IN (" + placeholders + ")", sessions)
            result.extend(dict(row) for row in rows)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("manifest", "outbox-dir", "facts", "api", "output"):
        parser.add_argument("--" + name, required=True)
    args = parser.parse_args()
    manifest = json.loads(pathlib.Path(args.manifest).read_text(encoding="utf-8-sig"))
    with pathlib.Path(args.facts).open(encoding="utf-8-sig", newline="") as stream:
        facts = [{key.lower(): value for key, value in row.items()} for row in csv.DictReader(stream)]
    proof = reconcile(manifest, read_source(args.outbox_dir, [row["sessionId"] for row in manifest["sessions"]]),
                      facts, json.loads(pathlib.Path(args.api).read_text(encoding="utf-8-sig")))
    pathlib.Path(args.output).write_text(json.dumps(proof, ensure_ascii=False, indent=2), encoding="utf-8")
    print("Native reconciliation PASS inputs=" + str(proof["inputCount"]))


if __name__ == "__main__":
    main()
