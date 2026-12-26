"""Isolated PLT-TC-023/025 response fixture. Never fabricates a durable receipt."""
import http.client
import http.server
import json
from random import Random
import threading
import subprocess


def wire(classpath, mode, body):
    return subprocess.check_output(['java', '-cp', classpath, 'ReceiptWire', mode], input=body)


def classify(status, raw, classpath=None):
    if status in (429, 503):
        return 'backoff'
    if status == 400:
        return 'permanent'
    if status == 409:
        return 'conflict'
    if status != 200:
        return 'unknown'
    if classpath:
        raw = wire(classpath, 'read', raw)
    body = json.loads(raw)
    if 'code' in body:
        if body['code'] != 0:
            return 'business_error'
        data = body['data']
        return 'partial' if data['accepted'] < data['parsed'] else 'unkeyed'
    detail = body.get('partialSuccess')
    if detail is None:
        return 'unkeyed'
    return 'partial' if int(detail.get('rejectedDataPoints', 0)) else 'warning'


def exercise(forward, batch, classpath, port=20174):
    """The only positive data path calls the real isolated receiver supplied by the runner."""
    warning = wire(classpath, 'write', b'{"partialSuccess":{"errorMessage":"fixture"}}')
    partial = wire(classpath, 'write', b'{"partialSuccess":{"rejectedDataPoints":"1"}}')
    cases = {
        'recover': [(429, b''), (503, b''), None],
        'permanent': [(400, b'')], 'conflict': [(409, b'')],
        'business_error': [(200, b'{"code":17}')],
        'partial': [(200, b'{"partialSuccess":{"rejectedDataPoints":"1"}}')],
        'warning': [(200, b'{"partialSuccess":{"errorMessage":"fixture"}}')],
        'warning_proto': [(200, warning)],
        'partial_proto': [(200, partial)],
        'unkeyed': [(200, b'{}')], 'exhausted': [(503, b'')] * 7,
    }
    received, sent = [], []
    rng = Random(12)

    class Relay(http.server.BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            key = self.path[1:]
            received.append((key, int(self.headers['X-Test-Time-Ms'])))
            raw = self.rfile.read(int(self.headers['Content-Length']))
            reply = cases[key].pop(0)
            status, body = forward(raw) if reply is None else reply
            self.send_response(status)
            if status == 429:
                self.send_header('Retry-After', '75')
            self.end_headers()
            self.wfile.write(body)

    with http.server.HTTPServer(('127.0.0.1', port), Relay) as server:
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            for case in cases:
                virtual_ms = 0
                for retry in range(7):
                    conn = http.client.HTTPConnection('127.0.0.1', port, timeout=30)
                    try:
                        conn.request('POST', '/' + case, batch, {'X-Test-Time-Ms': str(virtual_ms)})
                        res = conn.getresponse()
                        result = classify(res.status, res.read(), classpath if case.endswith('_proto') else None)
                        sent.append((case, virtual_ms, res.status, result))
                        if result != 'backoff':
                            break
                        floor = int(res.getheader('Retry-After', '0')) * 1000
                        virtual_ms += max(floor, rng.randint(0, min(60000, 1000 << retry)))
                    finally:
                        conn.close()
                assert not cases[case]
                expected = {'recover': 'unkeyed', 'exhausted': 'backoff'}.get(case, case.split('_proto')[0])
                assert result == expected
            assert received == [v[:2] for v in sent]
            assert received[1][1] >= 75000
            return {'sender': sent, 'receiver': received}
        finally:
            server.shutdown()
            thread.join()
