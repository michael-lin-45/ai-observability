"""The oracle must reject duplicate settlements, substituted IDs and false waiting."""
import copy
import hashlib
import json
import struct
import unittest

from jiuwen_p161_reconciliation import reconcile


class InputReconciliationTest(unittest.TestCase):
    def fixture(self):
        producer = "mobile-bank-jiuwen-java-e2e"
        manifest = {"systemKey": "mobile-bank-jiuwen-java", "producer": producer,
                    "sessions": [{"sessionId": "native-sid", "terminals": ["INTERRUPTED", "INTERRUPTED", "COMPLETE"]}]}
        source, facts, turns = [], [], []
        for n, status in enumerate(["WAITING_USER", "WAITING_USER", "COMPLETED"], 1):
            turn = f"server-turn-{n}"
            digest = hashlib.sha256()
            for field in (producer, "native-sid", turn):
                raw = field.encode("utf-8")
                digest.update(struct.pack(">I", len(raw)))
                digest.update(raw)
            eid = digest.hexdigest()
            projection = {"duration_ms": 12}
            if status == "WAITING_USER":
                projection.update(outcome_reason="WAITING_USER", output_summary="请选择")
            event = {"schema_version": "1.1", "event_id": eid, "event_type": "TURN_WAITING_USER" if status == "WAITING_USER" else "TURN_COMPLETED",
                     "producer": producer, "session_id": "native-sid", "turn_id": turn,
                     "sequence": n, "status": status, "safe_projection": projection}
            source.append({"event_id": eid, "sequence_no": n, "status": "SENT", "event_json": json.dumps(event)})
            facts.append({"system_key": manifest["systemKey"], "producer": producer, "session_id": "native-sid", "turn_id": turn,
                          "event_id": eid, "sequence_no": str(n), "schema_version": "1.1", "event_type": event["event_type"],
                          "status": status, "inbox_status": "PROCESSED", "safe_projection_json": json.dumps(projection)})
            turns.append({"turnId": turn, "turnNumber": n, "status": status.lower(),
                          **({"outcomeReason": "WAITING_USER", "aiResponse": "请选择"} if status == "WAITING_USER" else {})})
        api = {"native-sid": {"systemKey": manifest["systemKey"], "producer": producer, "turnCount": 3, "turns": turns}}
        return manifest, source, facts, api

    def test_three_inputs_match_independent_source_sql_fact_inbox_and_api(self):
        self.assertEqual(reconcile(*self.fixture())["inputCount"], 3)

    def test_extra_settlement_is_not_hidden_by_turn_deduplication(self):
        parts = self.fixture()
        parts[1].append(copy.deepcopy(parts[1][0]))
        with self.assertRaises(AssertionError):
            reconcile(*parts)

    def test_valid_looking_replacement_id_still_fails_hash_contract(self):
        parts = self.fixture()
        event = json.loads(parts[1][0]["event_json"])
        event["event_id"] = "a" * 64
        parts[1][0].update(event_id=event["event_id"], event_json=json.dumps(event))
        parts[2][0]["event_id"] = event["event_id"]
        with self.assertRaises(AssertionError):
            reconcile(*parts)

    def test_missing_explicit_waiting_reason_cannot_be_inferred_from_question(self):
        parts = self.fixture()
        parts[3]["native-sid"]["turns"][0].pop("outcomeReason")
        with self.assertRaises(AssertionError):
            reconcile(*parts)

    def test_pending_delivery_or_cross_system_fact_is_not_a_pass(self):
        for change in ("pending", "cross_system"):
            parts = self.fixture()
            if change == "pending":
                parts[1][0]["status"] = "PENDING"
            else:
                parts[2][0]["system_key"] = "another-system"
            with self.assertRaises(AssertionError):
                reconcile(*parts)


if __name__ == "__main__":
    unittest.main()
