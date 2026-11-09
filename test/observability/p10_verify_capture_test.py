import json
import os
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts" / "observability"))
from p10_verify_capture import checks, verify
from p10_capture_business import BACKENDS, FIXTURE, MESSAGES, canonical, capture, fixture_bindings, listener_snapshot, sha256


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

    def run_check(self):
        self.receipt.write_text(json.dumps(dict(schema="p10-pl-captures-v1", runId="probe", verdict="FAIL",
                                                captures=list(self.entries.values()))), encoding="utf-8")
        return verify(self.receipt)["verdict"]

    def test_interrupted_turns_followed_by_completed_are_valid(self):
        self.assertEqual("PASS", self.run_check())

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

    def fixture_window(self, owners):
        root = self.receipt.parent.resolve()
        fixture_bytes = FIXTURE.read_bytes()
        fixture = json.loads(fixture_bytes)
        paths = {}
        for stack, owner in owners.items():
            dataset_path = root / f"{stack}-data" / "dataset.json"
            dataset_path.parent.mkdir()
            fields = dict(target=stack, fixtureFileSha256=sha256(fixture_bytes), fixtureBodyDigest=fixture["sha256"])
            dataset = dict(fields, schema="p10-fixture-dataset-v1", case="FE-11", fixtureId=fixture["fixtureId"],
                           fixtureVersion=fixture["version"], expectationSource="fixture",
                           records={key: fixture[key] for key in ("account", "risk", "products")})
            digest = sha256(canonical(dataset))
            dataset_path.write_bytes(canonical(dict(dataset, datasetSha256=digest)))
            dataset_path.with_name("load-receipt.json").write_bytes(
                canonical(dict(fields, schema="p10-load-receipt-v1", datasetSha256=digest, stackDbLoaded=False)))
            paths[stack] = str(dataset_path)
            owner["envWitness"] = {"keys": [
                {"key": key, "value": value}
                for key, value in (("P10_FIXTURE_ENABLED", "true"), ("P10_FIXTURE_DATASET", str(dataset_path)),
                                   ("P10_FIXTURE_DATASET_PATH", str(dataset_path)))
            ]}
        return paths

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
        datasets = self.fixture_window(dict(zip(BACKENDS, owners, strict=True)))
        (evidence / "owners.json").write_text(json.dumps(owners), encoding="utf-8")
        (root / "run-meta.json").write_text(json.dumps(dict(runRoot=str(root), result="READY", runId="probe",
                                                          fixtureEnabled=True, components=owners,
                                                          datasets=datasets)), encoding="utf-8")
        self.assertEqual(0, capture(root))
        self.assertEqual(list(responses), served)
        result = json.loads((evidence / "business-capture" / "phase-verification.json").read_bytes())
        self.assertEqual("PASS", result["verdict"])
        self.assertEqual("PASS", result["bindingVerdict"])
        self.assertEqual(8, len(result["items"]))
        with self.assertRaises(FileExistsError):
            capture(root)
        self.assertEqual(8, len(served))


if __name__ == "__main__":
    unittest.main()
