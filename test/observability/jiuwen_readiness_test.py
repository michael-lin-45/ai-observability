"""Real PowerShell readiness entry against local HTTP responses; no bank DB access."""
import http.server
from pathlib import Path
import shutil
import subprocess
import threading
import unittest

PWSH = shutil.which('pwsh')
ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / 'scripts/observability/wait-jiuwen-backend-ready.ps1'


@unittest.skipUnless(PWSH, 'PowerShell 7 required')
class JiuwenReadinessTest(unittest.TestCase):
    def check_response(self, status, body, expected, content_type='application/json'):
        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(status)
                self.send_header('Content-Type', content_type)
                self.end_headers()
                self.wfile.write(body)
            def log_message(self, *args):
                pass
        server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            result = subprocess.run([PWSH, '-NoProfile', '-File', str(SCRIPT),
                '-ReadinessUrl', f'http://127.0.0.1:{server.server_port}/actuator/health/readiness',
                '-TimeoutSeconds', '2', '-RetryMilliseconds', '100'], cwd=ROOT,
                capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=15)
            self.assertEqual(expected, result.returncode, result.stderr)
        finally:
            server.shutdown()
            server.server_close()
            worker.join(timeout=5)

    def test_listening_but_refusing_traffic_is_not_ready(self):
        self.check_response(503, b'{"status":"OUT_OF_SERVICE"}', 2)
    def test_404_even_with_fake_up_body_is_not_ready(self):
        self.check_response(404, b'{"status":"UP"}', 2)
    def test_http200_without_up_body_is_not_ready(self):
        self.check_response(200, b'{"status":"OUT_OF_SERVICE"}', 2)
    def test_readiness_http200_and_up_body_pass(self):
        self.check_response(200, b'{"status":"UP"}', 0)
    def test_actuator_vendor_json_up_body_pass(self):
        self.check_response(200, b'{"status":"UP"}', 0,
                            'application/vnd.spring-boot.actuator.v3+json')
    def test_actuator_vendor_json_refusing_is_not_ready(self):
        self.check_response(503, b'{"status":"OUT_OF_SERVICE"}', 2,
                            'application/vnd.spring-boot.actuator.v3+json')
    def test_actuator_vendor_json_http200_non_up_is_not_ready(self):
        self.check_response(200, b'{"status":"OUT_OF_SERVICE"}', 2,
                            'application/vnd.spring-boot.actuator.v3+json')
    def test_actuator_vendor_json_invalid_body_is_not_ready(self):
        self.check_response(200, b'not-json', 2,
                            'application/vnd.spring-boot.actuator.v3+json')


if __name__ == '__main__':
    unittest.main(verbosity=2)
