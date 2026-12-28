"""APP-TC-033/036/037/039. Deterministic transport faults, real durable client state."""
from dataclasses import replace
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
from unittest.mock import patch

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent))
from dify_obs_exporter import Closed, Delivery, Loopback
from dify_obs_exporter.loopback import retry_after
from test_reliable_source import SCOPE, point, MARKER


class Interrupted(BaseException):
    pass


class FaultGateway:
    """Control what the test server remembers and returns, never mutate client state."""
    scope = SCOPE

    def __init__(self, queue):
        self.db = queue.path
        self.history = {}
        self.posts = []
        self.errors = []
        self.queries = 0
        self.after_commit = None
        self.before_receipt = None

    def lookup(self, event):
        self.queries += 1
        if self.before_receipt and event in self.history:
            self.before_receipt()
        return self.history.get(event, [])

    def _submit(self, payload):
        self.posts.append(payload)
        if self.errors:
            response = self.errors.pop(0)
            if isinstance(response, BaseException):
                raise response
            return response
        resource, = json.loads(payload)["resourceMetrics"]
        scope, = resource["scopeMetrics"]
        metric, = scope["metrics"]
        pt, = metric["sum"]["dataPoints"]
        tags = {a["key"]: a["value"]["stringValue"] for a in pt["attributes"]}
        event = tags["obs.m1.event"]
        db = sqlite3.connect(self.db.as_uri() + "?mode=ro", uri=True)
        try:
            state, sha = db.execute("SELECT state,platform_sha FROM queue WHERE event=?",
                                    (event,)).fetchone()
        finally:
            db.close()
        if state != "VERIFY" or not sha:
            raise AssertionError("POST before durable claim")
        record = dict(producer=self.scope.producer, event_id=event, receipt_id=len(self.posts),
                      seq_no=int(tags["obs.m1.sequence"]), source_version=int(tags["obs.m1.version"]),
                      point_no=int(tags["obs.m1.ordinal"]), outcome="COMMITTED", reason="",
                      revision=len(self.posts), digest=sha)
        self.history[event] = [record]
        if self.after_commit:
            self.after_commit(record)
        return 200, b"{}", 0


class DispatchTest(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.path = Path(root.name).resolve()
        self.queue = self.open(create=True)
        self.io = FaultGateway(self.queue)

    def open(self, lease=1, create=False):
        return Delivery(self.path, SCOPE, lease=lease, models=("model-a",),
                        authorized=lambda: True, create=create)

    def test_wire_content_and_default_closed(self):
        with self.assertRaisesRegex(Closed, "DISABLED"):
            Loopback(SCOPE, 43910, 43910, credentials=lambda: ("a", "b"))
        self.queue.enqueue([point(1)])
        self.queue.tick(self.io)
        wire, = self.io.posts
        self.assertIn(b'"unit":"{token}"', wire)
        self.assertIn(b'"asInt":"1"', wire)
        self.assertIn(b'"stringValue":"rq-', wire)
        self.assertNotIn(point(1).request_id.encode(), wire)
        self.assertEqual(self.open().snapshot()["confirmed"], 1)

    def test_three_restart_cuts_reconcile_before_next_send(self):
        def interrupt(*args):
            raise Interrupted

        self.queue.enqueue([point(i) for i in (1, 2, 3)])
        self.queue = self.open()
        self.queue.tick(self.io)  # first restart after enqueue
        self.io.after_commit = interrupt
        with self.assertRaises(Interrupted):
            self.queue.tick(self.io)  # remote commit, no response
        self.assertEqual(self.open().snapshot()["confirmed"], 1)
        self.io.after_commit = None
        self.queue = self.open()
        self.assertEqual(self.queue.tick(self.io), "RECONCILE")
        self.assertEqual(len(self.io.posts), 2)
        self.io.before_receipt = interrupt
        with self.assertRaises(Interrupted):
            self.queue.tick(self.io)  # before receipt persistence
        self.io.before_receipt = None
        self.assertEqual(self.open().reconcile(self.io), 3)
        self.assertEqual(len(self.io.history), 3)
        self.assertEqual(len(self.io.posts), 3)

    def test_old_epoch_late_receipt_cannot_advance(self):
        self.queue.enqueue([point(1)])
        self.io.before_receipt = lambda: self.open().handover(2)
        with self.assertRaisesRegex(Closed, "LEASE_REVOKED"):
            self.queue.tick(self.io)
        self.io.before_receipt = None
        new = self.open(lease=2)
        self.assertEqual(new.snapshot()["confirmed"], 0)
        self.assertEqual(new.reconcile(self.io), 1)
        self.assertEqual(len(self.io.posts), 1)

    def test_duplicate_needs_original_and_exact_position_and_content(self):
        self.queue.enqueue([point(1)])
        self.io.after_commit = lambda r: r.update(outcome="DUPLICATE")
        self.queue.tick(self.io)
        records, = self.io.history.values()
        duplicate = dict(records[0], receipt_id=2)
        original = dict(records[0], outcome="COMMITTED")
        self.assertEqual(self.queue.snapshot()["confirmed"], 0)
        for change in (dict(digest="wrong"), dict(producer="dfb"), dict(event_id="other"),
                       dict(seq_no=2), dict(source_version=True), dict(point_no=False),
                       dict(reason=MARKER), dict(outcome="STAGED"), dict(revision=3)):
            records[:] = [original, dict(duplicate, **change)]
            self.assertEqual(self.queue.reconcile(self.io), 0)
        records[:] = [original, duplicate]
        self.assertEqual(self.queue.reconcile(self.io), 1)
        self.assertEqual(self.queue.snapshot()["positions"][0]["reason"], "DUPLICATE_MATCHED")
        self.assertNotIn(MARKER.encode(), self.queue.path.read_bytes())

    def test_count_only_warning_or_timeout_never_reposts(self):
        self.queue.enqueue([point(1), point(2), point(3)])
        self.io.errors = [(200, b'{"partialSuccess":{"rejectedDataPoints":"1"}}', 0),
                          (200, b'{"partialSuccess":{"errorMessage":"PRIVATE_RAW_DIFY_SENTINEL"}}', 0),
                          TimeoutError()]
        for index, kind in enumerate(("PARTIAL", "WARNING", "TRANSPORT_UNKNOWN"), 1):
            self.assertEqual(self.queue.tick(self.io), kind)
            self.queue.tick(self.io)
            self.assertEqual(len(self.io.posts), index)
            state = self.queue.snapshot()
            self.assertEqual(state["confirmed"], index-1)
            pos = state["positions"][index-1]
            self.assertEqual(pos["transport"], kind)
            self.io.history[pos["event"]] = [dict(
                producer=SCOPE.producer, event_id=pos["event"], receipt_id=index,
                seq_no=index, source_version=1, point_no=0, outcome="COMMITTED", reason="",
                revision=index, digest=pos["platform_sha"])]
            self.assertEqual(self.queue.reconcile(self.io), index)
        self.assertNotIn(MARKER.encode(), self.queue.path.read_bytes())

    def test_retry_single_owner_budget_400_hole_and_503_exhaustion(self):
        self.queue.enqueue([point(i) for i in (1, 2, 3)])
        self.io.errors = [(400, b"", 0)]
        self.queue.tick(self.io, now=0)
        self.queue.tick(self.io, now=1)
        self.io.errors = [(503, b"", 0)] * 7
        for time in range(100, 1100, 100):
            self.open().tick(self.io, now=time)
        state = self.queue.snapshot()
        self.assertEqual(state["confirmed"], 0)
        self.assertEqual([p["attempts"] for p in state["positions"]], [1, 1, 7])
        self.assertEqual([p["state"] for p in state["positions"]],
                         ["QUARANTINED", "HELD", "EXHAUSTED"])
        self.assertEqual(len(self.io.posts), 9)

    def test_definite_refusal_then_429_minimum_and_503_recovery(self):
        self.queue.enqueue([point(i) for i in range(1, 21)])
        with self.assertRaisesRegex(Closed, "CAPACITY"):
            self.queue.enqueue([point(21)])
        self.io.errors = [ConnectionRefusedError(), (429, b"", 75), (503, b"", 0)]
        self.queue.tick(self.io, now=0)
        self.queue.tick(self.io, now=30)
        self.assertEqual(self.open().tick(self.io, now=104), "BACKOFF")
        self.assertEqual(len(self.io.posts), 2)
        self.queue.tick(self.io, now=105)
        for index in range(20):
            self.queue.tick(self.io, now=120 + index)
        self.queue.enqueue([point(i) for i in range(21, 26)])
        for index in range(5):
            self.queue.tick(self.io, now=150 + index)
        self.assertEqual(len(self.io.history), 25)
        self.assertEqual(len(set(self.io.posts)), 25)
        self.assertEqual(self.open().snapshot()["confirmed"], 25)
        self.assertIsNone(retry_after("oops"))
        self.assertEqual(retry_after("75"), 75)

    def test_rejected_and_conflicting_observations_are_terminal(self):
        self.queue.enqueue([point(1), point(2), point(3)])
        for outcome in ("REJECTED", "CONFLICT"):
            self.io.after_commit = lambda r: r.update(outcome=outcome)
            self.queue.tick(self.io)
        self.io.after_commit = None
        self.queue.tick(self.io)
        self.assertEqual([p["state"] for p in self.queue.snapshot()["positions"]],
                         ["QUARANTINED", "QUARANTINED", "HELD"])
        self.assertEqual(self.queue.reconcile(self.io), 0)

    def test_denied_query_and_cross_domain_route_never_post(self):
        self.queue.enqueue([point(1)])
        self.io.scope = replace(SCOPE, system="df-b")
        with self.assertRaisesRegex(Closed, "ROUTE_OR_CLOCK"):
            self.queue.tick(self.io)
        self.io.scope = SCOPE
        with patch.object(self.io, "lookup", side_effect=Closed("AUTH_DENIED")):
            with self.assertRaisesRegex(Closed, "AUTH_DENIED"):
                self.queue.tick(self.io)
        with self.assertRaisesRegex(Closed, "LEASE_REVOKED"):
            self.open()
        self.assertEqual(self.io.posts, [])

    def test_denied_write_revokes_lease(self):
        self.queue.enqueue([point(1)])
        self.io.errors = [(403, b"", 0)]
        self.assertEqual(self.queue.tick(self.io), "AUTH_DENIED")
        with self.assertRaisesRegex(Closed, "LEASE_REVOKED"):
            self.queue.tick(self.io)
        self.assertEqual(len(self.io.posts), 1)

    def test_retry_delay_starts_when_response_received_rounded_up(self):
        self.queue.enqueue([point(1)])
        self.io.errors = [(429, b"", 75)]
        with self.assertRaisesRegex(Closed, "ROUTE_OR_CLOCK"):
            self.queue.tick(self.io, now=True)
        with patch("dify_obs_exporter.dispatch.time.time", side_effect=[30.75, 35.25]):
            self.queue.tick(self.io)
        self.assertEqual(self.queue.snapshot()["resume_at"], 111)
        self.assertEqual(self.queue.tick(self.io, now=110), "BACKOFF")
        self.assertEqual(self.queue.tick(self.io, now=111), "UNKEYED")
        self.assertEqual(self.queue.snapshot()["confirmed"], 1)
