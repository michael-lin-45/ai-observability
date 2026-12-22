"""Account setup shared by isolated, loopback-only AI insight test windows."""
import http.cookiejar
import json
import os
from pathlib import Path
import secrets
import sys
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, str(Path(__file__).resolve().parents[3] / 'scripts/observability'))
try:
    from private_local_file import require_private, write_private
finally:
    sys.path.pop(0)


class RejectRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def local_opener(*handlers):
    return urllib.request.build_opener(urllib.request.ProxyHandler({}), RejectRedirect(), *handlers)


def window_port(base):
    url = urllib.parse.urlsplit(base)
    if not url.port or base.rstrip('/') != f'http://127.0.0.1:{url.port}':
        raise ValueError('A numeric HTTP loopback address with a port is required')
    return url.port


def check_files(directory):
    folder = Path(directory)
    if folder.is_symlink() or getattr(folder, 'is_junction', lambda: False)():
        raise PermissionError('Expected an owned window directory')
    for name in ('bootstrap-pass.txt', 'ops-pass.txt'):
        target = folder / name
        if os.path.lexists(target):
            require_private(target)


def save_current(path, value):
    if not value.strip() or '\n' in value or '\r' in value:
        raise ValueError('Invalid credential format')
    existing = os.path.lexists(path)
    if existing:
        require_private(path)
    write_private(path, (value + '\n').encode('utf8'), replace=existing)


def generate():
    return 'T4!p' + secrets.token_hex(18)


class Client:
    def __init__(self, base):
        window_port(base)
        self.base = base.rstrip('/')
        self.jar = http.cookiejar.CookieJar()
        self.op = local_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def csrf(self):
        return next((c.value for c in self.jar if c.name == 'XSRF-TOKEN'), '')

    def req(self, method, path, body=None, form=None):
        headers = {}
        data = None
        if form is not None:
            data = urllib.parse.urlencode(form).encode()
            headers['Content-Type'] = 'application/x-www-form-urlencoded'
        elif body is not None:
            data = json.dumps(body).encode()
            headers['Content-Type'] = 'application/json'
        if method not in ('GET', 'HEAD') and data is not None and self.csrf():
            headers['X-XSRF-TOKEN'] = self.csrf()
        r = urllib.request.Request(self.base + path, data=data, headers=headers, method=method)
        try:
            with self.op.open(r, timeout=25) as resp:
                return resp.status, resp.read(400_000).decode('utf-8', 'replace')
        except urllib.error.HTTPError as e:
            return e.code, e.read(4000).decode('utf-8', 'replace')
        except OSError:
            return None, ''

    def login(self, user, password):
        self.req('GET', '/api/v1/auth/csrf')
        status, body = self.req('POST', '/api/v1/auth/login',
                                form={'username': user, 'password': password})
        if status != 200:
            return status, None
        data = parse(body).get('data')
        flag = data.get('mustChangePassword') if isinstance(data, dict) else None
        return status, flag if isinstance(flag, bool) else None


def parse(text):
    try:
        doc = json.loads(text)
    except ValueError:
        return {}
    return doc if isinstance(doc, dict) else {}


def provision(port, bootstrap_user, initial, ops_user, final, roles, directory, *, save_ops=False):
    # No response bodies in evidence. Only the newly authenticated ops client can run checks.
    state = dict(bootstrapUser=bootstrap_user, login=None, created=False, createHttp=None, verified=False)
    base = f'http://127.0.0.1:{port}'
    window_port(base)
    check_files(directory)
    folder = Path(directory)
    bootstrap = folder / 'bootstrap-pass.txt'
    ops = folder / 'ops-pass.txt'
    current = bootstrap.read_text(encoding='utf8').strip() if bootstrap.exists() else initial
    if not current or not final or bootstrap_user == ops_user:
        return state, None
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    admin = Client(base)
    state['login'], change = admin.login(bootstrap_user, current)
    state['bootstrapMustChange'] = change
    if state['login'] != 200 or change is None:
        return state, None
    if change:
        rotated = os.environ.get('OBS_E2E_ADMIN_NEW_PASSWORD') or generate()
        code, _ = admin.req('POST', '/api/v1/auth/change-password',
                            body={'oldPassword': current, 'newPassword': rotated})
        state['bootstrapChangePassword'] = code
        if code != 200:
            return state, None
        save_current(bootstrap, rotated)
        state['bootstrapPassFile'] = str(bootstrap)
        admin = Client(base)
        state['bootstrapRelogin'], change = admin.login(bootstrap_user, rotated)
        if state['bootstrapRelogin'] != 200 or change is not False:
            return state, None

    temporary = generate()
    code, body = admin.req('POST', '/api/v1/security/users',
                           body={'username': ops_user, 'displayName': ops_user,
                                 'password': temporary, 'roles': roles})
    state['createHttp'] = code
    if code == 409 and parse(body).get('message') == 'USERNAME_ALREADY_EXISTS':
        query = urllib.parse.urlencode({'size': 200, 'username': ops_user})
        status, listing = admin.req('GET', '/api/v1/security/users?' + query)
        data = parse(listing).get('data')
        items = data.get('content') if isinstance(data, dict) else data
        if status != 200 or not isinstance(items, list):
            return state, None
        matches = [u for u in items if isinstance(u, dict) and u.get('username') == ops_user]
        if len(matches) != 1 or type(matches[0].get('id')) is not int or type(matches[0].get('version')) is not int:
            return state, None
        target = matches[0]
        state['existingUser'] = target['id']
        code, _ = admin.req('POST', '/api/v1/security/users/%d/reset-password' % target['id'],
                            body={'temporaryPassword': temporary, 'version': target['version']})
        state['resetHttp'] = code
    if code not in (200, 201):
        return state, None
    state['created'] = True
    client = Client(base)
    state['opsFirstLogin'], change = client.login(ops_user, temporary)
    if state['opsFirstLogin'] != 200 or change is not True:
        return state, None
    code, _ = client.req('POST', '/api/v1/auth/change-password',
                         body={'oldPassword': temporary, 'newPassword': final})
    state['opsChangePassword'] = code
    if code != 200:
        return state, None
    client = Client(base)
    state['opsRelogin'], change = client.login(ops_user, final)
    if state['opsRelogin'] != 200 or change is not False:
        return state, None
    status, body = client.req('GET', '/api/v1/auth/me')
    data = parse(body).get('data')
    if status != 200 or not isinstance(data, dict) or data.get('username') != ops_user:
        return state, None
    if save_ops:
        save_current(ops, final)
        state['opsPassFile'] = str(ops)
    state['verified'] = True
    return state, client


def read_token(filename):
    path = Path(filename)
    require_private(path)
    value = path.read_text(encoding='utf8').strip()
    if not value or any(c.isspace() for c in value):
        raise ValueError('Invalid ingest credential format')
    return value
