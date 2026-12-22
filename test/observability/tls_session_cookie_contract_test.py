"""HTTPS 下的会话与 Cookie 契约（G-2 / AUTH-WEB-004、41 §8、AUTH-006）。

这一档补的是"口令登录 + Secure Cookie + 强制改密 + 在线失效 + 可归因审计"整条链在
**真实 TLS 终结 + 真实反向代理**下的行为。此前只能在明文 connector 上强设
`cookie.secure=true`（等于没验），所以 41 §8 的"生产 HTTPS 必须 Secure"一直挂账。

整条链放在**一个**测试方法里按顺序跑：改密会消耗掉 bootstrap 口令，拆成多个方法就会互相
依赖执行顺序，那是假的可复跑。

前提（缺一律 skip 并报 BLOCKED_ENV，不记通过）：

* `NGINX_EXE` 指向可用的 nginx 二进制；
* `OBS_TLS_CERT` / `OBS_TLS_KEY` 指向自签证书（SAN 含 `IP:127.0.0.1`）；
* 观测后端已在 `127.0.0.1:9090` 上以 `OBS_SESSION_COOKIE_SECURE=true` 运行，
  且 `OBS_TRUSTED_PROXIES` 含 `127.0.0.1`；
* `OBS_PROBE_ADMIN_USER` / `OBS_PROBE_ADMIN_PASSWORD` 是该实例的 bootstrap 管理员；
* `OBS_PROBE_NEW_PASSWORD` 由探针所有者提供，改密后用于重登；
* `OBS_PROBE_ALLOW_PASSWORD_CHANGE=1`：本套件**会改掉这个管理员的口令**（强制改密就是被测
  行为本身），因此只允许对隔离探针实例运行，绝不允许对共享/生产实例运行。

凭据只从环境变量读；断言与输出里不出现口令、Cookie 值或 token。
"""

import http.cookiejar
import json
import os
import shutil
import socket
import ssl
import subprocess
import tempfile
import time
import unittest
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

# These two fragments are owned by the application repository after the split.
REPO_ROOT = Path(os.environ.get('SPL_APP') or Path(__file__).resolve().parents[2]).resolve()
HTTP_FRAGMENT = REPO_ROOT / 'scripts' / 'deploy' / 'nginx' / 'bank-demo-http.conf'
SERVER_FRAGMENT = REPO_ROOT / 'scripts' / 'deploy' / 'nginx' / 'bank-demo-api.conf'

NGINX_EXE = os.environ.get('NGINX_EXE', '').strip()
TLS_CERT = os.environ.get('OBS_TLS_CERT', '').strip()
TLS_KEY = os.environ.get('OBS_TLS_KEY', '').strip()
ADMIN_USER = os.environ.get('OBS_PROBE_ADMIN_USER', '').strip()
ADMIN_PASSWORD = os.environ.get('OBS_PROBE_ADMIN_PASSWORD', '')
NEW_PASSWORD = os.environ.get('OBS_PROBE_NEW_PASSWORD', '')
BACKEND_PORT = 9090

# 由 HTTP 请求产生的审计事件：这些必须带 request_id 与 client_ip。
# 启动期事件（如 BOOTSTRAP_ADMIN_CREATED）不属于任何请求，不在此列。
HTTP_ATTRIBUTED_ACTIONS = {
    'LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGIN_LOCKED', 'LOGOUT', 'PASSWORD_CHANGED',
    'ACCESS_DENIED', 'CSRF_INVALID', 'USER_CREATED', 'USER_UPDATED', 'USER_STATUS_CHANGED',
    'USER_ROLES_REPLACED', 'USER_PASSWORD_RESET', 'USER_UNLOCKED',
    'ROLE_CREATED', 'ROLE_UPDATED', 'ROLE_DELETED', 'ROLE_PERMISSIONS_REPLACED',
}


def _free_port() -> int:
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        return int(probe.getsockname()[1])


def _backend_listening() -> bool:
    with socket.socket() as probe:
        probe.settimeout(1.0)
        return probe.connect_ex(('127.0.0.1', BACKEND_PORT)) == 0


def _missing_prerequisites() -> str:
    if not (HTTP_FRAGMENT.is_file() and SERVER_FRAGMENT.is_file()):
        return 'Set SPL_APP to the application repository containing the nginx fragments'
    if not (NGINX_EXE and Path(NGINX_EXE).is_file()):
        return '需要 NGINX_EXE 指向可用的 nginx'
    if not (TLS_CERT and Path(TLS_CERT).is_file() and TLS_KEY and Path(TLS_KEY).is_file()):
        return '需要 OBS_TLS_CERT / OBS_TLS_KEY（自签证书，SAN 含 IP:127.0.0.1）'
    if not _backend_listening():
        return f'需要观测后端在 127.0.0.1:{BACKEND_PORT} 且 OBS_SESSION_COOKIE_SECURE=true'
    if not ADMIN_USER or not ADMIN_PASSWORD:
        return '需要 OBS_PROBE_ADMIN_USER / OBS_PROBE_ADMIN_PASSWORD'
    if os.environ.get('OBS_PROBE_ALLOW_PASSWORD_CHANGE') != '1':
        return '本套件会轮换探针管理员口令；确认是隔离实例后设 OBS_PROBE_ALLOW_PASSWORD_CHANGE=1'
    if not NEW_PASSWORD.strip() or NEW_PASSWORD == ADMIN_PASSWORD:
        return '需要与初始口令不同的 OBS_PROBE_NEW_PASSWORD，未执行探针改密'
    return ''


PREREQUISITES = _missing_prerequisites()


def _unverified_context():
    context = ssl.create_default_context()
    context.check_hostname = False
    context.verify_mode = ssl.CERT_NONE  # 自签探针证书；生产用受信证书，见 41 §8 / AUTH-006
    return context


def _json(raw: bytes) -> dict:
    try:
        return json.loads(raw.decode('utf-8') or '{}')
    except json.JSONDecodeError:
        return {}


def _collect_headers(items) -> dict:
    collected: dict = {}
    for name, value in items:
        key = name.lower()
        if key == 'set-cookie':
            # 一个响应可以同时下发 OBSSESSION 与 XSRF-TOKEN，只留最后一条会丢断言目标。
            collected[key] = f"{collected[key]}\n{value}" if key in collected else value
        else:
            collected[key] = value
    return collected


class ProbeClient:
    """带 Cookie jar 的最小客户端；只回传状态/头/JSON，不打印敏感值。"""

    def __init__(self, base: str) -> None:
        self.base = base
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(
            urllib.request.HTTPSHandler(context=_unverified_context()),
            urllib.request.HTTPCookieProcessor(self.jar))

    def request(self, path: str, method: str = 'GET', body: bytes | None = None,
                headers: dict | None = None):
        request = urllib.request.Request(self.base + path, data=body, method=method)
        for name, value in (headers or {}).items():
            request.add_header(name, value)
        try:
            with self.opener.open(request, timeout=20) as response:
                return response.status, _collect_headers(response.getheaders()), _json(response.read())
        except urllib.error.HTTPError as error:
            return error.code, _collect_headers(error.headers.items()), _json(error.read())

    def cookie(self, name: str):
        return next((item for item in self.jar if item.name == name), None)

    def csrf_token(self) -> str:
        status, _headers, body = self.request('/api/v1/auth/csrf')
        assert status == 200, 'CSRF bootstrap failed'
        return body.get('data', {}).get('token') or ''

    def login(self, password: str, username: str | None = None):
        form = urllib.parse.urlencode({'username': username or ADMIN_USER, 'password': password})
        return self.request('/api/v1/auth/login', 'POST', form.encode('ascii'), {
            'Content-Type': 'application/x-www-form-urlencoded',
            'X-XSRF-TOKEN': self.cookie('XSRF-TOKEN').value if self.cookie('XSRF-TOKEN') else '',
        })


@unittest.skipIf(PREREQUISITES, 'BLOCKED_ENV: ' + PREREQUISITES)
class TlsSessionCookieContractTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls) -> None:
        cls.workdir = Path(tempfile.mkdtemp(prefix='obs-tls-contract-'))
        cls.port = _free_port()
        cls.base = f'https://127.0.0.1:{cls.port}'

        def win(path: Path) -> str:
            return str(path).replace('\\', '/')

        temps = ['client_body_temp_path', 'proxy_temp_path', 'fastcgi_temp_path',
                 'uwsgi_temp_path', 'scgi_temp_path']
        conf = cls.workdir / 'nginx.conf'
        conf.write_text('\n'.join([
            'worker_processes 1;',
            f'pid "{win(cls.workdir / "nginx.pid")}";',
            f'error_log "{win(cls.workdir / "error.log")}" warn;',
            'events { worker_connections 128; }',
            'http {',
            f'    access_log "{win(cls.workdir / "access.log")}";',
            *[f'    {name} "{win(cls.workdir / name.split("_")[0])}";' for name in temps],
            f'    include "{win(HTTP_FRAGMENT)}";',
            '    server {',
            f'        listen 127.0.0.1:{cls.port} ssl;',
            '        server_name obs-tls-probe.invalid;',
            f'        ssl_certificate {win(Path(TLS_CERT))};',
            f'        ssl_certificate_key {win(Path(TLS_KEY))};',
            '        ssl_protocols TLSv1.2 TLSv1.3;',
            f'        include "{win(SERVER_FRAGMENT)}";',
            '    }',
            '}',
            '',
        ]), encoding='utf-8')
        cls.conf = conf
        cls.nginx = subprocess.Popen([NGINX_EXE, '-c', str(conf), '-p', str(cls.workdir)],
                                     stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(40):
            try:
                ProbeClient(cls.base).request('/health')
                break
            except Exception:
                time.sleep(0.5)
        else:
            raise RuntimeError('nginx HTTPS 探针未在预期时间内可用')

    @classmethod
    def tearDownClass(cls) -> None:
        subprocess.run([NGINX_EXE, '-s', 'quit', '-c', str(cls.conf), '-p', str(cls.workdir)],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=30)
        try:
            cls.nginx.wait(timeout=30)
        except Exception:
            cls.nginx.kill()
        shutil.rmtree(cls.workdir, ignore_errors=True)

    def test_tls_health_probe_and_loopback_only_origin(self) -> None:
        status, _headers, body = ProbeClient(self.base).request('/health')
        self.assertEqual(status, 200, 'Expected successful request; response omitted')
        self.assertEqual(body.get('data', {}).get('status'), 'UP')
        host_ip = socket.gethostbyname(socket.gethostname())
        if host_ip and host_ip != '127.0.0.1':
            with socket.socket() as probe:
                probe.settimeout(1.5)
                self.assertNotEqual(probe.connect_ex((host_ip, BACKEND_PORT)), 0,
                                    f'{BACKEND_PORT} 不应在 {host_ip} 上监听（云端只经 nginx 暴露）')

    def test_login_through_tls_rotates_session_and_stays_auditable(self) -> None:
        client = ProbeClient(self.base)
        self.assertTrue(client.csrf_token(), 'CSRF token 应由 /auth/csrf 下发')
        self.assertIsNotNone(client.cookie('XSRF-TOKEN'))

        bad_status, _bad_headers, bad_body = client.login('definitely-wrong-password')
        self.assertEqual(bad_status, 401)
        self.assertEqual(bad_body.get('code'), 401002, '错口令与未知账号必须同一外部响应')

        ok_status, ok_headers, ok_body = client.login(ADMIN_PASSWORD)
        login_password = ADMIN_PASSWORD
        if ok_status != 200:
            # 上一轮已轮换过口令：改用轮换后的口令继续，仍然不猜任何凭据。
            ok_status, ok_headers, ok_body = client.login(NEW_PASSWORD)
            login_password = NEW_PASSWORD
        self.assertEqual(ok_status, 200, 'Expected successful request; response omitted')

        session = client.cookie('OBSSESSION')
        self.assertIsNotNone(session, '登录成功应下发 OBSSESSION')
        self.assertTrue(session.secure, 'HTTPS 下 OBSSESSION 必须带 Secure（41 §8）')
        self.assertEqual(session.path, '/', 'Cookie Path 要覆盖 /obs 与 /api')
        # HttpOnly 不进 cookie jar，只能从原始响应头断言。
        issued = ok_headers.get('set-cookie', '')
        self.assertTrue('HttpOnly' in issued, '会话 Cookie 必须 HttpOnly')
        self.assertTrue('Secure' in issued, '会话 Cookie 必须 Secure')
        self.assertTrue('SameSite=Lax' in issued, 'Expected SameSite=Lax')
        self.assertFalse(any(value in json.dumps(ok_body, default=str)
                             for value in (ADMIN_PASSWORD, NEW_PASSWORD) if value),
                         'Login response exposed a credential')

        must_change = ok_body.get('data', {}).get('mustChangePassword')
        self.assertTrue(must_change,
                        '探针实例必须处于"bootstrap 管理员待强制改密"的初始状态；'
                        '否则请删除隔离 H2 文件（如 tmp/g2/data）并重启探针后端后重跑。'
                        '本套件不允许在链路不完整时静默 skip。')
        gate_status, _gate_headers, gate_body = client.request('/api/v1/sessions')
        self.assertEqual(gate_status, 403, '未改密前不得进业务 API')
        change_status, _headers, change_body = client.request(
            '/api/v1/auth/change-password', 'POST',
            json.dumps({'oldPassword': login_password, 'newPassword': NEW_PASSWORD}).encode('utf-8'),
            {'Content-Type': 'application/json',
             'X-XSRF-TOKEN': client.cookie('XSRF-TOKEN').value})
        self.assertEqual(change_status, 200, 'Expected successful request; response omitted')

        # 改密/轮换后所有旧 Session 失效：拿旧 Cookie 再取 /auth/me 必须 401 且被显式清除。
        stale_status, stale_headers, _stale = client.request('/api/v1/auth/me')
        self.assertEqual(stale_status, 401, '改密后旧 Session 必须失效（41 §8）')
        cleared = stale_headers.get('set-cookie', '')
        self.assertTrue('Max-Age=0' in cleared, '服务端应显式清掉浏览器里的旧会话 Cookie（AUTH-D-044）')
        self.assertTrue('Secure' in cleared, '清除指令也必须带 Secure，否则与下发属性不一致')

        fresh = ProbeClient(self.base)
        fresh.csrf_token()
        relogin_status, _headers, _body = fresh.login(NEW_PASSWORD)
        self.assertEqual(relogin_status, 200, '新口令必须能重新登录')
        me_status, _headers, me = fresh.request('/api/v1/auth/me')
        self.assertEqual(me_status, 200, 'Expected successful request; response omitted')
        self.assertFalse(me.get('data', {}).get('mustChangePassword'))
        self.assertIn('OBS_SECURITY_AUDIT_READ', me.get('data', {}).get('permissions', []))

        audit_status, _headers, audit = fresh.request('/api/v1/security/audit-events?size=50')
        self.assertEqual(audit_status, 200, 'Expected successful request; response omitted')
        rows = audit.get('data', {}).get('content', [])
        actions = {row.get('action') for row in rows}
        self.assertIn('LOGIN_SUCCESS', actions, actions)
        # 只有 HTTP 驱动的事件要求可归因；BOOTSTRAP_ADMIN_CREATED 这类启动期事件本来不属于
        # 任何请求，request_id/client_ip 为空才是诚实的（41 §11 的"请求关联 ID"针对请求）。
        http_driven = [row for row in rows if row.get('action') in HTTP_ATTRIBUTED_ACTIONS]
        self.assertTrue(http_driven, f'应至少有一条 HTTP 驱动的审计：{actions}')
        for row in http_driven:
            self.assertTrue(row.get('requestId'), f'HTTP 事件缺 request_id：{row.get("action")}')
            self.assertTrue(row.get('clientIp'), f'经可信代理后 client_ip 必须可归因：{row.get("action")}')

        logout_status, _headers, _body = fresh.request(
            '/api/v1/auth/logout', 'POST', b'',
            {'X-XSRF-TOKEN': fresh.cookie('XSRF-TOKEN').value})
        self.assertEqual(logout_status, 200)
        after = ProbeClient(self.base)
        after.csrf_token()
        self.assertEqual(after.login(NEW_PASSWORD)[0], 200, '注销后应能重新登录')
        _s, _h, audit2 = after.request('/api/v1/security/audit-events?size=50')
        self.assertIn('LOGOUT', {row.get('action') for row in audit2.get('data', {}).get('content', [])},
                      '注销必须落审计（41 §11）')


if __name__ == '__main__':
    unittest.main(verbosity=2)
