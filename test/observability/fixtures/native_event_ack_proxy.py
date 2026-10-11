"""Real consumer forwarding with one lost ACK, not a fake consumer/receipt."""
import argparse
import json
import os
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib import request, error

records = []
dropped = set()
lock = threading.Lock()


class Handler(BaseHTTPRequestHandler):
    fixture_hold_start_acks = False

    def do_GET(self):
        if self.path in ('/hold-terminal', '/release-terminal'):
            with lock:
                self.server.holding_terminal_acks = self.path == '/hold-terminal'
                body = json.dumps({'holding_terminal_acks': self.server.holding_terminal_acks}).encode()
            self.reply(200, body)
            return
        if self.path == '/release':
            with lock:
                self.server.holding_start_acks = False
            self.reply(200, b'{"released":true}')
            return
        if self.path != '/evidence':
            self.send_error(404)
            return
        with lock:
            body = json.dumps({'kind': 'lost-ack-proxy', 'requests': list(records),
                'holding_terminal_acks': getattr(self.server, 'holding_terminal_acks', False),
                'holding_start_acks': getattr(self.server, 'holding_start_acks', self.fixture_hold_start_acks)}).encode()
        self.reply(200, body)

    def do_POST(self):
        if self.path != '/api/v1/sessions/events':
            self.send_error(404)
            return
        length = int(self.headers.get('Content-Length', '0'))
        if not 0 < length <= 1024 * 1024:
            self.send_error(413)
            return
        body = self.rfile.read(length)
        event = json.loads(body)
        forwarded = request.Request(os.environ['OBS_NATIVE_PLATFORM_URL'] + self.path, data=body, headers={
            'Content-Type': 'application/json',
            'Authorization': self.headers.get('Authorization', ''),
            'Idempotency-Key': self.headers.get('Idempotency-Key', ''),
        }, method='POST')
        try:
            with request.urlopen(forwarded, timeout=5) as response:
                code, ack = response.status, response.read()
        except error.HTTPError as failure:
            code, ack = failure.code, failure.read()
        except Exception:
            self.reply(503, b'{}')
            return
        key = event['event_id']
        with lock:
            held = getattr(self.server, 'holding_start_acks', self.fixture_hold_start_acks)
            lost = event['event_type'] == 'TURN_STARTED' and (
                (held and code in (200, 202)) or (code == 202 and key not in dropped))
            if getattr(self.server, 'holding_terminal_acks', False) and code in (200, 202):
                lost = lost or event['event_type'] in ('TURN_COMPLETED', 'TURN_FAILED', 'SESSION_CANCELLED')
            if lost:
                dropped.add(key)
            records.append({'event_id': key, 'event_type': event['event_type'],
                'producer': event.get('producer'), 'sequence': event.get('sequence'),
                'backend_status': code, 'source_status': 503 if lost else code})
        self.reply(503 if lost else code, b'{}' if lost else ack)

    def reply(self, code, body):
        self.send_response(code)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_):
        pass


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--port', required=True, type=int)
    parser.add_argument('--hold-start-acks', action='store_true')
    args = parser.parse_args()
    Handler.fixture_hold_start_acks = args.hold_start_acks
    ThreadingHTTPServer(('127.0.0.1', args.port), Handler).serve_forever()
