"""Loopback-only deterministic model dependency, not a UI/runtime/telemetry mock.

Returns no tools and never calls a bank/provider. Payloads/credentials are not logged.
Only proves a native app round-trip, not real model quality or a business receipt.
"""
import argparse
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(b'{"fixture":"native-local-model","status":"UP"}')

    def do_POST(self):
        length = int(self.headers.get('Content-Length', '0'))
        if length > 2000000:
            self.send_error(413)
            return
        request = json.loads(self.rfile.read(length))
        if not self.path.rstrip('/').endswith('/chat/completions'):
            self.send_error(404)
            return
        stream = request.get('stream', False)
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream' if stream else 'application/json')
        self.end_headers()
        common = {'id': 'native-local-fixture', 'model': 'native-local-model', 'created': 1791120000}
        if stream:
            for choices in ([{'index': 0, 'delta': {'role': 'assistant', 'content': 'NATIVE_UI_OK'}, 'finish_reason': None}],
                            [{'index': 0, 'delta': {}, 'finish_reason': 'stop'}]):
                chunk = {**common, 'object': 'chat.completion.chunk', 'choices': choices}
                self.wfile.write(('data: ' + json.dumps(chunk) + '\n\n').encode())
                self.wfile.flush()
            self.wfile.write(b'data: [DONE]\n\n')
        else:
            result = {**common, 'object': 'chat.completion', 'choices': [{'index': 0, 'message': {'role': 'assistant', 'content': 'NATIVE_UI_OK'}, 'finish_reason': 'stop'}], 'usage': {'prompt_tokens': 1, 'completion_tokens': 1, 'total_tokens': 2}}
            self.wfile.write(json.dumps(result).encode())
        print('LOCAL_MODEL_REQUEST_ACCEPTED stream=' + str(stream), flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--port', type=int, required=True)
    args = parser.parse_args()
    ThreadingHTTPServer(('127.0.0.1', args.port), Handler).serve_forever()
