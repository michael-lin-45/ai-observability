"""Exercise the IF15 link at the connection boundary with a private SQLite ledger."""

import argparse
from dataclasses import replace
from pathlib import Path
import re
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit
from uuid import UUID

import run_if15_link as link
from delivery import Client, GateError, Grant, Point, Scope
from if15_wire import MEDIA, digest, json_bytes


OUTPUT = Path("D:/m14obs/parallel-m1-20261224-2233/05-if15-prep")
BATCH = "m14-r3-05-20261225-guard-if15jsonplan0001"
SCOPE = Scope("tenant-a", "m1-a", "app-a", "m1a", "synth-a", UUID(int=23),
              1, 1, UUID(int=104), 20705, 20700, "send-a", "read-a", ("model-a",))
GRANT = Grant(SCOPE, "synthetic-ja-edge", "synthetic-ja-session")
END = 1798128582811000000


def point(position):
    return Point(position, position, 1, UUID(int=1000 + position), END - 10**9, END,
                 "input", "model-a", position + 10)


class Response:
    def __init__(self, status, body):
        self.status, self.body = status, body

    def __enter__(self):
        return self

    def __exit__(self, *_):
        return False

    def read(self, maximum):
        return self.body[:maximum]


class ConnectionEdge:
    """Replace the socket side of HTTPConnection and check real route and headers."""

    def __init__(self, case, encoding):
        self.case, self.encoding = case, encoding
        self.replies = {}
        self.posts = 0
        self.denied = False
        self.wire_sha = None

    def connect(self, host, port, timeout):
        self.case.assertEqual((host, timeout), ("127.0.0.1", 8))
        edge = self

        class Connection:
            def request(self, method, target, *, body, headers):
                if method == "POST":
                    edge.case.assertEqual((port, target), (SCOPE.send_port, link.SEND_PATH))
                    edge.case.assertEqual(headers, {
                        "Authorization": "Bearer " + GRANT.writer_bearer,
                        "Content-Type": MEDIA[edge.encoding], "Accept": MEDIA[edge.encoding],
                    })
                    edge.posts += 1
                    edge.wire_sha = digest(body)
                    self.response = Response(200, b'{"partialSuccess":{}}'
                                             if edge.encoding == "json" else b"\x0a\x00")
                    return
                edge.case.assertEqual((method, port, body), ("GET", SCOPE.read_port, None))
                edge.case.assertEqual(headers, {
                    "Cookie": "OBSSESSION=" + GRANT.reader_session, "Accept": "application/json",
                })
                url = urlsplit(target)
                edge.case.assertEqual(url.path, link.RECEIPT_PATH)
                params = parse_qs(url.query)
                event, = params.pop("event")
                edge.case.assertEqual(params, {"system": ["m1-a"], "producer": ["m1a"]})
                self.response = (Response(403, b"") if edge.denied else
                                 Response(200, json_bytes({"data": edge.replies.get(event, [])})))

            def getresponse(self):
                return self.response

            def close(self):
                pass

        return Connection()


class LinkTest(unittest.TestCase):
    def open(self, directory, create):
        return Client(SCOPE, directory, lambda: GRANT, enabled=True, create=create)

    def receipt(self, row, **changes):
        return dict(dict(receipt_id=row["position"], producer="m1a", event_id=row["event"],
                         point_no=0, source_version=row["version"], seq_no=row["seq"],
                         outcome="COMMITTED", reason="", revision=1, digest=row["platform_sha"]),
                    **changes)

    def scenario(self, encoding, fault=None):
        edge = ConnectionEdge(self, encoding)
        evidence = {}

        def witness(stage, state):
            self.assertNotIn(stage, evidence)
            evidence[stage] = state

        with TemporaryDirectory(prefix="link-", dir=self.private_root) as path, \
                patch("delivery.http.client.HTTPConnection", edge.connect):
            directory = Path(path)
            points = (point(1), point(2)) if fault else (point(1),)
            client = self.open(directory, True)
            link.submit(client, points, encoding, witness)
            rows = evidence["after-summary"]["positions"]
            self.assertTrue(all(row["wire_sha"] == edge.wire_sha for row in rows))
            self.assertTrue(all(row["transport"] == "UNKEYED" for row in rows))
            client = self.open(directory, False)
            self.assertEqual(client.snapshot(), evidence["after-summary"])
            for row in rows:
                edge.replies[row["event"]] = [self.receipt(row)]
            key = rows[0]["event"]
            if not fault and encoding == "proto":
                edge.replies[key].append(self.receipt(rows[0], receipt_id=2, outcome="DUPLICATE"))
            if fault == "missing":
                del edge.replies[key]
            elif fault == "wrong-version":
                edge.replies[key] = [self.receipt(rows[0], source_version=2)]
            elif fault == "rejected":
                edge.replies[key] = [self.receipt(rows[0], outcome="REJECTED", reason="POLICY")]
            elif fault == "withdrawn":
                edge.denied = True
            if fault == "withdrawn":
                with self.assertRaisesRegex(GateError, "QUERY_DENIED"):
                    link.reconcile_once(client, witness, "after-readback")
                state = client.snapshot()
                self.assertEqual((state["revoked"], state["confirmed"]), (1, 0))
                self.assertTrue(all(row["state"] == "PENDING" for row in state["positions"]))
                with self.assertRaisesRegex(GateError, "LEASE_REVOKED"):
                    self.open(directory, False)
            else:
                confirmed = link.reconcile_once(client, witness, "after-readback")
                self.assertEqual(confirmed, 0 if fault else 1)
                cold = self.open(directory, False)
                if fault:
                    with self.assertRaisesRegex(GateError, "CONFIRMATION_INCOMPLETE"):
                        link.verify_confirmed(cold, 2, witness)
                    self.assertEqual(cold.snapshot()["positions"][1]["state"], "PENDING")
                else:
                    link.verify_confirmed(cold, 1, witness)
                    with self.assertRaisesRegex(GateError, "ALREADY_ATTEMPTED"):
                        cold.send(points, encoding)
            self.assertEqual(edge.posts, 1)
        return evidence

    def test_cold_reopen_and_confirm_once(self):
        for encoding in ("json", "proto"):
            with self.subTest(encoding=encoding):
                result = self.scenario(encoding)
                (self.private_root / (encoding + "-three-states.json")).write_bytes(json_bytes(result))

    def test_hold_hole_wrong_version_rejection_and_revocation(self):
        for encoding in ("json", "proto"):
            for fault in ("missing", "wrong-version", "rejected", "withdrawn"):
                with self.subTest(encoding=encoding, fault=fault):
                    result = self.scenario(encoding, fault)
                    (self.private_root / (encoding + "-" + fault + ".json")).write_bytes(json_bytes(result))

    def test_bound_routes_and_guard_root(self):
        run = link.plan("json", BATCH, 20700)
        root = Path(run["runtimeRoot"]) / run["privateRel"]
        link.check_binding(run, SCOPE, root)
        for scope, directory, error in (
                (replace(SCOPE, send_port=20706), root, "RUN_ROUTE"),
                (replace(SCOPE, read_port=19860), root, "RUN_ROUTE"),
                (replace(SCOPE, producer="m1b"), root, "WRITER_LANE"),
                (SCOPE, root.parent, "RUN_STATE_ROOT")):
            with self.assertRaisesRegex(GateError, error):
                link.check_binding(run, scope, directory)
        for batch, port in (("historical", 20700), (BATCH, 19860), (BATCH, 20999)):
            with self.assertRaises(GateError):
                link.plan("json", batch, port)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(allow_abbrev=False)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--attempt", required=True)
    args = parser.parse_args()
    if (args.output != OUTPUT or args.output.resolve() != OUTPUT or not OUTPUT.is_dir()
            or not re.fullmatch(r"[0-9]{2}", args.attempt)):
        parser.error("exclusive output root required")
    LinkTest.private_root = OUTPUT / ("link-evidence-" + args.attempt)
    LinkTest.private_root.mkdir()
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(LinkTest)
    sys.exit(not unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful())
