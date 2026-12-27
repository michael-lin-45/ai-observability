"""Only simulated host custody. No network, credentials or production receipts."""
from dataclasses import replace
from pathlib import Path
import sqlite3
import tempfile
import unittest

from test_reliable_source import (Closed, Delivery, END, MESSAGES, NOW, Replica, SCOPE,
                                  UsageReceipt, accept, key, point)


class UsageTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name).resolve()
        self.source = Replica()
        self.addCleanup(self.source.db.close)
        self.source.messages([1])

    def open(self, resolver, create=True):
        return Delivery(self.directory, SCOPE, lease=1, authorized=lambda: True,
                        models=("model-a",), create=create, usage_lookup=resolver)

    def scan(self, queue, bound):
        return queue.scan(self.source, MESSAGES, NOW, END, lookup=lambda *args: bound)

    def check_pair(self, raw, states, values=(37, 2), alter=lambda r: r, **changes):
        with tempfile.TemporaryDirectory(dir=self.directory) as work:
            previous = self.directory
            self.directory = Path(work)
            try:
                bound = replace(accept(SCOPE, key(1), raw), **changes)
                proof = alter(UsageReceipt(bound, "pre_plugin", raw))

                def resolver(*args):
                    self.assertEqual(args, (SCOPE, key(1), bound.version))
                    return proof

                self.source.db.execute("UPDATE public.messages SET message_tokens=?,answer_tokens=?",
                                       values)
                queue = self.open(resolver)
                self.assertEqual(self.scan(queue, bound)["added"], 2)
                queue = self.open(resolver, False)
                self.assertEqual(self.scan(queue, bound)["added"], 0)
                state = queue.snapshot()
                self.assertEqual(state["confirmed"], 0)
                self.assertEqual([p["state"] for p in state["positions"]], states)
                self.assertFalse(any(p["attempts"] for p in state["positions"]))
                with sqlite3.connect(queue.path) as db:
                    rows = db.execute("SELECT value FROM queue ORDER BY seq").fetchall()
                db.close()
                self.assertEqual(rows, [(v if s == "READY" else None,)
                                        for v, s in zip(values, states)])
                self.assertNotIn(raw, queue.path.read_bytes())
                queue.revoke()
            finally:
                self.directory = previous

    def test_same_plugin_values_require_independent_directions(self):
        self.check_pair(b'{"prompt_tokens":37}', ["READY", "QUARANTINED"])
        self.check_pair(b'{"prompt_tokens":37,"completion_tokens":2}', ["READY", "READY"])
        self.check_pair(b'{"prompt_tokens":38,"completion_tokens":2}', ["QUARANTINED", "READY"])
        self.check_pair(b'{"prompt_tokens":37,"completion_tokens":0}', ["READY", "READY"], (37, 0))
        self.check_pair(b'{"total_tokens":37}', ["QUARANTINED"]*2, (37, 0),
                        measured_zero=("output",))
        self.check_pair(b'{"prompt_tokens":37,"completion_tokens":2}', ["QUARANTINED", "READY"],
                        (None, 2))

    def test_estimate_never_reaches_transport_after_reopen(self):
        from test_dispatch import FaultGateway
        raw = b'{"prompt_tokens":37}'
        bound = accept(SCOPE, key(1), raw)

        def resolver(*args):
            return UsageReceipt(bound, "pre_plugin", raw)

        self.source.db.execute("UPDATE public.messages SET message_tokens=37,answer_tokens=2")
        self.scan(self.open(resolver), bound)
        queue = self.open(resolver, False)
        gateway = FaultGateway(queue)
        gateway.errors.append((400, b"", 0))
        self.assertEqual(queue.tick(gateway), "HTTP_400")
        self.assertEqual(queue.tick(gateway), "IDLE")
        self.assertEqual(len(gateway.posts), 1)
        self.assertIn(b'"input"', gateway.posts[0])
        self.assertNotIn(b'"output"', gateway.posts[0])
        self.assertNotIn(bound.usage_sha256.encode(), gateway.posts[0])
        state = queue.snapshot()
        self.assertEqual(state["confirmed"], 0)
        self.assertEqual([p["attempts"] for p in state["positions"]], [1, 0])

    def test_untrusted_or_unbound(self):
        raw = b'{"prompt_tokens":37,"completion_tokens":2}'
        for change in (dict(scope=replace(SCOPE, tenant=key(999))),
                       dict(scope=replace(SCOPE, app=key(888))),
                       dict(scope=replace(SCOPE, definition_version="2")),
                       dict(request_id=key(42)), dict(conversation_id=key(42)),
                       dict(message_id=key(42)), dict(workflow_run_id=key(42)),
                       dict(accepted_ns=45), dict(call_id=key(42)), dict(attempt_id=key(42)),
                       dict(version=2), dict(version=True), dict(model="model-b")):
            with self.subTest(change=change):
                self.check_pair(raw, ["QUARANTINED"]*2,
                                alter=lambda r: replace(r, binding=replace(r.binding, **change)))
        for alter in (lambda r: replace(r, origin="missing"), lambda r: replace(r, origin="estimated"),
                      lambda r: replace(r, raw_usage=raw+b" ")):
            self.check_pair(raw, ["QUARANTINED"]*2, alter=alter)
        for change in (dict(call_id=""), dict(attempt_id=""), dict(usage_sha256="")):
            self.check_pair(raw, ["QUARANTINED"]*2, **change)

    def test_malformed_or_ambiguous(self):
        for raw in (b'{"prompt_tokens":37,"prompt_tokens":37}', b'{"prompt_tokens":true}',
                    b'{"prompt_tokens":37.0,"completion_tokens":"2"}',
                    b'{"prompt_tokens":37,"input_tokens":37}', b'{"prompt_tokens":37',
                    b'{"prompt_tokens":37,"completion_tokens":NaN}',
                    b'{"prompt_tokens":37}'+b" "*16384, b'["prompt_tokens"]'):
            self.check_pair(raw, ["QUARANTINED"]*2)
        self.check_pair(b'{"prompt_tokens":37,"completion_tokens":null}', ["READY", "QUARANTINED"])

    def test_reader_fault_rolls_back_whole_page(self):
        self.source.messages([2])

        def fault(scope, mid, *args):
            if mid == key(2):
                raise OSError("PRIVATE_SENTINEL")
            return UsageReceipt(accept(scope, mid), "missing", b"")

        queue = self.open(fault)
        with self.assertRaisesRegex(Closed, "^USAGE_LOOKUP$"):
            queue.scan(self.source, MESSAGES, NOW, END, lookup=accept)
        self.assertEqual(queue.snapshot()["positions"], [])
        self.assertEqual(queue.snapshot()["cursors"], [])

    def test_unavailable_retry_and_immutable_attempt_selection(self):
        raw = b'{"prompt_tokens":1,"completion_tokens":2}'
        bound = accept(SCOPE, key(1), raw)
        archive = {}
        queue = self.open(lambda *args: archive.get(args))
        with self.assertRaisesRegex(Closed, "USAGE_UNAVAILABLE"):
            self.scan(queue, bound)
        self.assertEqual(queue.snapshot()["cursors"], [])
        self.assertEqual(queue.snapshot()["positions"], [])
        archive[SCOPE, key(1), 1] = UsageReceipt(bound, "pre_plugin", raw)
        self.assertEqual(self.scan(queue, bound)["added"], 2)
        self.assertTrue(self.scan(queue, bound)["done"])
        previous = queue.snapshot()
        changed = replace(bound, call_id=key(25), attempt_id=key(26))
        archive[SCOPE, key(1), 1, changed.attempt_id] = UsageReceipt(changed, "pre_plugin", raw)
        queue = self.open(lambda *args: archive.get(args), False)
        with self.assertRaisesRegex(Closed, "SOURCE_CONFLICT"):
            self.scan(queue, changed)
        self.assertEqual(previous, queue.snapshot())

    def test_no_manual_or_restart_bypass(self):
        queue = self.open(lambda *args: None)
        with self.assertRaisesRegex(Closed, "SCAN_REQUIRED"):
            queue.enqueue([point(1)])
        with self.assertRaisesRegex(Closed, "STATE_SCOPE"):
            self.open(None, False)
        self.directory = self.directory / "manual"
        self.directory.mkdir()
        manual = self.open(None)
        with self.assertRaisesRegex(Closed, "USAGE_LOOKUP"):
            self.scan(manual, accept(SCOPE, key(1)))
        with self.assertRaisesRegex(Closed, "STATE_SCOPE"):
            self.open(lambda *args: None, False)
