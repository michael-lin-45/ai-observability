"""Negative controls only. Real account setup is exercised separately on a private H2."""
import contextlib
import http.server
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import threading

import pytest

WINDOW = Path(__file__).with_name('ai-insight-closure')
sys.path.insert(0, str(WINDOW))
try:
    from window_accounts import check_files, provision, window_port, read_token, save_current
finally:
    sys.path.pop(0)


@pytest.mark.parametrize('target', ['http://127.0.0.1:443@outside.invalid', 'http://127.0.0.1:9090/path',
                                    'http://127.0.0.1:9090?ignored', 'http://outside.invalid:9090',
                                    'https://127.0.0.1:443', 'http://127.0.0.1:0'])
def test_bad_window_origin(target):
    with pytest.raises(ValueError):
        window_port(target)


def test_check_only_creates_nothing_and_rejects_linked_files(tmp_path):
    entry = [sys.executable, '-B', str(WINDOW / 'window-identity-setup.py'), '--run-dir', str(tmp_path),
             '--check-only']
    assert subprocess.run(entry, capture_output=True, timeout=15).returncode == 0
    assert not list(tmp_path.iterdir())
    folder = tmp_path / 'credentials'
    folder.mkdir()
    source = tmp_path / 'old'
    source.write_bytes(b'example')
    os.link(source, folder / 'ops-pass.txt')
    with pytest.raises(PermissionError):
        check_files(folder)
    assert subprocess.run(entry, capture_output=True, timeout=15).returncode != 0


@pytest.mark.parametrize('flag', ['--admin-password', '--mgmt-password', '--ops-password'])
def test_legacy_cli_secrets_refused_without_echo(flag):
    value = secrets.token_hex(22)
    result = subprocess.run([sys.executable, '-B', str(WINDOW / 'window-backend-launch.py'),
                             flag, value, '--status'], capture_output=True, timeout=10)
    assert result.returncode == 2
    assert value.encode() not in result.stdout + result.stderr


@contextlib.contextmanager
def rejecting_endpoint(mode, marker, paths):
    class Fault(http.server.BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_GET(self):
            paths.append(self.path)
            self.send_response(200)
            self.end_headers()

        def do_POST(self):
            paths.append(self.path)
            self.rfile.read(int(self.headers.get('Content-Length', '0')))
            if mode == 'redirect':
                self.send_response(302)
                self.send_header('Location', '/must-not-follow')
                self.end_headers()
                return
            if len(paths) == 2 and mode != 'login-error':
                self.send_response(200)
                self.end_headers()
                self.wfile.write(b'{"data":{"mustChangePassword":false}}')
                return
            if mode == 'ops-denied' and self.path == '/api/v1/security/users':
                self.send_response(201)
                self.end_headers()
                return
            self.send_response(409 if mode == 'other-conflict' else 403)
            self.end_headers()
            self.wfile.write(json.dumps({'message': marker}).encode())

    with http.server.HTTPServer(('127.0.0.1', 0), Fault) as server:
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            yield server.server_port
        finally:
            server.shutdown()
            worker.join(timeout=10)


@pytest.mark.parametrize('mode', ['redirect', 'login-error', 'other-conflict', 'ops-denied'])
def test_no_echo_redirect_or_admin_fallback(tmp_path, mode):
    marker = secrets.token_hex(20)
    paths = []
    with rejecting_endpoint(mode, marker, paths) as port:
        report, client = provision(port, 'bootstrap', marker, 'operator', secrets.token_hex(24),
                                   ['SUPER_ADMIN'], tmp_path, save_ops=True)
    assert not report['verified'] and client is None
    assert marker not in json.dumps(report)
    assert '/must-not-follow' not in paths
    assert not any('reset-password' in path or 'users?' in path for path in paths)
    assert not list(tmp_path.iterdir())
    if mode == 'ops-denied':
        assert report['created'] and report['opsFirstLogin'] == 403


def test_private_ingest_input(tmp_path):
    source = tmp_path / 'ingest'
    value = secrets.token_hex(32)
    save_current(source, value)
    assert read_token(source) == value
    os.link(source, tmp_path / 'second')
    with pytest.raises(PermissionError):
        read_token(source)


def test_invalid_ingest_input(tmp_path):
    source = tmp_path / 'ingest'
    save_current(source, 'invalid input')
    with pytest.raises(ValueError):
        read_token(source)
