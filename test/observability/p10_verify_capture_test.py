import json
import os
import sqlite3
import sys
import tempfile
import threading
import unittest
from contextlib import closing
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts" / "observability"))
from p10_verify_capture import CAPTURE_SCHEMA_V1, CAPTURE_SCHEMA_V2, checks, verify
from p10_capture_business import (
    BACKENDS, FIXTURE, MESSAGES, canonical, capture, fixture_bindings, listener_snapshot, sha256,
)
from p10_pl_evidence import WindowInputs, build_stack, collect_channels, load_capture_receipt


class CaptureTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.receipt = Path(temp.name) / "pl-capture-receipt.json"
        self.entries = {}
        for name, filename, session, expected in checks("probe"):
            if filename.endswith(".sse"):
                ids = dict(session_id=session, turn_id="turn", request_id="request", trace_id="trace")
                frames = [
                    dict(type="CHUNK", content="已完成", **ids),
                    dict(type="COMPLETE", terminal=True, streamingComplete=True, outcome="completed", **ids),
                ]
                raw = "".join(f"data:{json.dumps(frame, ensure_ascii=False)}\r\n\r\n" for frame in frames)
                raw += "data:[DONE]\r\n\r\n"
                endpoint = "/api/jiuwen/workflow-bank/chat"
            else:
                endpoint = "/api/bank/chat"
                body = {"status": expected, "intent": "WEALTH_RECOMMEND", "content": "answer"}
                if expected == "INTERRUPTED":
                    body.update(question="clarify", content=None)
                elif expected == "STATE":
                    endpoint, body = "/api/bank/state", {"sessionId": session}
                elif expected == "READY":
                    endpoint, body = "/api/jiuwen/workflow-bank/runtime-info", {"ready": True}
                raw = json.dumps(body)
            query = f"?sessionId={session}" if session else ""
            self.entries[name] = dict(name=name, file=filename, status=200, ok=expected != "INTERRUPTED",
                                      url=f"http://127.0.0.1:8080{endpoint}{query}")
            self.replace(name, raw)

    def replace(self, name, text):
        entry = self.entries[name]
        raw = text.encode("utf-8")
        self.receipt.with_name(entry["file"]).write_bytes(raw)
        entry["bytes"] = len(text.replace("\r\n", "\n").encode("utf-16-le")) // 2

    def run_check(self, *, owner_ports=None, require_v2=False):
        receipt = dict(schema=CAPTURE_SCHEMA_V1, runId="probe", verdict="FAIL",
                       captures=list(self.entries.values()))
        if owner_ports is not None:
            receipt.update(schema=CAPTURE_SCHEMA_V2, ownerPorts=owner_ports)
        self.receipt.write_text(json.dumps(receipt), encoding="utf-8")
        return verify(self.receipt, require_v2=require_v2)["verdict"]

    def prepare_v2(self):
        ports = {"legacy": 8080, "jiuwen": 18411}
        for name, entry in self.entries.items():
            raw = self.receipt.with_name(entry["file"]).read_bytes()
            entry.update(sha256=sha256(raw), bytes=len(raw))
            entry["url"] = entry["url"].replace(":8080/", f":{ports[name.split('-', 1)[0]]}/")
        return ports

    def test_v2_rejects_stripped_sha_even_when_replaced_bytes_have_same_length(self):
        ports = self.prepare_v2()
        self.assertEqual("PASS", self.run_check(owner_ports=ports, require_v2=True))
        entry = self.entries["legacy-chat-balance"]
        file = self.receipt.with_name(entry["file"])
        file.write_bytes(file.read_bytes().replace(b"answer", b"forged"))
        del entry["sha256"]
        self.assertEqual("FAIL", self.run_check(owner_ports=ports, require_v2=True))
        result = verify(self.receipt, require_v2=True)
        self.assertEqual("response SHA-256 required for v2 capture", result["items"][0]["reason"])

    def test_v2_rejects_other_stack_port_even_when_raw_bytes_match(self):
        ports = self.prepare_v2()
        entry = self.entries["legacy-chat-balance"]
        entry["url"] = entry["url"].replace(":8080/", ":18411/")
        self.assertEqual("FAIL", self.run_check(owner_ports=ports, require_v2=True))
        self.assertEqual("capture port does not match the recorded stack owner",
                         verify(self.receipt, require_v2=True)["items"][0]["reason"])

    def test_v2_rejects_duplicate_owner_ports(self):
        ports = self.prepare_v2()
        ports["jiuwen"] = ports["legacy"]
        with self.assertRaisesRegex(ValueError, "invalid distinct stack owner ports"):
            self.run_check(owner_ports=ports, require_v2=True)

    def test_v2_counts_raw_bytes_without_v1_text_normalization(self):
        ports = self.prepare_v2()
        entry = self.entries["jiuwen-chat-balance"]
        raw_size = entry["bytes"]
        text = self.receipt.with_name(entry["file"]).read_bytes().decode("utf-8")
        entry["bytes"] = len(text.replace("\r\n", "\n").encode("utf-16-le")) // 2
        self.assertNotEqual(raw_size, entry["bytes"])
        self.assertEqual("FAIL", self.run_check(owner_ports=ports, require_v2=True))
        result = verify(self.receipt, require_v2=True)
        item = next(item for item in result["items"] if item["name"] == "jiuwen-chat-balance")
        self.assertEqual("response raw byte length mismatch", item["reason"])

    def test_legacy_phase_replay_is_explicit_and_cannot_satisfy_strict_mode(self):
        self.assertEqual("PASS", self.run_check())
        historical = verify(self.receipt)
        self.assertEqual("legacy-phase-diagnostic", historical["receiptMode"])
        self.assertEqual(0, historical["declaredResponseSha256Count"])
        with self.assertRaisesRegex(ValueError, "a v2 capture receipt is required"):
            verify(self.receipt, require_v2=True)

    def test_interrupted_turns_followed_by_completed_are_valid(self):
        self.assertEqual("PASS", self.run_check())

    def test_recorded_sha_rejects_same_length_response_replacement(self):
        entry = self.entries["legacy-chat-wealth-turn3"]
        response = self.receipt.with_name(entry["file"])
        original = response.read_bytes()
        entry["sha256"] = sha256(original)
        self.assertEqual("PASS", self.run_check())

        replacement = original.replace(b'"answer"', b'"forged"')
        self.assertNotEqual(original, replacement)
        self.assertEqual(len(original), len(replacement))
        response.write_bytes(replacement)
        self.assertEqual("FAIL", self.run_check())

    def test_incomplete_final_turn_fails(self):
        self.replace("legacy-chat-wealth-turn3",
                     '{"status":"INTERRUPTED","question":"more?","intent":"WEALTH_RECOMMEND"}')
        self.assertEqual("FAIL", self.run_check())

    def test_wrong_session_fails(self):
        self.entries["legacy-chat-wealth-turn2"]["url"] += "-other"
        self.assertEqual("FAIL", self.run_check())

    def test_eof_without_terminal_fails(self):
        self.replace("jiuwen-chat-wealth", 'data:{"type":"CHUNK","content":"answer"}\n\ndata:[DONE]\n\n')
        self.assertEqual("FAIL", self.run_check())

    def test_missing_turn_is_rejected(self):
        del self.entries["legacy-chat-wealth-turn2"]
        with self.assertRaises(ValueError):
            self.run_check()

    def fixture_window(self, owners, db_records=None, catalog=None):
        root = self.receipt.parent.resolve()
        fixture_bytes = FIXTURE.read_bytes()
        fixture = json.loads(fixture_bytes)
        paths = {}
        for stack, owner in owners.items():
            dataset_path = root / f"{stack}-data" / "dataset.json"
            dataset_path.parent.mkdir()
            fields = dict(target=stack, fixtureFileSha256=sha256(fixture_bytes), fixtureBodyDigest=fixture["sha256"])
            dataset = dict(fields, schema="p10-fixture-dataset-v1", case="FE-11", fixtureId=fixture["fixtureId"],
                           fixtureVersion=fixture["version"], expectationSource="db-truth" if catalog else "fixture",
                           records=db_records or {key: fixture[key] for key in ("account", "risk", "products")})
            digest = sha256(canonical(dataset))
            dataset_path.write_bytes(canonical(dict(dataset, datasetSha256=digest)))
            receipt = dict(fields, schema="p10-load-receipt-v1", datasetSha256=digest, stackDbLoaded=False)
            if catalog:
                receipt.update(expectationSource="db-truth", catalog=catalog)
            dataset_path.with_name("load-receipt.json").write_bytes(canonical(receipt))
            paths[stack] = str(dataset_path)
            owner["envWitness"] = {"keys": [
                {"key": key, "value": value}
                for key, value in (("P10_FIXTURE_ENABLED", "true"), ("P10_FIXTURE_DATASET", str(dataset_path)),
                                   ("P10_FIXTURE_DATASET_PATH", str(dataset_path)))
            ]}
        return paths

    def db_truth_window(self, owners):
        root = self.receipt.parent.resolve()
        snapshot = root / "catalog-copy.db"
        with closing(sqlite3.connect(snapshot)) as db:
            db.executescript("""
                CREATE TABLE customer_account (account_id, account_label, balance, currency);
                INSERT INTO customer_account VALUES ('ACC_SHEN_01', 'fixture-account', 77.51, 'CNY');
                CREATE TABLE suitability_rule (customer_risk_level, fund_risk_level, result);
                INSERT INTO suitability_rule VALUES ('稳健', 'R1', 'matched'), ('稳健', 'R2', 'matched'),
                                                    ('稳健', 'R3', 'unmatched');
                CREATE TABLE fund_product (fund_code, fund_name, currency, min_amount, nav, risk_level, is_on_sale);
                INSERT INTO fund_product VALUES ('300', 'C', 'CNY', 3, 1.03, 'R2', 1),
                                                ('200', 'B', 'CNY', 2, 1.02, 'R2', 1),
                                                ('100', 'A', 'CNY', 1, 1.01, 'R1', 1),
                                                ('020', 'off-sale', 'CNY', 1, 1, 'R1', 0),
                                                ('010', 'ineligible', 'CNY', 1, 1, 'R3', 1),
                                                ('400', 'limit', 'CNY', 4, 1.04, 'R1', 1);
            """)
        fixture = json.loads(FIXTURE.read_bytes())
        records = {
            "account": dict(accountLabel="fixture-account", balance="77.51", availableBalance="77.51", currency="CNY"),
            "risk": fixture["risk"],
            "products": [
                dict(id="100", name="A", currency="CNY", minAmount="1.00", nav="1.0100", risk="R1"),
                dict(id="200", name="B", currency="CNY", minAmount="2.00", nav="1.0200", risk="R2"),
                dict(id="300", name="C", currency="CNY", minAmount="3.00", nav="1.0300", risk="R2"),
            ],
        }
        catalog = dict(dbPath=str(root / "recorded-source.db"), dbSha256=sha256(snapshot.read_bytes()),
                       customerRiskLabel="稳健", selectedIds=["100", "200", "300"])
        return self.fixture_window(owners, records, catalog), snapshot

    def test_rejects_a_different_snapshot_even_when_records_match(self):
        root = self.receipt.parent.resolve()
        owners = {"legacy": {}, "jiuwen": {}}
        datasets, snapshot = self.db_truth_window(owners)
        with closing(sqlite3.connect(snapshot)) as db:
            db.execute("PRAGMA user_version = 17")
        with self.assertRaisesRegex(ValueError, "does not bind to the private snapshot"):
            fixture_bindings(root, owners, datasets, snapshot)

    def test_rejects_two_rehashed_datasets_that_disagree_with_sqlite(self):
        root = self.receipt.parent.resolve()
        owners = {"legacy": {}, "jiuwen": {}}
        datasets, snapshot = self.db_truth_window(owners)
        for name in datasets.values():
            path = Path(name)
            dataset = json.loads(path.read_bytes())
            dataset.pop("datasetSha256")
            dataset["records"]["products"][0]["nav"] = "8.1234"
            digest = sha256(canonical(dataset))
            path.write_bytes(canonical(dict(dataset, datasetSha256=digest)))
            receipt = path.with_name("load-receipt.json")
            receipt.write_bytes(canonical(dict(json.loads(receipt.read_bytes()), datasetSha256=digest)))
        with self.assertRaisesRegex(ValueError, "does not match the DB-truth snapshot"):
            fixture_bindings(root, owners, datasets, snapshot)

    def test_pl_rejects_bound_account_drift_in_either_source_mode(self):
        root = self.receipt.parent
        fixture = json.loads(FIXTURE.read_bytes())
        fixture_sha = sha256(FIXTURE.read_bytes())
        for source, amount_field in (("fixture", "annualRatePct"), ("db-truth", "nav")):
            with self.subTest(source=source):
                records = dict(account=dict(fixture["account"], availableBalance="88888.88"),
                               risk=fixture["risk"], products=fixture["products"])
                dataset = dict(expectationSource=source, fixtureFileSha256=fixture_sha, records=records)
                inputs = WindowInputs(
                    root=root, meta={}, captures=root, captured={}, report_path=self.receipt,
                    report_sha="", values={}, account_row=("SQLite card", 77.51, "CNY"),
                    fixture_sha=fixture_sha, fixture_records=fixture,
                    product_amount=amount_field, product_records=fixture["products"],
                )
                with patch("p10_pl_evidence.bind_stack", return_value=({}, root, self.receipt, dataset, {})):
                    with self.assertRaisesRegex(ValueError, "loaded account fields disagree"):
                        build_stack("jiuwen", None, inputs)

    def test_rejects_db_truth_without_explicit_snapshot(self):
        root = self.receipt.parent.resolve()
        owners = {"legacy": {}, "jiuwen": {}}
        datasets, _ = self.db_truth_window(owners)
        with self.assertRaisesRegex(ValueError, "does not match the source fixture"):
            fixture_bindings(root, owners, datasets)

    def test_rejects_changed_fixture_even_with_consistent_dataset_digest(self):
        root = self.receipt.parent.resolve()
        owners = {"legacy": {}, "jiuwen": {}}
        paths = self.fixture_window(owners)
        path = Path(paths["jiuwen"])
        dataset = json.loads(path.read_bytes())
        dataset.pop("datasetSha256")
        dataset["records"]["products"][0]["annualRatePct"] = "0.01"
        digest = sha256(canonical(dataset))
        path.write_bytes(canonical(dict(dataset, datasetSha256=digest)))
        receipt = path.with_name("load-receipt.json")
        receipt.write_bytes(canonical(dict(json.loads(receipt.read_bytes()), datasetSha256=digest)))
        with self.assertRaisesRegex(ValueError, "does not match the source fixture"):
            fixture_bindings(root, owners, paths)

    def test_rejects_startup_path_for_the_other_stack(self):
        root = self.receipt.parent.resolve()
        owners = {"legacy": {}, "jiuwen": {}}
        paths = self.fixture_window(owners)
        owners["jiuwen"]["envWitness"]["keys"][1]["value"] = paths["legacy"]
        with self.assertRaisesRegex(ValueError, "startup witness mismatch"):
            fixture_bindings(root, owners, paths)

    @unittest.skipUnless(os.name == "nt", "Windows window ownership contract")
    def test_live_capture_observes_two_owned_http_backends(self):
        self.exercise_live_capture(False)

    @unittest.skipUnless(os.name == "nt", "Windows window ownership contract")
    def test_live_db_truth_capture_observes_two_owned_http_backends(self):
        self.exercise_live_capture(True)

    def exercise_live_capture(self, use_db_truth):
        root = self.receipt.parent.resolve()
        evidence = root / "evidence"
        evidence.mkdir()
        served = []
        responses = {
            (urlsplit(entry["url"]).path, parse_qs(urlsplit(entry["url"]).query).get("sessionId", [None])[0],
             MESSAGES.get(name)): self.receipt.with_name(entry["file"]).read_bytes()
            for name, entry in self.entries.items()
        }

        class Handler(BaseHTTPRequestHandler):
            def reply(self):
                url = urlsplit(self.path)
                session = parse_qs(url.query).get("sessionId", [None])[0]
                count = int(self.headers.get("Content-Length", 0))
                message = json.loads(self.rfile.read(count))["message"] if count else None
                key = (url.path, session, message)
                served.append(key)
                payload = responses.get(key)
                self.send_response(200 if payload is not None else 404)
                self.end_headers()
                if payload is not None:
                    self.wfile.write(payload)

            do_GET = reply
            do_POST = reply

        def start():
            server = HTTPServer(("127.0.0.1", 0), Handler)
            thread = threading.Thread(target=server.serve_forever)
            thread.start()

            def close():
                server.shutdown()
                thread.join()
                server.server_close()

            self.addCleanup(close)
            return server.server_port

        ports = [start(), start()]
        snapshot = {row["port"]: row for row in listener_snapshot(ports)}
        owners = [
            dict(name=name, ports=[port], ready=True, pid=os.getpid(), createdAt=snapshot[port]["createdAt"])
            for name, port in zip(BACKENDS.values(), ports, strict=True)
        ]
        owner_map = dict(zip(BACKENDS, owners, strict=True))
        if use_db_truth:
            datasets, snapshot_path = self.db_truth_window(owner_map)
        else:
            datasets, snapshot_path = self.fixture_window(owner_map), None
        (evidence / "owners.json").write_text(json.dumps(owners), encoding="utf-8")
        (root / "run-meta.json").write_text(json.dumps(dict(runRoot=str(root), result="READY", runId="probe",
                                                          fixtureEnabled=True, components=owners,
                                                          datasets=datasets)), encoding="utf-8")
        self.assertEqual(0, capture(root, snapshot_path))
        self.assertEqual(list(responses), served)
        result = json.loads((evidence / "business-capture" / "phase-verification.json").read_bytes())
        self.assertEqual("PASS", result["verdict"])
        self.assertEqual("PASS", result["bindingVerdict"])
        self.assertEqual("raw-bytes-and-recorded-owner-port", result["receiptMode"])
        self.assertEqual(8, result["declaredResponseSha256Count"])
        self.assertEqual(8, len(result["items"]))
        receipt_path = evidence / "business-capture" / "pl-capture-receipt.json"
        receipt = json.loads(receipt_path.read_bytes())
        self.assertEqual(CAPTURE_SCHEMA_V2, receipt["schema"])
        self.assertEqual(dict(zip(BACKENDS, ports, strict=True)), receipt["ownerPorts"])
        for entry in receipt["captures"]:
            raw = Path(entry["file"]).read_bytes()
            self.assertEqual(sha256(raw), entry["sha256"])
            self.assertEqual(len(raw), entry["bytes"])
        self.assertEqual("PASS", verify(receipt_path, require_v2=True)["verdict"])
        captures = receipt_path.parent
        schema, indexed = load_capture_receipt(root, captures, "probe", require_v2=True)
        self.assertEqual(CAPTURE_SCHEMA_V2, schema)
        self.assertEqual(8, len(indexed))

        # A larger undeclared file cannot replace the booked third turn.
        wealth_path = captures / "legacy-chat-wealth-probe-turn3.json"
        (captures / "legacy-chat-wealth-probe-decoy.json").write_bytes(b"x" * 65536)
        channels = collect_channels(captures, "legacy", "probe", indexed, None, capture_schema=schema)
        self.assertEqual(str(wealth_path), channels["chat-wealth"]["path"])
        self.assertEqual("PRESENT", channels["chat-wealth"]["status"])

        wealth = next(entry for entry in receipt["captures"] if Path(entry["file"]) == wealth_path)
        wealth["status"] = 503
        receipt_path.write_text(json.dumps(receipt), encoding="utf-8")
        self.assertEqual("FAIL", verify(receipt_path, require_v2=True)["verdict"])
        schema, indexed = load_capture_receipt(root, captures, "probe", require_v2=True)
        channels = collect_channels(captures, "legacy", "probe", indexed, None, capture_schema=schema)
        self.assertEqual("NOT_RUN", channels["chat-wealth"]["status"])
        self.assertIn("503", channels["chat-wealth"]["reason"])

        del wealth["sha256"]
        receipt_path.write_text(json.dumps(receipt), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "raw response integrity failed"):
            load_capture_receipt(root, captures, "probe", require_v2=True)
        receipt["ownerPorts"] = dict(zip(BACKENDS, ports[::-1], strict=True))
        receipt_path.write_text(json.dumps(receipt), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "ports disagree with window owners"):
            load_capture_receipt(root, captures, "probe", require_v2=True)
        binding = json.loads((evidence / "business-capture" / "fixture-binding-before.json").read_bytes())
        self.assertEqual("db-truth" if use_db_truth else "fixture", binding["expectationSource"])
        with self.assertRaises(FileExistsError):
            capture(root, snapshot_path)
        self.assertEqual(8, len(served))


if __name__ == "__main__":
    unittest.main()
