"""The matrix oracle must reject missing facts, false completions and changed execution owners."""
import json
from contextlib import closing
from pathlib import Path
import sqlite3
import tempfile
import unittest
from unittest.mock import Mock, patch

from jiuwen_confirmation_permit_fault_matrix import Case, same_claim, matrix


def permit(state="IN_FLIGHT"):
    value = {"shadowExists": True, "claim": {"token": "owner-a", "attempt": 1,
             "batchId": "b", "continuationId": "c"}, "continuation": {
        "owner": "owner-a", "attempt": 1, "batchId": "b", "continuationId": "c", "state": state}}
    if state != "IN_FLIGHT":
        value["continuation"]["executionId"] = "x"
    return value


class MatrixOracleTest(unittest.TestCase):
    def fixture(self, root, values=None):
        case = object.__new__(Case)
        case.root, case.counter = root, root / "counter.csv"
        if values is not None:
            db = root / "session/owner-a/root-outbox.db"
            db.parent.mkdir(parents=True)
            with closing(sqlite3.connect(db)) as connection:
                connection.execute("CREATE TABLE session_event_outbox(event_json TEXT)")
                connection.executemany("INSERT INTO session_event_outbox VALUES (?)",
                                       [(json.dumps(value),) for value in values])
                connection.commit()
        return case

    def test_missing_outbox_is_not_a_negative_success(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(AssertionError, "missing Outbox"):
                self.fixture(Path(directory)).no_completed()

    def test_empty_outbox_is_not_a_negative_success(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(AssertionError, "empty Outbox"):
                self.fixture(Path(directory), []).no_completed()

    def test_missing_event_type_is_not_a_negative_success(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(AssertionError, "invalid event type"):
                self.fixture(Path(directory), [{"status": "failed"}]).no_completed()

    def test_a_false_completion_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(AssertionError, "recorded as completed"):
                self.fixture(Path(directory), [{"event_type": "TURN_COMPLETED"}]).no_completed()

    def test_waiting_and_failed_are_accepted(self):
        with tempfile.TemporaryDirectory() as directory:
            self.fixture(Path(directory), [{"event_type": "TURN_WAITING_USER"},
                                          {"event_type": "TURN_FAILED"}]).no_completed()

    def test_invalid_counter_is_not_zero_executions(self):
        with tempfile.TemporaryDirectory() as directory:
            case = self.fixture(Path(directory))
            case.counter.write_text("not-an-execution-record\n", encoding="utf-8")
            with self.assertRaisesRegex(AssertionError, "invalid counter"):
                case.counts()

    def test_owner_attempt_and_execution_id_cannot_change(self):
        before = permit("EXECUTING")
        for key, value in [("owner", "owner-b"), ("attempt", 2), ("executionId", "y")]:
            with self.subTest(key=key):
                after = json.loads(json.dumps(before))
                after["continuation"][key] = value
                if key == "owner":
                    after["claim"]["token"] = value
                elif key == "attempt":
                    after["claim"][key] = value
                with self.assertRaisesRegex(AssertionError, "identity changed" if key == "executionId" else "claim changed"):
                    same_claim(before, after)

    def test_missing_or_invalid_identity_on_both_sides_is_rejected(self):
        broken = [{"claim": None, "continuation": {}}]
        for group in ("claim", "continuation"):
            for key in permit("EXECUTING")[group]:
                value = permit("EXECUTING")
                del value[group][key]
                broken.append(value)
        for attempt in (0, -1, True, "1"):
            value = permit()
            value["claim"]["attempt"] = value["continuation"]["attempt"] = attempt
            broken.append(value)
        for value in broken:
            with self.subTest(value=value), self.assertRaisesRegex(AssertionError, "invalid permit"):
                same_claim(value, value)

    def test_ack_loss_rejects_a_claim_replaced_during_the_write(self):
        before, after = permit(), permit("EXECUTING")
        after["claim"]["token"] = after["continuation"]["owner"] = "owner-b"
        held = json.loads(json.dumps(after))
        held["continuation"]["state"] = "ABANDONED"
        responses = {
            "01-interrupt": {}, "02b-inspect": {"stateSnapshot": before},
            "04-inspect": {"stateSnapshot": after}, "04b-restored-inspect": {"stateSnapshot": after},
            "05-scan": {"afterRecovery": held},
            "06-scan-again": {"beforeRecovery": held, "afterRecovery": held},
            "07-retry": {"error": "CORE_RESUME_IN_FLIGHT", "afterFailure": held}}
        case = Mock()
        case.run.side_effect = lambda label, *args, **kwargs: responses[label]
        case.ready.return_value = {"expected": before["continuation"], "proposed": after["continuation"]}
        case.finish.return_value = {"error": "CONTROLLED_EXECUTION_ACK_LOST"}
        case.events.return_value = ["CAS_ENTER", "CAS_COMMITTED", "STORE_ACK_LOST"]
        case.counts.return_value = {"entries": 0, "returns": 0}
        with patch("jiuwen_confirmation_permit_fault_matrix.redis_command", return_value=b"+OK"), \
                self.assertRaisesRegex(AssertionError, "claim changed"):
            matrix(case, "ack-loss")

    def test_ready_retries_only_a_transient_windows_read_denial(self):
        case = object.__new__(Case)
        target = Mock()
        target.exists.return_value = True
        target.read_text.side_effect = [PermissionError("sharing violation"),
            json.dumps({"expected": {"state": "IN_FLIGHT"}, "proposed": {"state": "EXECUTING"}})]
        control = Mock()
        control.__truediv__ = Mock(return_value=target)
        with patch("jiuwen_confirmation_permit_fault_matrix.time.sleep"):
            result = case.ready({"control": control, "label": "owner"})
        self.assertEqual("EXECUTING", result["proposed"]["state"])
        self.assertEqual(2, target.read_text.call_count)

    def test_ready_does_not_retry_or_hide_invalid_json(self):
        case = object.__new__(Case)
        target = Mock()
        target.exists.return_value = True
        target.read_text.return_value = "invalid"
        control = Mock()
        control.__truediv__ = Mock(return_value=target)
        with self.assertRaises(json.JSONDecodeError):
            case.ready({"control": control, "label": "owner"})


if __name__ == "__main__":
    unittest.main()
