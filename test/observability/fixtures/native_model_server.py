"""Loopback-only deterministic model dependency, not a UI/runtime/telemetry mock.

Normal scenarios return no tools; the explicit LOCAL46 marker requests one fixed read-only fixture tool.
Never calls a bank/provider or accepts an arbitrary file path. No prompts/credentials are logged.
Proves native plumbing, not real model quality or a business receipt.
"""
import argparse
import json
import threading
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Handler(BaseHTTPRequestHandler):
    fixture_scenario = 'normal'
    fixture_defer_faults = False
    model_audit_lock = threading.Lock()
    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path == '/arm':
            self.server.faults_armed = True
            self.server.model_started = False
            # Each controlled round blocks independently of a previously released round.
            self.server.control_event = threading.Event()
            with self.model_audit_lock:
                self.server.observed_models = set()
                self.server.model_request_count = 0
        if self.path == '/release':
            control = getattr(self.server, 'control_event', None)
            if control is not None:
                control.set()
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        with self.model_audit_lock:
            observed_models = sorted(getattr(self.server, 'observed_models', set()))
            model_request_count = getattr(self.server, 'model_request_count', 0)
        self.wfile.write(json.dumps({'fixture': 'native-local-model', 'status': 'UP',
            'scenario': self.fixture_scenario, 'model_started': bool(getattr(self.server, 'model_started', False)),
            'observed_models': observed_models, 'model_request_count': model_request_count}).encode())

    def do_POST(self):
        length = int(self.headers.get('Content-Length', '0'))
        if length > 2000000:
            self.send_error(413)
            return
        request = json.loads(self.rfile.read(length))
        if not self.path.rstrip('/').endswith('/chat/completions'):
            self.send_error(404)
            return
        # Independent wire-level oracle, never keep prompts, headers or tokens.
        model = request.get('model')
        if isinstance(model, str) and len(model) <= 128 and all(c.isalnum() or c in '._-#:/+' for c in model):
            with self.model_audit_lock:
                if not hasattr(self.server, 'observed_models'):
                    self.server.observed_models = set()
                if len(self.server.observed_models) < 100:
                    self.server.observed_models.add(model)
        armed = getattr(self.server, 'faults_armed', not self.fixture_defer_faults)
        if armed and self.fixture_scenario == 'failure':
            self.send_response(500)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(b'{"error":{"message":"LOCAL_DEPENDENCY_FAILURE","type":"server_error"}}')
            print('LOCAL_MODEL_DEPENDENCY_FAILED', flush=True)
            return
        if armed and self.fixture_scenario == 'cancel':
            if not hasattr(self.server, 'control_event'):
                self.server.control_event = threading.Event()
            self.server.model_started = True
            with self.model_audit_lock:
                self.server.model_request_count = getattr(self.server, 'model_request_count', 0) + 1
            if not self.server.control_event.wait(timeout=60):
                self.send_error(504, 'Local controlled dependency was not released')
                return
        stream = request.get('stream', False)
        # Test-only, bounded read-only tool round. Never accept a user-supplied path or choose a write tool.
        messages = request.get('messages') or []
        marker = any(isinstance(item, dict) and item.get('role') == 'user'
                     and 'LOCAL46_READ_ONLY_TOOL' in str(item.get('content', '')) for item in messages)
        tool_result = any(isinstance(item, dict) and item.get('role') == 'tool'
                          and 'LOCAL46_READ_ONLY_OK' in str(item.get('content', '')) for item in messages)
        tool_available = any(isinstance(item, dict) and item.get('function', {}).get('name') == 'read_file'
                             for item in (request.get('tools') or []))
        tool_calls = None
        finish_reason = 'stop'
        content = 'NATIVE_UI_OK'
        if marker and tool_result:
            content = 'LOCAL46_TOOL_OK'
        elif marker and tool_available:
            tool_calls = [{'id': 'local46-read-1', 'type': 'function', 'function': {
                'name': 'read_file', 'arguments': json.dumps({'file_path': str(Path(__file__).with_name('local46-read-only.txt').resolve())})}}]
            content = None
            finish_reason = 'tool_calls'
        elif marker:
            content = 'LOCAL46_TOOL_NOT_AVAILABLE'
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream' if stream else 'application/json')
        self.end_headers()
        common = {'id': 'native-local-fixture', 'model': 'native-local-model', 'created': 1791120000}
        if stream:
            delta = {'role': 'assistant', 'content': content}
            if tool_calls:
                delta = {'role': 'assistant', 'tool_calls': [{**call, 'index': i} for i, call in enumerate(tool_calls)]}
            for choices in ([{'index': 0, 'delta': delta, 'finish_reason': None}],
                            [{'index': 0, 'delta': {}, 'finish_reason': finish_reason}]):
                chunk = {**common, 'object': 'chat.completion.chunk', 'choices': choices}
                self.wfile.write(('data: ' + json.dumps(chunk) + '\n\n').encode())
                self.wfile.flush()
            self.wfile.write(b'data: [DONE]\n\n')
        else:
            message = {'role': 'assistant', 'content': content}
            if tool_calls:
                message['tool_calls'] = tool_calls
            result = {**common, 'object': 'chat.completion', 'choices': [{'index': 0, 'message': message, 'finish_reason': finish_reason}], 'usage': {'prompt_tokens': 1, 'completion_tokens': 1, 'total_tokens': 2}}
            self.wfile.write(json.dumps(result).encode())
        print('LOCAL_MODEL_REQUEST_ACCEPTED stream=' + str(stream), flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--port', type=int, required=True)
    parser.add_argument('--scenario', choices=('normal', 'failure', 'cancel'), default='normal')
    parser.add_argument('--defer-faults', action='store_true')
    args = parser.parse_args()
    Handler.fixture_scenario = args.scenario
    Handler.fixture_defer_faults = args.defer_faults
    ThreadingHTTPServer(('127.0.0.1', args.port), Handler).serve_forever()
