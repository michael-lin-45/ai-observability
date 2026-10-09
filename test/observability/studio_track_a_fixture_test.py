import json
import unittest
import urllib.error
import urllib.request

from studio_track_a_fixture import make_workflow, start_fixture


class DslTest(unittest.TestCase):
    def test_rejects_non_loopback_userinfo_and_reserved_targets(self):
        for url in ("http://example.com:18281", "http://user@127.0.0.1:18281", "http://127.0.0.1:8080", "https://127.0.0.1:18281", "http://127.0.0.1:18281/real-bank"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                make_workflow(url)

    def test_http_is_real_component_with_wrapped_outputs(self):
        flow = make_workflow("http://127.0.0.1:18281")
        http = next(n for n in flow["schema"]["nodes"] if n["type"] == "20")
        conf = http["data"]["inputs"]["httpRequestParam"]
        self.assertEqual(conf["url"]["content"], "http://127.0.0.1:18281/balance")
        self.assertEqual(json.loads(conf["body"]["content"])["operation"], "balance")
        self.assertEqual(conf["response"]["failureStatusCodes"], [401, 503])
        self.assertFalse(conf["advanced"]["retry"]["enabled"])
        self.assertEqual(set(http["data"]["outputs"]["properties"]), {"error_code", "error_msg", "data"})

    def test_branch_ports_refs_and_semantics(self):
        canvas = make_workflow("http://127.0.0.1:18281", True)["schema"]
        ids = {n["id"] for n in canvas["nodes"]}
        switch = next(n for n in canvas["nodes"] if n["type"] == "4")
        ports = {b["branchId"] for b in switch["data"]["branches"]}
        edges = [e for e in canvas["edges"] if e["sourceNodeID"] == switch["id"]]
        self.assertEqual({e["sourcePortID"] for e in edges}, ports)
        self.assertEqual(len(edges), 2)
        urls = {n["data"]["inputs"]["httpRequestParam"]["url"]["content"] for n in canvas["nodes"] if n["type"] == "20"}
        self.assertEqual(urls, {"http://127.0.0.1:18281/balance", "http://127.0.0.1:18281/review"})
        for edge in canvas["edges"]:
            self.assertIn(edge["sourceNodeID"], ids)
            self.assertIn(edge["targetNodeID"], ids)
        self.assertEqual({n["type"] for n in canvas["nodes"]}, {"1", "2", "4", "20"})


class HttpTest(unittest.TestCase):
    def test_real_http_readonly_branch_and_error_records(self):
        server = start_fixture()
        try:
            base = "http://127.0.0.1:" + str(server.server_port)
            for route, outcome in (("balance", "READ_ONLY_OK"), ("review", "NEED_REVIEW")):
                req = urllib.request.Request(base + "/" + route, data=json.dumps({"operation": route}).encode(), headers={"Content-Type": "application/json"})
                with urllib.request.urlopen(req, timeout=3) as response:
                    data = json.load(response)
                    self.assertEqual(data["outcome"], outcome)
                    self.assertFalse(data["transaction_executed"])
            with self.assertRaises(urllib.error.HTTPError) as failure:
                urllib.request.urlopen(urllib.request.Request(base + "/unavailable", data=b"{}"), timeout=3)
            self.assertEqual(failure.exception.code, 503)
            failure.exception.close()
            self.assertEqual([r["path"] for r in server.records], ["/balance", "/review", "/unavailable"])
            self.assertEqual([r["method"] for r in server.records], ["POST"] * 3)
            with self.assertRaises(urllib.error.HTTPError) as denied:
                urllib.request.urlopen(urllib.request.Request(base + "/transfer", data=b"{}"), timeout=3)
            self.assertEqual(denied.exception.code, 404)
            denied.exception.close()
        finally:
            server.shutdown()
            server.server_close()


if __name__ == "__main__":
    unittest.main()
