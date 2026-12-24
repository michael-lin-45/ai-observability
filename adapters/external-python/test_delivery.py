
"""Offline checks use the whole client with a real SQLite ledger and replace network I/O."""

from dataclasses import replace
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from threading import Barrier
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit
from uuid import UUID

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from delivery import (Client, GateError, Grant, LoopbackHTTP, MAX_BATCH, MAX_RECORDS, MAX_RESPONSE,
                      Point, RECEIPT_PATH, SEND_PATH, Scope)
from if15_wire import classify, digest, json_bytes, parse_json


NOW = 1798128582811000000
WRITER = "synthetic-writer-token"
READER = "synthetic-reader-session"
SYNTHETIC = Scope("tenant-a", "m1-a", "app-a", "m1a", "part-a", UUID(int=23), 1,
                  1, UUID(int=104), 20335, 20330, "sender-a", "viewer-a", ("model-a",))


def point(position=1, **changes):
    return replace(Point(position, position, 1, UUID(int=1000 + position),
                         NOW - 10**9, NOW, "input", "model-a", 11), **changes)


class Network:
    def __init__(self):
        self.requests = []
        self.rows = {}
        self.response = (200, b"{}")
        self.query_error = None
        self.post_hook = None
        self.query_hook = None
        self.on_post = None

    def io(self, port, method, target, headers, body):
        self.requests.append((port, method, target, headers, body))
        if method == "POST":
            if self.post_hook:
                self.post_hook()
            if self.on_post:
                self.on_post()
            if isinstance(self.response, BaseException):
                raise self.response
            return self.response
        if self.query_hook:
            self.query_hook()
        if self.query_error is not None:
            return self.query_error
        event, = parse_qs(urlsplit(target).query)["event"]
        return 200, json_bytes({"data": self.rows.get(event, [])})

    @property
    def posts(self):
        return [r for r in self.requests if r[1] == "POST"]


class Offline(unittest.TestCase):
    def setUp(self):
        self.temp = TemporaryDirectory(prefix="if15-", dir=HERE)
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)
        self.net = Network()
        self.grant = Grant(SYNTHETIC, WRITER, READER)

    def open(self, create=True, scope=SYNTHETIC, **options):
        return Client(scope, self.directory, lambda: self.grant, enabled=True, create=create,
                      exchange=self.net.io, **options)

    def rows(self, client):
        return client.snapshot()["positions"]

    def receipt(self, row, **changes):
        return dict(dict(receipt_id=row["seq"], producer=SYNTHETIC.producer, event_id=row["event"],
                         point_no=0, source_version=row["version"], seq_no=row["seq"],
                         outcome="COMMITTED", reason="", revision=row["seq"],
                         digest=row["platform_sha"]), **changes)

    def stage_send(self, client, *points, encoding="json"):
        events = client.prepare(points, encoding)
        client.send(points, encoding)
        return events

    def test_disabled_and_unknown_scope_before_first_file(self):
        with self.assertRaisesRegex(GateError, "DISABLED"):
            Client(None, self.directory, None, create=True)
        for changes in ({"system": "other"}, {"origin": UUID(int=0)}, {"lease_epoch": True},
                        {"send_port": 80}, {"reader": SYNTHETIC.writer}, {"app": "sk-promptsentinel"}):
            with self.subTest(changes=changes), self.assertRaises(GateError):
                self.open(scope=replace(SYNTHETIC, **changes))
        self.assertEqual(list(self.directory.iterdir()), [])
        self.assertEqual(self.net.requests, [])

    def test_role_credentials_are_separate_and_memory_only(self):
        for secret in (WRITER, "cookie\r\nAuthorization: injected"):
            self.grant = Grant(SYNTHETIC, WRITER, secret)
            with self.assertRaisesRegex(GateError, "AUTH_CREDENTIALS"):
                self.open()
        self.assertEqual(list(self.directory.iterdir()), [])
        self.assertNotIn(WRITER, repr(self.grant))

    def test_prepare_validates_whole_batch_before_write_and_io(self):
        client = self.open()
        bad = (point(2, value=-1), point(2, value=10_000_000), point(2, direction="other"),
               point(2, model="raw-prompt"), point(2, start_ns=NOW), point(2, sequence=True),
               point(2, source_version=0), point(2, request="prompt"), point(MAX_RECORDS + 1),
               replace(point(1), sequence=2))
        for item in bad:
            with self.subTest(item=item), self.assertRaises(GateError):
                client.prepare((point(), item), "json")
        with self.assertRaisesRegex(GateError, "BATCH_LIMIT"):
            client.prepare(tuple(point(i) for i in range(1, MAX_BATCH + 2)), "json")
        with self.assertRaisesRegex(GateError, "ENCODING"):
            client.prepare((point(),), "draw")
        self.assertEqual(self.rows(client), [])
        self.assertEqual(self.net.requests, [])

    def test_json_same_path_three_states_and_restart(self):
        client = self.open()
        event, = client.prepare((point(),), "json")
        before = client.snapshot()
        self.assertEqual((before["scan"], before["confirmed"]), (1, 0))
        self.assertEqual(before["positions"][0]["state"], "PREPARED")
        pending_at_io = []
        self.net.post_hook = lambda: pending_at_io.append(client.snapshot())
        self.assertEqual(client.send((point(),), "json"), ("UNKEYED", 0, False))
        self.assertEqual(pending_at_io[0]["positions"][0]["transport"], "IN_FLIGHT")
        self.assertEqual(pending_at_io[0]["positions"][0]["state"], "PENDING")
        restarted = self.open(create=False)
        between = restarted.snapshot()
        self.assertEqual(between["confirmed"], 0)
        self.assertEqual(between["positions"][0]["transport"], "UNKEYED")
        self.assertEqual(restarted.reconcile(), 0)
        row, = self.rows(restarted)
        self.net.rows[event] = [self.receipt(row)]
        self.assertEqual(restarted.reconcile(), 1)
        self.assertEqual(self.open(create=False).snapshot()["confirmed"], 1)
        self.assertEqual(restarted.reconcile(), 1)
        self.assertEqual(len(self.net.posts), 1)

    def test_proto_same_path_separate_routes_and_exact_wire_hash(self):
        client = self.open()
        self.net.response = (200, b"\x0a\x00")
        event, = self.stage_send(client, point(), encoding="proto")
        preflight, posted = self.net.requests
        query = parse_qs(urlsplit(preflight[2]).query)
        self.assertEqual((preflight[0], urlsplit(preflight[2]).path, preflight[3], preflight[4]),
                         (SYNTHETIC.read_port, RECEIPT_PATH,
                          {"Cookie": "OBSSESSION=" + READER, "Accept": "application/json"}, None))
        self.assertEqual(query, dict(system=["m1-a"], producer=["m1a"], event=[event]))
        self.assertEqual((posted[0], posted[2], posted[3]),
                         (SYNTHETIC.send_port, SEND_PATH, {"Authorization": "Bearer " + WRITER,
                          "Content-Type": "application/x-protobuf", "Accept": "application/x-protobuf"}))
        row, = self.rows(client)
        self.assertEqual(row["wire_sha"], digest(posted[4]))
        self.assertNotEqual(row["wire_sha"], row["platform_sha"])
        self.assertEqual(client.snapshot()["confirmed"], 0)
        self.net.rows[event] = [self.receipt(row)]
        self.assertEqual(client.reconcile(), 1)

    def test_default_http_client_through_real_routes_with_only_socket_replaced(self):
        network = self.net
        self.net.response = (200, b"\x0a\x00")
        outer = self

        class Response:
            def __init__(self, status, raw):
                self.status, self.raw = status, raw

            def __enter__(self):
                return self

            def __exit__(self, *_):
                pass

            def read(self, limit):
                outer.assertEqual(limit, MAX_RESPONSE + 1)
                return self.raw[:limit]

        class Connection:
            def __init__(self, host, port, timeout):
                outer.assertEqual((host, timeout), ("127.0.0.1", 8))
                self.port = port

            def request(self, method, target, body=None, headers=None):
                self.response = Response(*network.io(self.port, method, target, headers, body))

            def getresponse(self):
                return self.response

            def close(self):
                pass

        with patch("delivery.http.client.HTTPConnection", Connection):
            client = Client(SYNTHETIC, self.directory, lambda: self.grant, enabled=True, create=True)
            event, = self.stage_send(client, point(), encoding="proto")
            self.assertEqual(client.snapshot()["confirmed"], 0)
            row, = self.rows(client)
            self.net.rows[event] = [self.receipt(row)]
            self.assertEqual(client.reconcile(), 1)
        self.assertEqual([(req[0], req[1]) for req in self.net.requests],
                         [(20330, "GET"), (20335, "POST"), (20330, "GET")])

    def test_content_change_and_rebatch_reject_before_send(self):
        client = self.open()
        client.prepare((point(), point(2)), "json")
        for changes in ({"value": 12}, {"source_version": 2}, {"request": UUID(int=2054)},
                        {"sequence": 9}, {"start_ns": NOW - 2 * 10**9}):
            with self.subTest(changes=changes), self.assertRaisesRegex(GateError, "SOURCE_POSITION_CONFLICT"):
                client.prepare((point(1, **changes), point(2)), "json")
        with self.assertRaisesRegex(GateError, "BATCH_CHANGED"):
            client.send((point(2), point()), "json")
        with self.assertRaisesRegex(GateError, "BATCH_CHANGED"):
            client.send((point(), point(2)), "proto")
        with self.assertRaisesRegex(GateError, "UNPREPARED"):
            client.send((point(3),), "json")
        self.assertEqual(self.net.requests, [])

    def test_sequence_reuse_rolls_back_entire_prepare(self):
        client = self.open()
        client.prepare((point(),), "json")
        with self.assertRaisesRegex(GateError, "SOURCE_SEQUENCE_REUSE"):
            client.prepare((point(2), point(3, sequence=1)), "json")
        self.assertEqual([row["position"] for row in self.rows(client)], [1])
        self.assertEqual(client.snapshot()["scan"], 1)

    def test_pending_batch_never_reposted_after_partial_timeout_or_unknown(self):
        responses = ((200, b'{"partialSuccess":{"rejectedDataPoints":"1"}}'),
                     (200, b"\x0a\x02\x08\x01"), TimeoutError(), ConnectionResetError(), (503, b""))
        expected = ("PARTIAL", "PARTIAL", "TIMEOUT", "TRANSPORT_UNKNOWN", "HTTP_OTHER")
        client = self.open()
        for pos, (response, result) in enumerate(zip(responses, expected, strict=True), 1):
            self.net.response = response
            mode = "proto" if pos == 2 else "json"
            self.stage_send(client, point(pos), encoding=mode)
            saved = self.open(create=False)
            self.assertEqual(self.rows(saved)[-1]["transport"], result)
            self.assertEqual(saved.snapshot()["confirmed"], 0)
            saved.prepare((point(pos),), mode)
            with self.assertRaisesRegex(GateError, "ALREADY_ATTEMPTED"):
                saved.send((point(pos),), mode)
        self.assertEqual(len(self.net.posts), len(responses))

    def test_zero_rejected_warning_retained_without_text_or_wire(self):
        client = self.open()
        marker = b"DO-NOT-PERSIST-WARN-TEXT"
        warning_body = b'{"partialSuccess":{"rejectedDataPoints":"0","errorMessage":"' + marker + b'"}}'
        self.net.response = (200, warning_body)
        self.stage_send(client, point())
        self.net.response = (200, b"\x0a" + bytes([2 + len(marker), 0x12, len(marker)]) + marker)
        self.stage_send(client, point(2), encoding="proto")
        for row in self.rows(client):
            self.assertEqual((row["transport"], row["rejected"], row["warning"]), ("WARNING", 0, 1))
        raw = (self.directory / "if15.sqlite3").read_bytes()
        for secret in (marker, WRITER.encode(), READER.encode(), self.net.posts[0][4], self.net.posts[1][4]):
            self.assertNotIn(secret, raw)
        self.assertEqual(client.snapshot()["confirmed"], 0)

    def test_reverse_receipt_only_advances_after_same_hole_fills(self):
        client = self.open()
        first, second = self.stage_send(client, point(), point(2))
        row1, row2 = self.rows(client)
        self.net.rows[second] = [self.receipt(row2)]
        self.assertEqual(client.reconcile(), 0)
        self.assertEqual(self.rows(client)[1]["observation"], "COMMITTED")
        self.net.rows[first] = [self.receipt(row1)]
        self.net.rows[second] = []
        self.assertEqual(client.reconcile(), 1)
        self.net.rows[second] = [self.receipt(row2)]
        self.assertEqual(client.reconcile(), 2)
        self.assertEqual(len(self.net.posts), 1)

    def test_unscanned_gap_and_prepared_only_never_confirm(self):
        client = self.open()
        later, = self.stage_send(client, point(2))
        first, = client.prepare((point(),), "json")
        row1, row2 = self.rows(client)
        self.net.rows[later] = [self.receipt(row2)]
        self.net.rows[first] = [self.receipt(row1)]
        self.assertEqual(client.reconcile(), 0)
        self.assertEqual(self.rows(client)[0]["state"], "PREPARED")
        with self.assertRaisesRegex(GateError, "PRIOR_RECEIPT"):
            client.send((point(),), "json")
        self.assertEqual(len(self.net.posts), 1)

    def test_prior_receipt_preflight_does_not_claim_or_send(self):
        client = self.open()
        event, = client.prepare((point(),), "json")
        self.net.rows[event] = [self.receipt(self.rows(client)[0])]
        with self.assertRaisesRegex(GateError, "PRIOR_RECEIPT"):
            client.send((point(),), "json")
        self.assertEqual(self.rows(client)[0]["state"], "PREPARED")
        self.assertEqual(self.net.posts, [])

    def test_wrong_receipt_identity_and_content_block(self):
        client = self.open()
        event, = self.stage_send(client, point())
        row, = self.rows(client)
        wrong = ({"producer": "other"}, {"event_id": "other"}, {"source_version": 2},
                 {"point_no": 1}, {"point_no": False}, {"seq_no": 2}, {"receipt_id": 0},
                 {"digest": row["wire_sha"]}, {"digest": "f" * 64}, {"revision": 0},
                 {"domain_key": "m1-b"}, {"reason": "unexpected"}, {"outcome": "STAGED"})
        for change in wrong:
            with self.subTest(change=change):
                self.net.rows[event] = [self.receipt(row, **change)]
                self.assertEqual(client.reconcile(), 0)
        self.assertEqual(len(self.net.posts), 1)

    def test_duplicate_requires_independent_matching_commit_and_revision(self):
        client = self.open()
        event, = self.stage_send(client, point())
        row, = self.rows(client)
        commit = self.receipt(row)
        dup = self.receipt(row, receipt_id=2, outcome="DUPLICATE")
        for history in ([dup], [commit, dict(dup, revision=2)], [commit, dict(dup, receipt_id=1)],
                        [commit, dict(dup, digest="e" * 64)]):
            with self.subTest(history=history):
                self.net.rows[event] = history
                self.assertEqual(client.reconcile(), 0)
        self.net.rows[event] = [commit, dup]
        self.assertEqual(client.reconcile(), 1)
        self.assertEqual(self.rows(client)[0]["observation"], "DUPLICATE_MATCHED")
        self.assertEqual(client.reconcile(), 1)

    def test_conflict_or_rejection_keeps_contiguous_position(self):
        client = self.open()
        first, second, third = self.stage_send(client, point(), point(2), point(3))
        first_row, second_row, third_row = self.rows(client)
        self.net.rows[second] = [self.receipt(second_row)]
        self.net.rows[first] = [self.receipt(first_row, outcome="REJECTED", reason="synthetic-reason")]
        self.net.rows[third] = [self.receipt(third_row),
                                self.receipt(third_row, receipt_id=9, outcome="CONFLICT")]
        self.assertEqual(client.reconcile(), 0)
        self.assertEqual([(row["state"], row["observation"]) for row in self.rows(client)],
                         [("QUARANTINED", "REJECTED"), ("PENDING", "COMMITTED"),
                          ("QUARANTINED", "CONFLICT")])
        self.assertEqual([row["receipt_id"] for row in self.rows(client)], [1, 2, 9])
        self.net.rows[first] = [self.receipt(first_row)]
        self.assertEqual(client.reconcile(), 0)

    def test_stage_capacity_failure_precedes_post_and_persists_no_new_point(self):
        client = self.open()
        client.prepare((point(3),), "json")
        with patch("delivery.MAX_RECORDS", 1), self.assertRaisesRegex(GateError, "STATE_CAPACITY"):
            client.prepare((point(),), "json")
        self.assertEqual([row["position"] for row in self.rows(client)], [3])
        self.assertEqual(self.net.requests, [])

    def test_platform_authorization_loss_retires_lease(self):
        client = self.open()
        self.stage_send(client, point())
        self.net.query_error = (403, b'{"data":[]}')
        with self.assertRaisesRegex(GateError, "QUERY_DENIED"):
            client.reconcile()
        self.assertEqual((client.snapshot()["confirmed"], client.snapshot()["revoked"]), (0, 1))
        self.net.query_error = None
        with self.assertRaisesRegex(GateError, "LEASE_REVOKED"):
            self.open(create=False)

    def test_write_denial_retires_lease(self):
        client = self.open()
        self.net.response = (401, b"ignored")
        self.stage_send(client, point())
        self.assertEqual(client.snapshot()["revoked"], 1)
        self.assertEqual(self.rows(client)[0]["transport"], "DENIED")
        with self.assertRaisesRegex(GateError, "LEASE_REVOKED"):
            client.reconcile()

    def test_authority_lost_during_read_cannot_advance(self):
        client = self.open()
        event, = self.stage_send(client, point())
        self.net.rows[event] = [self.receipt(self.rows(client)[0])]
        self.net.query_hook = lambda: setattr(self, "grant", None)
        with self.assertRaisesRegex(GateError, "AUTH_SCOPE"):
            client.reconcile()
        self.assertEqual(client.snapshot()["confirmed"], 0)

    def test_local_revocation_during_read_cannot_advance(self):
        client = self.open()
        event, = self.stage_send(client, point())
        self.net.rows[event] = [self.receipt(self.rows(client)[0])]
        self.net.query_hook = client.revoke
        with self.assertRaisesRegex(GateError, "LEASE_REVOKED"):
            client.reconcile()
        self.assertEqual((client.snapshot()["confirmed"], client.snapshot()["revoked"]), (0, 1))

    def test_preflight_denial_before_post(self):
        client = self.open()
        client.prepare((point(),), "json")
        self.net.query_error = (401, b"")
        with self.assertRaisesRegex(GateError, "QUERY_DENIED"):
            client.send((point(),), "json")
        self.assertEqual(self.rows(client)[0]["state"], "PREPARED")
        self.assertEqual(self.net.posts, [])

    def test_reopen_wrong_domain_partition_generation_or_endpoint(self):
        client = self.open()
        client.prepare((point(),), "json")
        for change in ({"tenant": "tenant-b"}, {"system": "m1-b"}, {"app": "app-b"},
                       {"partition": "part-b"}, {"source_epoch": 2}, {"lease_epoch": 2},
                       {"platform_instance": UUID(int=199)}, {"read_port": 20331},
                       {"origin": UUID(int=78)}, {"reader": "viewer-b"}):
            with self.subTest(change=change):
                scope = replace(SYNTHETIC, **change)
                self.grant = Grant(scope, WRITER, READER)
                with self.assertRaisesRegex(GateError, "STATE_SCOPE"):
                    self.open(create=False, scope=scope)
        self.assertEqual(self.net.requests, [])
        self.assertEqual(client.snapshot()["confirmed"], 0)

    def test_crash_after_post_claim_is_recoverable_by_readback(self):
        class Crash(BaseException):
            pass

        client = self.open()
        event, = client.prepare((point(),), "json")
        self.net.response = Crash()
        with self.assertRaises(Crash):
            client.send((point(),), "json")
        recovered = self.open(create=False)
        row, = self.rows(recovered)
        self.assertEqual((row["state"], row["transport"]), ("PENDING", "IN_FLIGHT"))
        with self.assertRaisesRegex(GateError, "ALREADY_ATTEMPTED"):
            recovered.send((point(),), "json")
        self.assertEqual(recovered.reconcile(), 0)
        self.net.rows[event] = [self.receipt(row)]
        self.assertEqual(recovered.reconcile(), 1)
        self.assertEqual(len(self.net.posts), 1)

    def test_process_exit_after_claim_preserves_recovery(self):
        client = self.open()
        event, = client.prepare((point(),), "json")
        process = subprocess.run([sys.executable, "-B", "-I", "-S", "-X", "utf8",
                                  str(Path(__file__).resolve()), "--crash-child", str(self.directory)],
                                 capture_output=True, timeout=20)
        self.assertEqual((process.returncode, process.stdout, process.stderr), (47, b"", b""))
        recovered = self.open(create=False)
        row, = self.rows(recovered)
        self.assertEqual((row["state"], row["transport"]), ("PENDING", "IN_FLIGHT"))
        with self.assertRaisesRegex(GateError, "ALREADY_ATTEMPTED"):
            recovered.send((point(),), "json")
        self.net.rows[event] = [self.receipt(row)]
        self.assertEqual(recovered.reconcile(), 1)

    def test_competing_senders_claim_one_post(self):
        client = self.open()
        client.prepare((point(),), "json")
        other = self.open(create=False)
        barrier = Barrier(2, timeout=5)
        self.net.query_hook = lambda: barrier.wait()

        def send(worker):
            try:
                return worker.send((point(),), "json")[0]
            except GateError as rejected:
                return str(rejected)

        with ThreadPoolExecutor(max_workers=2) as group:
            outcomes = tuple(group.map(send, (client, other)))
        self.assertCountEqual(outcomes, ("UNKEYED", "ALREADY_ATTEMPTED"))
        self.assertEqual(len(self.net.posts), 1)

    def test_state_exists_and_foreign_file_preservation(self):
        client = self.open()
        with self.assertRaisesRegex(GateError, "STATE_EXISTS"):
            self.open()
        other = self.directory / "if15.sqlite3-journal"
        other.mkdir()
        with self.assertRaisesRegex(GateError, "STATE_FILE_UNSAFE"):
            client.prepare((point(),), "json")

    def test_invalid_readback_and_redirect_leave_record_pending(self):
        client = self.open()
        self.stage_send(client, point())
        for bad in ((302, b""), (200, b'{"data":[],"code":500}'),
                    (200, b'{"data":[],"data":[]}'), (200, b'{' * (MAX_RESPONSE + 1))):
            with self.subTest(status=bad[0], length=len(bad[1])), self.assertRaises(GateError):
                self.net.query_error = bad
                client.reconcile()
        self.assertEqual(client.snapshot()["confirmed"], 0)
        self.assertEqual(len(self.net.posts), 1)

    def test_limits_fail_closed_and_no_redirect_proxy_or_extra_paths(self):
        with patch("delivery.http.client.HTTPConnection") as opening:
            connection = opening.return_value
            response = connection.getresponse.return_value.__enter__.return_value
            response.status = 307
            http = LoopbackHTTP()
            with patch.dict("os.environ", {"HTTP_PROXY": "http://elsewhere.invalid:9"}):
                self.assertEqual(http.request(20335, "POST", SEND_PATH,
                                              {"Authorization": "Bearer " + WRITER}, b"data"),
                                 (307, b""))
            opening.assert_called_once_with("127.0.0.1", 20335, timeout=8)
            connection.request.assert_called_once()
            connection.close.assert_called_once()
            response.read.assert_not_called()
            with self.assertRaisesRegex(GateError, "ROUTE_POLICY"):
                http.request(20335, "POST", "http://elsewhere.invalid/v1/metrics", {}, b"")
            self.assertEqual(opening.call_count, 1)

    def test_direct_json_is_only_unkeyed_accounting(self):
        direct = dict(code=0, message="ok", data=dict(parsed=2, accepted=1, quarantined=0))
        self.assertEqual(classify(200, json_bytes(direct), "json", 2), ("PARTIAL", 1, False))
        direct["code"] = 500
        self.assertEqual(classify(200, json_bytes(direct), "json", 2)[0], "INVALID_SUMMARY")
        malformed = (b"\x0a\x06\x08\x01", b"\x0a\x02\x08\x02", b"\x0a\x02\x12\xff",
                     b"\x0a\x00\x0a\x00")
        for body in malformed:
            self.assertEqual(classify(200, body, "proto", 1)[0], "INVALID_SUMMARY")

    def test_zero_count_is_not_omitted_from_json(self):
        client = self.open()
        self.stage_send(client, point(value=0))
        payload = parse_json(self.net.posts[-1][4])
        self.assertEqual(payload["resourceMetrics"][0]["scopeMetrics"][0]["metrics"][0]
                         ["sum"]["dataPoints"][0]["asInt"], "0")


if __name__ == "__main__":
    if sys.argv[1:2] == ["--crash-child"]:
        def crash_at_post(port, method, target, headers, body):
            if method == "POST":
                os._exit(47)
            return 200, b'{"data":[]}'

        Client(SYNTHETIC, Path(sys.argv[2]), lambda: Grant(SYNTHETIC, WRITER, READER),
               enabled=True, exchange=crash_at_post).send((point(),), "json")
        raise SystemExit(2)
    unittest.main()
