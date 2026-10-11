"""Real loopback proxy protocol tests; not native-business E2E evidence."""
import importlib.util
import json
import os
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib import request, error
from unittest.mock import patch

path = Path(__file__).parent / 'fixtures/native_event_ack_proxy.py'
spec = importlib.util.spec_from_file_location('native_ack_fixture', path)
fixture = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fixture)


class AckProxyControlTest(unittest.TestCase):
    def setUp(self):
        self.ids = set()
        owner = self

        class Backend(BaseHTTPRequestHandler):
            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
                duplicate = body['event_id'] in owner.ids
                owner.ids.add(body['event_id'])
                data = json.dumps({'code': 'SESSION_EVENT_ACCEPTED', 'data': {
                    'event_id': body['event_id'], 'ingest_status': 'DUPLICATE' if duplicate else 'ACCEPTED'}}).encode()
                self.send_response(200 if duplicate else 202)
                self.end_headers()
                self.wfile.write(data)
            def log_message(self, *_): pass

        class HeldProxy(fixture.Handler):
            fixture_hold_start_acks = True

        fixture.records.clear()
        fixture.dropped.clear()
        self.backend = ThreadingHTTPServer(('127.0.0.1', 0), Backend)
        self.proxy = ThreadingHTTPServer(('127.0.0.1', 0), HeldProxy)
        self.env = patch.dict(os.environ, {'OBS_NATIVE_PLATFORM_URL': f'http://127.0.0.1:{self.backend.server_port}'})
        self.env.start()
        self.threads = [threading.Thread(target=server.serve_forever, daemon=True) for server in (self.backend, self.proxy)]
        for thread in self.threads: thread.start()

    def tearDown(self):
        for server in (self.proxy, self.backend):
            server.shutdown()
            server.server_close()
        for thread in self.threads: thread.join(2)
        self.env.stop()

    def post(self, event_type='TURN_STARTED'):
        payload = {'event_id': 'owned-event', 'event_type': event_type, 'producer': 'owned', 'sequence': 1}
        req = request.Request(f'http://127.0.0.1:{self.proxy.server_port}/api/v1/sessions/events',
            data=json.dumps(payload).encode(), headers={'Content-Type': 'application/json'}, method='POST')
        try:
            with request.urlopen(req, timeout=3) as response: return response.status
        except error.HTTPError as failure: return failure.code

    def test_duplicate_ack_remains_held_until_actual_release(self):
        self.assertEqual(self.post(), 503)
        self.assertEqual(self.post(), 503)
        self.assertEqual([(x['backend_status'], x['source_status']) for x in fixture.records], [(202, 503), (200, 503)])
        self.assertEqual(self.ids, {'owned-event'})

    def test_release_allows_the_original_event_duplicate_ack(self):
        self.assertEqual(self.post(), 503)
        with request.urlopen(f'http://127.0.0.1:{self.proxy.server_port}/release', timeout=3) as response:
            self.assertEqual(response.status, 200)
        self.assertEqual(self.post(), 200)
        self.assertEqual(self.ids, {'owned-event'})

    def test_terminal_ack_hold_is_explicit_and_preserves_duplicate_status_until_release(self):
        base = f'http://127.0.0.1:{self.proxy.server_port}'
        with request.urlopen(base + '/hold-terminal', timeout=3) as response:
            self.assertTrue(json.load(response)['holding_terminal_acks'])
        self.assertEqual(self.post('TURN_COMPLETED'), 503)
        self.assertEqual(self.post('TURN_COMPLETED'), 503)
        self.assertEqual([(x['backend_status'], x['source_status']) for x in fixture.records], [(202, 503), (200, 503)])
        with request.urlopen(base + '/release-terminal', timeout=3) as response:
            self.assertFalse(json.load(response)['holding_terminal_acks'])
        self.assertEqual(self.post('TURN_COMPLETED'), 200)
        self.assertEqual(self.ids, {'owned-event'})


if __name__ == '__main__': unittest.main()
