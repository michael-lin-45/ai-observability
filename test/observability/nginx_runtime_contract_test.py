"""nginx 运行态契约测试（G-1 / AUTH-REG-005、AUTH-CFG-004、AUTH-ING-011/014）。

与 ``task7_contract_test.py`` 的分工：那份只做静态文本断言（配置里写了什么），本文件真的
启动 nginx 与一个上游 stub，验证"配置生效成什么样"：

* 两个精确公开 POST 路径能透传，并且 proxy_pass 的重写落到后端正确路径；
* 非 POST 方法 405、其它 /obs-api 子路径与尾斜杠 404（旧通配入口已封死）；
* ``client_max_body_size 64k`` 在边缘就返回 413，不把工作交给应用层；
* ``limit_req zone=obs_public_ingest`` 与登录入口的 ``zone=obs_login`` 会真的返回 429；
* Actuator 与 /v1 机器采集路径不被公网代理；
* ``X-Forwarded-Proto`` / ``X-Forwarded-For`` 按 42 §10 透传（应用侧只在可信代理后才采纳）。

用法（Windows，nginx 已解压）::

    set NGINX_EXE=D:\\...\\tmp\\nginx-runtime\\nginx-1.28.1\\nginx.exe
    python test/observability/nginx_runtime_contract_test.py

没有 ``NGINX_EXE``（或该文件不存在）时整个套件 skip，并明确报 BLOCKED_ENV——
不允许因为本机缺二进制就把这些用例记成通过。
"""

import http.server
import json
import os
import shutil
import socket
import socketserver
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from pathlib import Path

# These two fragments are owned by the application repository after the split.
REPO_ROOT = Path(os.environ.get('SPL_APP') or Path(__file__).resolve().parents[2]).resolve()
HTTP_FRAGMENT = REPO_ROOT / 'scripts' / 'deploy' / 'nginx' / 'bank-demo-http.conf'
SERVER_FRAGMENT = REPO_ROOT / 'scripts' / 'deploy' / 'nginx' / 'bank-demo-api.conf'

NGINX_EXE = os.environ.get('NGINX_EXE', '').strip()
UPSTREAM_HOST = '127.0.0.1'
# 仓库片段里 proxy_pass 的目标是写死的 127.0.0.1:9090（观测后端）与 :8080（手机银行）。
# 本测试直接把 stub 绑到 9090，从而**原样 include 待部署配置**，不测副本。
UPSTREAM_PORT = int(os.environ.get('OBS_UPSTREAM_PORT', '9090'))


def _free_port() -> int:
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        return int(probe.getsockname()[1])


def _port_is_free(host: str, port: int) -> bool:
    with socket.socket() as probe:
        probe.settimeout(0.5)
        return probe.connect_ex((host, port)) != 0


class _UpstreamHandler(http.server.BaseHTTPRequestHandler):
    """最小上游：把收到的方法/路径/关键请求头回显出来，供断言使用。"""

    protocol_version = 'HTTP/1.1'

    def _respond(self) -> None:
        length = int(self.headers.get('Content-Length') or 0)
        if length:
            self.rfile.read(length)
        payload = json.dumps({
            'code': 0,
            'message': 'ok',
            'data': {
                'method': self.command,
                'path': self.path,
                'xff': self.headers.get('X-Forwarded-For'),
                'realIp': self.headers.get('X-Real-IP'),
                'xfp': self.headers.get('X-Forwarded-Proto'),
                'xRequestId': self.headers.get('X-Request-Id'),
            },
        }).encode('utf-8')
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    do_GET = do_POST = do_PUT = do_PATCH = do_DELETE = _respond

    def log_message(self, *_args) -> None:  # 静音
        pass


class _ThreadedServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def _request(url: str, method: str = 'GET', body: bytes | None = None,
             content_type: str = 'application/json',
             headers: dict[str, str] | None = None) -> tuple[int, dict]:
    request = urllib.request.Request(url, data=body, method=method)
    if body is not None:
        request.add_header('Content-Type', content_type)
    for name, value in (headers or {}).items():
        request.add_header(name, value)
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, json.loads(response.read().decode('utf-8') or '{}')
    except urllib.error.HTTPError as error:
        raw = error.read().decode('utf-8', errors='replace')
        try:
            return error.code, json.loads(raw or '{}')
        except json.JSONDecodeError:
            return error.code, {'raw': raw[:200]}


@unittest.skipUnless(NGINX_EXE and Path(NGINX_EXE).is_file(),
                     'BLOCKED_ENV: 需要 NGINX_EXE 指向可执行的 nginx（本机没有 nginx 二进制时不得记为通过）')
class NginxRuntimeContractTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls) -> None:
        if not (HTTP_FRAGMENT.is_file() and SERVER_FRAGMENT.is_file()):
            raise unittest.SkipTest('BLOCKED_ENV: set SPL_APP to the application repository with nginx fragments')
        if not _port_is_free(UPSTREAM_HOST, UPSTREAM_PORT):
            raise unittest.SkipTest(
                f'BLOCKED_ENV: {UPSTREAM_HOST}:{UPSTREAM_PORT} 已被占用（真实开发栈在跑？）；'
                ' 本测试要把 stub 绑到该端口以原样验证仓库配置。停掉后端后重跑，'
                ' 或显式设 OBS_UPSTREAM_PORT 换一个端口并同步改 proxy_pass 目标。')
        cls.workdir = Path(tempfile.mkdtemp(prefix='obs-nginx-contract-'))
        cls.proxy_port = _free_port()

        cls.upstream = _ThreadedServer((UPSTREAM_HOST, UPSTREAM_PORT), _UpstreamHandler)
        cls.upstream_thread = threading.Thread(target=cls.upstream.serve_forever, daemon=True)
        cls.upstream_thread.start()

        # 仓库里的两份片段被原样 include：测的就是要部署的那份配置，不另抄一遍。
        conf = cls.workdir / 'nginx.conf'
        conf.write_text('\n'.join([
            'worker_processes 1;',
            f'pid "{cls._win(cls.workdir / "nginx.pid")}";',
            f'error_log "{cls._win(cls.workdir / "error.log")}" warn;',
            'events { worker_connections 128; }',
            'http {',
            f'    access_log "{cls._win(cls.workdir / "access.log")}";',
            f'    client_body_temp_path "{cls._win(cls.workdir / "body")}";',
            f'    proxy_temp_path "{cls._win(cls.workdir / "proxy")}";',
            f'    fastcgi_temp_path "{cls._win(cls.workdir / "fastcgi")}";',
            f'    uwsgi_temp_path "{cls._win(cls.workdir / "uwsgi")}";',
            f'    scgi_temp_path "{cls._win(cls.workdir / "scgi")}";',
            f'    include "{cls._win(HTTP_FRAGMENT)}";',
            '    server {',
            f'        listen {UPSTREAM_HOST}:{cls.proxy_port};',
            '        server_name obs-nginx-probe.invalid;',
            f'        include "{cls._win(SERVER_FRAGMENT)}";',
            '    }',
            '}',
            '',
        ]), encoding='utf-8')
        cls.conf_path = conf

        cls.proxy_base = f'http://{UPSTREAM_HOST}:{cls.proxy_port}'
        cls.nginx = subprocess.Popen(
            [NGINX_EXE, '-c', str(conf), '-p', str(cls.workdir)],
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        cls._await_proxy()

    @classmethod
    def tearDownClass(cls) -> None:
        nginx = getattr(cls, 'nginx', None)
        if nginx is not None:
            subprocess.run([NGINX_EXE, '-s', 'quit', '-c', str(cls.conf_path), '-p', str(cls.workdir)],
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=30)
            try:
                nginx.wait(timeout=30)
            except subprocess.TimeoutExpired:
                nginx.kill()
        upstream = getattr(cls, 'upstream', None)
        if upstream is not None:
            upstream.shutdown()
            upstream.server_close()
        shutil.rmtree(cls.workdir, ignore_errors=True)

    @staticmethod
    def _win(path: Path) -> str:
        return str(path).replace('\\', '/')

    @classmethod
    def _await_proxy(cls, attempts: int = 60) -> None:
        last = None
        for _ in range(attempts):
            try:
                status, _body = _request(f'{cls.proxy_base}/health')
                if status in (200, 502):
                    return
            except Exception as error:  # pragma: no cover - 轮询期
                last = error
                time.sleep(0.25)
        raise RuntimeError(f'nginx 未在预期时间内可用: {last}')

    # ── 配置可用性 ──

    def test_nginx_accepts_the_shipped_fragments(self) -> None:
        result = subprocess.run([NGINX_EXE, '-t', '-c', str(self.conf_path), '-p', str(self.workdir)],
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=60)
        output = result.stdout.decode('utf-8', errors='replace')
        self.assertEqual(result.returncode, 0, output)
        self.assertIn('syntax is ok', output)

    # ── 公开采集精确入口 ──

    def test_public_business_event_proxies_to_exact_backend_path(self) -> None:
        status, body = _request(f'{self.proxy_base}/obs-api/api/v1/public/business-events',
                                method='POST', body=b'{"event_id":"probe"}')
        self.assertEqual(status, 200, body)
        # 关键：/obs-api 前缀必须被剥掉，否则后端 404，埋点静默丢失
        self.assertEqual(body['data']['path'], '/api/v1/public/business-events')
        self.assertEqual(body['data']['method'], 'POST')
        self.assertIsNotNone(body['data']['xRequestId'], 'X-Request-Id 应由边缘生成并透传')
        self.assertEqual(body['data']['xfp'], 'http')

    def test_public_answer_feedback_proxies_to_exact_backend_path(self) -> None:
        status, body = _request(f'{self.proxy_base}/obs-api/api/v1/public/answer-feedback',
                                method='POST', body=b'{"sessionId":"s","messageId":"m","rating":"satisfied"}')
        self.assertEqual(status, 200, body)
        self.assertEqual(body['data']['path'], '/api/v1/public/answer-feedback')

    def test_public_entry_rejects_non_post_methods(self) -> None:
        for path in ('/obs-api/api/v1/public/business-events', '/obs-api/api/v1/public/answer-feedback'):
            status, _body = _request(f'{self.proxy_base}{path}')
            self.assertEqual(status, 405, f'{path} 不应允许 GET')

    def test_public_entry_rejects_oversized_body_at_the_edge(self) -> None:
        payload = b'{"event_id":"probe","pad":"' + b'x' * (70 * 1024) + b'"}'
        status, _body = _request(f'{self.proxy_base}/obs-api/api/v1/public/business-events',
                                 method='POST', body=payload)
        self.assertEqual(status, 413)

    def test_only_the_two_exact_public_paths_are_proxied(self) -> None:
        for target in (
                '/obs-api/api/v1/settings',
                '/obs-api/api/v1/sessions',
                '/obs-api/api/v1/admin/purge',
                '/obs-api/api/v1/business-events',
                '/obs-api/',
                '/obs-api',
                '/obs-api/anything-new'):
            status, _body = _request(f'{self.proxy_base}{target}')
            self.assertEqual(status, 404, f'{target} 必须被 /obs-api 守卫封死')
        status, _body = _request(f'{self.proxy_base}/obs-api/api/v1/settings', method='POST', body=b'{}')
        self.assertEqual(status, 404, '写方法也不能从 /obs-api 进入后台接口')

    def test_public_ingest_rate_limit_engages(self) -> None:
        statuses = set()
        for _ in range(40):
            status, _body = _request(f'{self.proxy_base}/obs-api/api/v1/public/business-events',
                                     method='POST', body=b'{"event_id":"probe"}')
            statuses.add(status)
        self.assertIn(429, statuses, f'zone=obs_public_ingest (60r/m burst=20) 未生效：{statuses}')
        self.assertTrue(statuses.issubset({200, 429}), statuses)

    # ── 登录入口预算 ──

    def test_client_supplied_real_ip_is_overwritten_at_the_login_entry(self) -> None:
        # 应用层登录预算按 `X-Real-IP` 分桶（AUTH-D-065）。那个"远程攻击者伪造不了这个头"的
        # 前提完全来自这一行 proxy_set_header，所以它必须是断言，不能是约定。
        status, body = _request(f'{self.proxy_base}/api/v1/auth/login',
                                headers={'X-Real-IP': '203.0.113.9'})
        self.assertEqual(status, 200, body)
        self.assertEqual(body['data']['realIp'], '127.0.0.1',
                         'nginx 必须用真实对端覆盖客户端自带的 X-Real-IP')

    def test_login_entry_has_its_own_budget_and_size_cap(self) -> None:
        statuses = set()
        for _ in range(25):
            status, _body = _request(f'{self.proxy_base}/api/v1/auth/login',
                                     method='POST', body=b'username=probe&password=probe')
            statuses.add(status)
        self.assertIn(429, statuses, f'zone=obs_login (30r/m burst=10) 未生效：{statuses}')
        status, _body = _request(f'{self.proxy_base}/api/v1/auth/login', method='POST',
                                 body=b'username=probe&password=' + b'x' * (12 * 1024))
        self.assertEqual(status, 413, '登录体应被 8k 上限挡住')

    # ── 不被暴露的面 ──

    def test_actuator_and_machine_otlp_paths_are_not_public(self) -> None:
        for target in ('/actuator/health', '/actuator/metrics', '/h2-console'):
            status, _body = _request(f'{self.proxy_base}{target}')
            self.assertEqual(status, 404, f'{target} 不应有公网 location（9092 只监听 loopback）')

    def test_management_and_query_api_still_reach_the_backend(self) -> None:
        status, body = _request(f'{self.proxy_base}/api/v1/metrics/catalog')
        self.assertEqual(status, 200, body)
        self.assertEqual(body['data']['path'], '/api/v1/metrics/catalog')
        status, body = _request(f'{self.proxy_base}/health')
        self.assertEqual(status, 200, body)
        self.assertEqual(body['data']['path'], '/health')

    def test_forwarded_for_carries_the_socket_peer_not_a_client_supplied_value(self) -> None:
        # 客户端自带 XFF 时，nginx 的 $proxy_add_x_forwarded_for 只会追加真实对端，
        # 不覆盖成客户端自填值；应用侧再按 trusted-proxies 判定是否采纳。
        request = urllib.request.Request(f'{self.proxy_base}/api/v1/metrics/catalog',
                                         headers={'X-Forwarded-For': '203.0.113.9'})
        with urllib.request.urlopen(request, timeout=10) as response:
            data = json.loads(response.read().decode('utf-8'))['data']
        self.assertEqual(data['xff'], '203.0.113.9, 127.0.0.1')


if __name__ == '__main__':
    unittest.main(verbosity=2)
