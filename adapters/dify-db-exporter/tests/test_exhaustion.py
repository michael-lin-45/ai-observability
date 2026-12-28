"""APP-TC-039. Exercise automatic actions only through Delivery open and tick."""
import sqlite3
import tempfile
import unittest
from pathlib import Path

from test_dispatch import Closed, Delivery, FaultGateway, SCOPE, point


class Receiver:
    def __init__(self):
        self.rows = {}
        self.writes = []
        self.reads = []

    def lookup(self, key):
        self.reads.append(key)
        return self.rows.get(key, {"key": key, "status": "ABSENT"})

    def submit(self, notice):
        self.writes.append(notice)
        self.rows.setdefault(notice.key, dict(key=notice.key, status="FOUND",
                                              receipt=len(self.rows)+1, body=notice.fingerprint))


class ExhaustionTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name).resolve()
        self.receiver = Receiver()
        self.queue = self.open(self.receiver, create=True)
        self.io = FaultGateway(self.queue)
        self.queue.enqueue([point(1), point(2)])

    def open(self, receiver=None, **options):
        return Delivery(self.path, SCOPE, lease=1, models=("model-a",),
                        authorized=lambda: True, exhaustion_alerts=receiver, **options)

    def exhaust(self, status=503):
        self.io.errors.extend([(status, b"", 0)] * 7)
        for index in range(7):
            outcome = self.queue.tick(self.io, now=1000+len(self.io.posts)*90)
            self.assertEqual(outcome, "RETRY_EXHAUSTED" if index == 6 else f"HTTP_{status}")

    def test_post_commit_lost_ack_then_reopen_without_resubmitting(self):
        seen = []
        def drop(notice):
            # A second writer must see the durable exhaustion and be able to
            # take the SQLite lock while the receiver runs.
            db = sqlite3.connect(self.queue.path, timeout=0)
            try:
                db.execute("BEGIN IMMEDIATE")
                seen.append(db.execute("SELECT state FROM queue WHERE seq=1").fetchone())
                db.rollback()
            finally:
                db.close()
            Receiver.submit(self.receiver, notice)
            raise ConnectionResetError()
        self.receiver.submit = drop
        self.exhaust(429)
        self.assertEqual(seen, [("EXHAUSTED",)])
        key = self.receiver.writes[0].key
        self.assertEqual(self.queue.exhaustion_results, ((key, 1),))
        self.assertEqual(self.open(self.receiver).exhaustion_results, ((key, 1),))
        self.assertEqual(self.receiver.reads, [key, key, key])
        self.assertEqual(len(self.receiver.writes), 1)

    def test_default_off_and_unknown_or_mismatched_read_does_not_submit(self):
        self.queue = self.open()
        self.exhaust()
        before = self.queue.snapshot()
        self.assertEqual(self.open().exhaustion_results, ())
        for reply in [None, {}, {"key": "other", "status": "ABSENT"}, False]:
            self.receiver.lookup = lambda key: reply
            self.assertIsNone(self.open(self.receiver).exhaustion_results[0][1])
        self.receiver.lookup = lambda key: dict(key=key, status="FOUND", body="wrong", receipt=1)
        self.assertIsNone(self.open(self.receiver).exhaustion_results[0][1])
        self.assertFalse(self.receiver.writes)
        self.assertEqual(self.queue.snapshot(), before)

    def test_one_receiver_failure_does_not_block_other_events(self):
        self.queue = self.open()
        self.exhaust()
        self.exhaust()
        before = self.queue.snapshot()
        def partial(key):
            if not self.receiver.reads:
                self.receiver.reads.append(key)
                raise TimeoutError("private diagnostic")
            return Receiver.lookup(self.receiver, key)
        self.receiver.lookup = partial
        reopened = self.open(self.receiver)
        self.assertEqual([receipt for _, receipt in reopened.exhaustion_results], [None, 1])
        self.assertEqual([x.seq for x in self.receiver.writes], [2])
        self.assertEqual(reopened.snapshot(), before)

    def test_lease_lost_during_lookup_stops_submission(self):
        def handover(key):
            self.queue.handover(2)
            return dict(key=key, status="ABSENT")
        self.receiver.lookup = handover
        self.exhaust()
        self.assertFalse(self.receiver.writes)
        with self.assertRaisesRegex(Closed, "LEASE_REVOKED"):
            self.queue.snapshot()

    def test_seventh_claim_without_completed_post_is_not_exhaustion(self):
        self.io.errors.extend([(503, b"", 0)] * 6)
        for i in range(6):
            self.queue.tick(self.io, now=1000+i*90)
        def unavailable(payload):
            raise Closed("AUTH_UNAVAILABLE")
        self.io._submit = unavailable
        with self.assertRaisesRegex(Closed, "AUTH_UNAVAILABLE"):
            self.queue.tick(self.io, now=2000)
        first = self.open(self.receiver).snapshot()["positions"][0]
        self.assertEqual((first["attempts"], first["state"], len(self.io.posts)), (7, "VERIFY", 6))
        self.assertFalse(self.receiver.reads)

    def test_usage_auth_denial_is_not_masked(self):
        self.io.errors.append((403, b"", 0))
        self.assertEqual(self.queue.tick(self.io), "AUTH_DENIED")
        with self.assertRaisesRegex(Closed, "LEASE_REVOKED"):
            self.open(self.receiver)
        self.assertFalse(self.receiver.reads)
