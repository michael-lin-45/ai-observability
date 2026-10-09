"""Loopback-only, read-only Studio fixture/DSL, independent of LLM and bank services.

Not a bank receipt, reliable session event producer or Studio production profile.
"""
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit


def fixture_base(url):
    parsed = urlsplit(url)
    if (parsed.scheme != "http" or parsed.hostname != "127.0.0.1"
            or parsed.username or parsed.password or parsed.path or parsed.query or parsed.fragment
            or not parsed.port or parsed.port < 1024 or parsed.port in (3000, 5173, 8000, 8080, 9090)):
        raise ValueError("Use an explicit unused loopback fixture port, without credentials or path")
    return url


def constant(value, kind="string"):
    return {"type": "constant", "content": value, "schema": {"type": kind}}


def ref(node, field):
    return {"type": "ref", "content": [node, field], "extra": {"index": 0}}


def node(nid, kind, title, **data):
    return {"id": nid, "type": kind, "meta": {"position": {"x": 100, "y": 100}},
            "data": {"title": title, **data}}


def http_node(base, nid, operation):
    return node(nid, "20", "readonly_" + operation,
                inputs={"inputParameters": {}, "method": constant("POST"), "httpRequestParam": {
                    "url": constant(base + "/" + operation), "method": "POST", "headers": {}, "queryParams": {},
                    "body": {"contentType": "application/json", "content": json.dumps({"operation": operation})},
                    "auth": {"authType": "none"},
                    "response": {"responseFormat": "json", "successStatusCodes": [200], "failureStatusCodes": [401, 503], "responseMode": "full"},
                    "advanced": {"followRedirects": False, "ignoreSslIssues": False, "timeout": 1,
                                 "retry": {"enabled": False}, "rateLimit": {"enabled": False}}
                }},
                outputs={"type": "object", "properties": {
                    "error_code": {"type": "integer"}, "error_msg": {"type": "string"}, "data": {"type": "object"}},
                    "required": ["error_code", "error_msg", "data"]},
                exceptionConfig={"retryTimes": 0, "timeoutSeconds": 3, "processType": "break", "executeStep": {}})


def make_workflow(base_url, branch=False):
    base = fixture_base(base_url)
    start = node("start_probe", "1", "start", outputs={"type": "object", "properties": {"amount": {"type": "number"}}, "required": ["amount"]})
    end = node("end_probe", "2", "end", inputs={"inputParameters": {}, "content": {"type": "template", "content": "TRACK_A_TERMINAL"}, "streaming": False})
    balance = http_node(base, "http_balance", "balance")
    nodes = [start, balance, end]
    edges = [{"sourceNodeID": start["id"], "targetNodeID": balance["id"]}, {"sourceNodeID": balance["id"], "targetNodeID": end["id"]}]
    if branch:
        conditions = lambda operator: [{"operator": operator, "left": ref(start["id"], "amount"), "right": constant(50000, "number")}]
        switch = node("if_probe", "4", "amount_readonly_condition", branches=[
            {"branchId": "review_port", "logic": 2, "conditions": conditions("gte")},
            {"branchId": "balance_port", "logic": 2, "conditions": conditions("lt")}])
        review = http_node(base, "http_review", "review")
        nodes = [start, switch, balance, review, end]
        edges = [{"sourceNodeID": start["id"], "targetNodeID": switch["id"]}]
        for port, http in (("review_port", review), ("balance_port", balance)):
            edges.extend([{"sourceNodeID": switch["id"], "sourcePortID": port, "targetNodeID": http["id"]},
                          {"sourceNodeID": http["id"], "targetNodeID": end["id"]}])
    return {"name": "studio_track_a_branch_v3" if branch else "studio_track_a_balance_v3",
            "desc": "No LLM; loopback synthetic read-only fixture; not a financial receipt",
            "url": "http://127.0.0.1/track-a-placeholder", "icon_uri": "", "schema": {"nodes": nodes, "edges": edges}}


class FixtureServer(ThreadingHTTPServer):
    daemon_threads = True
    block_on_close = False

    def __init__(self, port):
        super().__init__(("127.0.0.1", port), Handler)
        self.records = []
        self.record_lock = threading.Lock()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        if length > 4096:
            self.send_error(413)
            return
        try:
            body = json.loads(self.rfile.read(length) or b"{}")
        except (ValueError, UnicodeDecodeError):
            self.send_error(400)
            return
        with self.server.record_lock:
            self.server.records.append({"path": self.path, "method": "POST", "operation": body.get("operation"), "at_ns": time.time_ns()})
        status = 200
        if self.path == "/unavailable":
            status = 503
        elif self.path == "/unauthorized":
            status = 401
        elif self.path == "/slow":
            time.sleep(2)
        elif self.path not in ("/balance", "/review"):
            status = 404
        result = {"outcome": "NEED_REVIEW" if self.path == "/review" else "READ_ONLY_OK",
                  "operation": self.path[1:], "transaction_executed": False, "synthetic": True}
        if status != 200:
            result["outcome"] = "FAILED"
            result["reason_code"] = "LOCAL_FIXTURE_HTTP_" + str(status)
        data = json.dumps(result).encode()
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass  # Intentional timeout/disconnect scenario, not a workflow success.


def start_fixture(port=0):
    server = FixtureServer(port)
    threading.Thread(target=server.serve_forever, daemon=True, name="studio-readonly-fixture").start()
    return server
