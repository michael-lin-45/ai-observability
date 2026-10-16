"""Real loopback HTTP model fixture branches; never mocks the native application."""
import importlib.util
import json
import threading
import time
import concurrent.futures
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

spec = importlib.util.spec_from_file_location('native_model_fixture', Path(__file__).parent / 'fixtures/native_model_server.py')
fixture = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fixture)


class NativeModelScenarioTest(unittest.TestCase):
    def test_read_only_tool_round_requires_actual_tool_result_before_success(self):
        server = ThreadingHTTPServer(('127.0.0.1', 0), fixture.Handler)
        worker = threading.Thread(target=server.serve_forever, daemon=True); worker.start()
        def send(messages):
            payload = {'messages': messages, 'tools': [{'type':'function', 'function': {'name':'read_file'}}], 'stream':False}
            req = urllib.request.Request(f'http://127.0.0.1:{server.server_port}/v1/chat/completions',
                    data=json.dumps(payload).encode(), headers={'Content-Type':'application/json'})
            with urllib.request.urlopen(req, timeout=5) as response: return json.load(response)
        try:
            first=send([{'role':'user','content':'LOCAL46_READ_ONLY_TOOL'}])
            message=first['choices'][0]['message']
            self.assertEqual(message['tool_calls'][0]['function']['name'], 'read_file')
            self.assertNotIn('LOCAL46_TOOL_OK', json.dumps(first))
            final=send([{'role':'user','content':'LOCAL46_READ_ONLY_TOOL'},
                        {'role':'tool','tool_call_id':'local46-read-1','content':'LOCAL46_READ_ONLY_OK'}])
            self.assertEqual(final['choices'][0]['message']['content'], 'LOCAL46_TOOL_OK')
        finally: server.shutdown(); server.server_close(); worker.join(timeout=3)

    def post(self, scenario, stream=False, defer=False, arm=False):
        class Handler(fixture.Handler):
            fixture_scenario = scenario
            fixture_defer_faults = defer
        server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            if arm:
                urllib.request.urlopen(f'http://127.0.0.1:{server.server_port}/arm', timeout=2).close()
            req = urllib.request.Request(f'http://127.0.0.1:{server.server_port}/v1/chat/completions',
                data=json.dumps({'messages': [], 'stream': stream}).encode(), headers={'Content-Type': 'application/json'})
            try:
                with urllib.request.urlopen(req, timeout=5) as response:
                    return response.status, response.read().decode()
            except urllib.error.HTTPError as error:
                return error.code, error.read().decode()
        finally:
            server.shutdown()
            server.server_close()
            worker.join(timeout=3)

    def test_failure_dependency_returns_real_500_not_a_success_completion(self):
        status, body = self.post('failure')
        self.assertEqual(status, 500)
        self.assertNotIn('NATIVE_UI_OK', body)

    def test_deferred_failure_does_not_break_native_prewarm(self):
        status, body = self.post('failure', defer=True)
        self.assertEqual(status, 200)
        self.assertIn('NATIVE_UI_OK', body)

    def test_deferred_failure_is_armed_for_the_actual_ui_turn(self):
        status, body = self.post('failure', defer=True, arm=True)
        self.assertEqual(status, 500)

    def test_failure_stream_request_is_an_http_failure_not_a_done_stream(self):
        status, body = self.post('failure', stream=True)
        self.assertEqual(status, 500)
        self.assertNotIn('[DONE]', body)

    def test_normal_stream_retains_original_native_reply(self):
        status, body = self.post('normal', stream=True)
        self.assertEqual(status, 200)
        self.assertIn('NATIVE_UI_OK', body)
        self.assertIn('[DONE]', body)

    def test_cancel_dependency_stays_blocked_until_explicit_release(self):
        class Handler(fixture.Handler):
            fixture_scenario = 'cancel'
        server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{server.server_port}'
        def wait_started():
            deadline = time.monotonic() + 5
            while time.monotonic() < deadline:
                with urllib.request.urlopen(base + '/health', timeout=2) as health:
                    if json.load(health)['model_started']:
                        return
                time.sleep(.01)
            self.fail('Request never reached the controlled dependency')
        try:
            with concurrent.futures.ThreadPoolExecutor() as pool:
                urllib.request.urlopen(base + '/arm', timeout=2).close()
                req = urllib.request.Request(base + '/v1/chat/completions', data=b'{"stream":false}')
                response = pool.submit(lambda: urllib.request.urlopen(req, timeout=10).read())
                wait_started()
                with self.assertRaises(concurrent.futures.TimeoutError):
                    response.result(timeout=0.2)
                urllib.request.urlopen(base + '/release', timeout=2).close()
                self.assertIn(b'NATIVE_UI_OK', response.result(timeout=3))
                # The next native task in the same app must be held independently.
                urllib.request.urlopen(base + '/arm', timeout=2).close()
                second = pool.submit(lambda: urllib.request.urlopen(req, timeout=10).read())
                try:
                    wait_started()
                    with self.assertRaises(concurrent.futures.TimeoutError):
                        second.result(timeout=0.2)
                finally:
                    urllib.request.urlopen(base + '/release', timeout=2).close()
                self.assertIn(b'NATIVE_UI_OK', second.result(timeout=3))
        finally:
            server.shutdown()
            server.server_close()
            worker.join(timeout=3)

    def test_model_audit_records_actual_wire_names_and_arm_resets_only_the_audit(self):
        class Handler(fixture.Handler):
            fixture_scenario = 'normal'
            fixture_defer_faults = True
        server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{server.server_port}'
        try:
            for model in ['primary-model', 'primary-model#0']:
                req = urllib.request.Request(base + '/v1/chat/completions',
                    data=json.dumps({'model': model, 'messages': [], 'stream': False}).encode())
                with urllib.request.urlopen(req, timeout=3) as response:
                    self.assertEqual(json.load(response)['model'], 'native-local-model')
            with urllib.request.urlopen(base + '/health') as response:
                health = json.load(response)
            self.assertEqual(health['observed_models'], ['primary-model', 'primary-model#0'])
            self.assertNotIn('messages', health)
            with urllib.request.urlopen(base + '/arm') as response:
                self.assertEqual(json.load(response)['observed_models'], [])
        finally:
            server.shutdown()
            server.server_close()
            worker.join(timeout=3)

    def test_two_requests_reach_dependency_before_either_is_released(self):
        class Handler(fixture.Handler):
            fixture_scenario = 'cancel'
        server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        base = f'http://127.0.0.1:{server.server_port}'
        try:
            urllib.request.urlopen(base + '/arm', timeout=2).close()
            with concurrent.futures.ThreadPoolExecutor() as pool:
                def send():
                    req = urllib.request.Request(base + '/v1/chat/completions', data=b'{"stream":false}')
                    return urllib.request.urlopen(req, timeout=10).read()
                results = [pool.submit(send) for _ in range(2)]
                try:
                    deadline = time.monotonic() + 3
                    count = 0
                    while time.monotonic() < deadline:
                        with urllib.request.urlopen(base + '/health', timeout=2) as response:
                            count = json.load(response).get('model_request_count', 0)
                        if count == 2:
                            break
                        time.sleep(.01)
                    self.assertEqual(count, 2)
                    self.assertTrue(all(not item.done() for item in results))
                finally:
                    urllib.request.urlopen(base + '/release', timeout=2).close()
                self.assertTrue(all(b'NATIVE_UI_OK' in item.result(timeout=3) for item in results))
            with urllib.request.urlopen(base + '/arm', timeout=2) as response:
                self.assertEqual(json.load(response)['model_request_count'], 0)
        finally:
            server.shutdown()
            server.server_close()
            worker.join(timeout=3)


if __name__ == '__main__':
    unittest.main()
