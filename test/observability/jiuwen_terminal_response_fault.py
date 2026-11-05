"""148: transport faults only, after independently observed SDK durability."""
import hashlib
import datetime
import http.client
import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from jiuwen_money_http import failure_descriptor, task_updates
from jiuwen_restricted_recovery import require
from jiuwen_sdk_terminal_store_fault import validate_snapshot
from jiuwen_shadow_first_create import strict_json


DESCRIPTOR = dict(schemaVersion='1', code='REMOTE_UNAVAILABLE', retryable=False)


def require_qualified_inputs(actual, original, roots):
    roots = [Path(p).resolve() for p in roots]
    expected = {name: value for name, value in original.items()
                if any(Path(name) == root or Path(name).is_relative_to(root) for root in roots)}
    require(bool(expected) and actual == expected, 'RESPONSE_QUALIFIED_INPUT_DRIFT')


def terminal_frame(frame, request_id, task, sid):
    require(type(frame) is dict and frame.get('jsonrpc') == '2.0'
            and type(frame.get('id')) is str and frame['id'] == request_id,
            'RESPONSE_FRAME_REQUEST_ID')
    require('error' not in frame, 'RESPONSE_UNEXPECTED_RPC_ERROR')
    result = frame.get('result', {})
    require(type(result) is dict, 'RESPONSE_RESULT_SHAPE')
    value = result.get('task', result.get('statusUpdate', result))
    state = value.get('status', {}).get('state')
    require(state not in ('TASK_STATE_COMPLETED', 'TASK_STATE_CANCELED', 'TASK_STATE_CANCELLED'),
            'RESPONSE_UNEXPECTED_BUSINESS_TERMINAL')
    if state != 'TASK_STATE_FAILED':
        return False
    require((value.get('id') or value.get('taskId')) == task
            and value.get('contextId') == sid, 'RESPONSE_FRAME_TASK_OWNER')
    descriptor = failure_descriptor(value)
    require(type(descriptor) is dict and descriptor == DESCRIPTOR
            and type(descriptor.get('retryable')) is bool, 'RESPONSE_FRAME_DESCRIPTOR')
    return True


def validate_durable(snapshot, sid, task, root_pid):
    validate_snapshot('healthy', sid, task, snapshot, root_pid)
    require(snapshot['journal']['entry']['state'] == 'ACKNOWLEDGED',
            'RESPONSE_PRIVATE_JOURNAL_NOT_ACK')
    descriptor = failure_descriptor(snapshot['task'])
    require(type(descriptor) is dict and descriptor == DESCRIPTOR
            and type(descriptor.get('retryable')) is bool,
            'RESPONSE_DURABLE_DESCRIPTOR')
    original = strict_json(snapshot['journal']['entry']['event'])['statusUpdate']
    private_descriptor = failure_descriptor(original)
    require(private_descriptor == descriptor and type(private_descriptor.get('retryable')) is bool,
            'RESPONSE_PRIVATE_DESCRIPTOR')
    returns = [x for x in snapshot['writes'] if x['phase'] == 'RETURN']
    require(len(returns) == 1, 'RESPONSE_TERMINAL_WRITE_COUNT')
    return True


def validate_client(frames, dropped, request_id, task, sid):
    terminal = [f for f in frames if terminal_frame(f, request_id, task, sid)]
    require(len(terminal) == (0 if dropped else 1), 'RESPONSE_CLIENT_TERMINAL_COUNT')
    if not dropped:
        require(len(task_updates(terminal)) == 1, 'RESPONSE_CLIENT_TASK_REQUIRED')


class ResponseRelay:
    """Single fixed route/request. Observe authority before dropping original response bytes."""
    def __init__(self, upstream_port, payload, stream, drop, observe):
        self.expected = payload
        self.stream, self.drop = stream, drop
        self.rows, self.errors = [], []
        self.forwarded, self.withheld = b'', b''
        self.closed = False
        owner = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                connection = None
                try:
                    require(self.path == '/a2a/', 'RESPONSE_FIXED_ROUTE')
                    size = int(self.headers['Content-Length'])
                    require(0 < size <= 1048576, 'RESPONSE_REQUEST_SIZE')
                    raw = self.rfile.read(size)
                    require(strict_json(raw) == owner.expected, 'RESPONSE_FIXED_REQUEST')
                    require(not owner.rows, 'RESPONSE_REQUEST_REPLAY')
                    row = dict(requestSha256=hashlib.sha256(raw).hexdigest(),
                               requestId=owner.expected['id'], terminalObserved=False,
                               dropped=False, proof=None)
                    owner.rows.append(row)
                    connection = http.client.HTTPConnection('127.0.0.1', upstream_port, timeout=40)
                    connection.request('POST', '/a2a/', raw, {'Content-Type': 'application/json'})
                    reply = connection.getresponse()
                    require(reply.status == 200, 'RESPONSE_UPSTREAM_STATUS')
                    self.send_response(reply.status)
                    self.send_header('Content-Type', reply.getheader('Content-Type'))
                    self.send_header('Connection', 'close')
                    self.end_headers()

                    def deliver(data, frame):
                        if frame is not None and terminal_frame(
                                frame, payload['id'], payload['params']['message']['taskId'],
                                payload['params']['message']['contextId']):
                            require(not row['terminalObserved'], 'RESPONSE_DUPLICATE_TERMINAL')
                            # The callback only reads Redis/journal/original I/O counters.
                            # A public frame is a fault locator, never a durability verdict.
                            row['proof'] = observe()
                            row['authorityObservedAtUtc'] = datetime.datetime.now(datetime.timezone.utc).isoformat()
                            row['terminalObserved'] = True
                            row['terminalSha256'] = hashlib.sha256(data).hexdigest()
                            if drop:
                                owner.withheld = data
                                row['dropped'] = True
                                row['cutAtUtc'] = datetime.datetime.now(datetime.timezone.utc).isoformat()
                                return False
                        self.wfile.write(data)
                        self.wfile.flush()
                        owner.forwarded += data
                        return True

                    if stream:
                        block = bytearray()
                        while True:
                            line = reply.readline(1048577)
                            if not line:
                                require(not block, 'RESPONSE_UPSTREAM_TRUNCATED_FRAME')
                                break
                            block.extend(line)
                            require(len(block) <= 1048576, 'RESPONSE_FRAME_SIZE')
                            if line in (b'\n', b'\r\n'):
                                data = bytes(block)
                                block.clear()
                                values = [strict_json(v[5:].strip()) for v in data.splitlines()
                                          if v.startswith(b'data:') and v[5:].strip() != b'[DONE]']
                                require(len(values) <= 1, 'RESPONSE_FRAME_DATA_COUNT')
                                if not deliver(data, values[0] if values else None):
                                    break
                    else:
                        data = reply.read(1048577)
                        require(len(data) <= 1048576, 'RESPONSE_QUERY_SIZE')
                        deliver(data, strict_json(data))
                    require(row['terminalObserved'], 'RESPONSE_NO_REAL_TERMINAL')
                    self.close_connection = True
                except BaseException as error:
                    owner.errors.append(type(error).__name__ + ':' + str(error))
                    self.close_connection = True
                finally:
                    if connection is not None:
                        connection.close()

        self.server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        self.server.daemon_threads = False
        self.port = self.server.server_port
        self.thread = threading.Thread(target=self.server.serve_forever, name='owned-response-relay')
        self.thread.start()

    def close(self):
        if self.closed:
            return
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(5)
        self.closed = not self.thread.is_alive()
        require(not self.thread.is_alive() and not self.errors, 'RESPONSE_RELAY_CLEANUP')

    def snapshot(self):
        return dict(requests=self.rows, errors=self.errors,
                    forwardedBytes=len(self.forwarded), withheldBytes=len(self.withheld),
                    forwardedSha256=hashlib.sha256(self.forwarded).hexdigest(),
                    withheldSha256=hashlib.sha256(self.withheld).hexdigest())
