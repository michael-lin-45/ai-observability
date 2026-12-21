"""窗口身份初始化：把"首改密 → 建运维账号 → 改运维密码"这条真实运维路径走完。

为什么必须有这一步（1030 实测）：`MustChangePasswordFilter` 在 `mustChangePassword=true`
时把 `/api/v1/**` 全部拒成 `403 {"code":403001}`，只放行
`/auth/{me,change-password,logout,csrf}`。bootstrap 账号由
`SecurityBootstrapInitializer.createBootstrapAdmin(...).mustChangePassword(true)` 建出，
所以"新库第一次跑"必然处于这个状态：
  * `GET /api/v1/metrics/catalog` → 403（看着像权限不足，其实是没改密）
  * `POST /api/v1/security/users`（建 h127-ops）→ 403（同上）
另有一类**与改密无关**的 403：`SecurityConfig` 末尾
`.requestMatchers("/api/v1/**", "/v1/**").denyAll()`，用户管理真实映射是
`/api/v1/security/users`（UserAdminController，`@PreAuthorize('OBS_USER_WRITE')`）；
打 `/api/v1/users` 这种不存在的前缀会落到 denyAll ⇒ 恒 403（1031 曾误判为权限缺陷）。
排除过程见报告 §12.4；用 TRACE 才看到拒绝来自第 21/22 个过滤器，而不是授权规则。

流程（每一步都回核，不假设成功）：
  1. 用当前密码登录 bootstrap；
  2. 改密（旧→新），并回写 `<run>/credentials/bootstrap-pass.txt`；
  3. 用新密码重登，确认 `mustChangePassword=false`；
  4. 建运维账号（默认 h127-ops，SUPER_ADMIN）；
  5. 运维账号首登，改密后回写受控的运维凭据文件；
  6. 断言：`GET /api/v1/metrics/catalog` 与 `/api/v1/sessions` 均 200。

注意（R127）：`window-backend-launch.py` 的播种器已经内置"bootstrap 先首改密 → 再建 h127-ops"，
正常窗口不需要再跑本脚本。只有在"后端不是用那个启动器起的"时，才用它补这一步；
此时 bootstrap 口令可能已被轮换（`<run>/credentials/bootstrap-pass.txt`），默认值会 401。

用法：
    python window-identity-setup.py --run-dir tmp/test/h127-1031-win1
    python window-identity-setup.py --run-dir ... --check-only
"""
import argparse
import http.cookiejar
import io
import json
import os
import secrets
import sys
import urllib.error
import urllib.parse
import urllib.request

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..', '..'))
OPENER = urllib.request.ProxyHandler({})

DEFAULT_BOOTSTRAP_PASS = os.environ.get('OBS_BOOTSTRAP_ADMIN_PASSWORD', '')
WINDOW_BOOTSTRAP_PASS = os.environ.get('OBS_E2E_ADMIN_NEW_PASSWORD') or 'T4!p' + secrets.token_hex(18)
OPS_USER = 'h127-ops'
OPS_INITIAL_PASS = 'T4!p' + secrets.token_hex(18)
OPS_FINAL_PASS = os.environ.get('OBS_E2E_OPS_PASSWORD') or 'T4!p' + secrets.token_hex(18)


class Client:
    def __init__(self, base):
        self.base = base.rstrip('/')
        self.jar = http.cookiejar.CookieJar()
        self.op = urllib.request.build_opener(OPENER,
                                              urllib.request.HTTPCookieProcessor(self.jar))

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
        except Exception as e:  # noqa: BLE001
            return None, '%s: %s' % (type(e).__name__, e)

    def login(self, user, password):
        self.req('GET', '/api/v1/auth/csrf')
        code, body = self.req('POST', '/api/v1/auth/login',
                              form={'username': user, 'password': password})
        doc = {}
        try:
            doc = json.loads(body).get('data') or {}
        except Exception:  # noqa: BLE001
            pass
        return code, doc


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--run-dir', required=True)
    ap.add_argument('--base', default='http://127.0.0.1:19090')
    ap.add_argument('--check-only', action='store_true')
    a = ap.parse_args()

    run_dir = os.path.abspath(a.run_dir)
    cred = os.path.join(run_dir, 'credentials')
    boot_file = os.path.join(cred, 'bootstrap-pass.txt')
    ops_file = os.path.join(cred, 'ops-pass.txt')
    os.makedirs(cred, exist_ok=True)

    def read_pw(p, default):
        if os.path.isfile(p):
            v = io.open(p, encoding='utf-8').read().strip()
            if v:
                return v
        return default

    def write_pw(p, v):
        io.open(p, 'w', encoding='utf-8', newline='\n').write(v + '\n')

    boot_cur = read_pw(boot_file, DEFAULT_BOOTSTRAP_PASS)
    steps = []
    if a.check_only:
        print(json.dumps({'verdict': 'CHECK-ONLY', 'base': a.base,
                          'bootstrapUser': 'h127-bootstrap', 'opsUser': OPS_USER,
                          'bootstrapPassFile': os.path.relpath(boot_file, REPO)},
                         ensure_ascii=False))
        return 0

    if not boot_cur.strip():
        ap.error('Supply OBS_BOOTSTRAP_ADMIN_PASSWORD or a saved window credential')
    c = Client(a.base)
    code, who = c.login('h127-bootstrap', boot_cur)
    steps.append({'step': 'login-bootstrap', 'http': code,
                  'mustChangePassword': who.get('mustChangePassword')})
    if code != 200:
        print(json.dumps({'verdict': 'FAIL', 'steps': steps,
                          'error': 'bootstrap login failed'}, ensure_ascii=False, indent=1))
        return 2

    if who.get('mustChangePassword'):
        new_pw = WINDOW_BOOTSTRAP_PASS
        code, body = c.req('POST', '/api/v1/auth/change-password',
                           body={'oldPassword': boot_cur, 'newPassword': new_pw})
        steps.append({'step': 'change-bootstrap-password', 'http': code,
                      'body': body[:160]})
        if code == 200:
            write_pw(boot_file, new_pw)
            boot_cur = new_pw
        # 无论成功与否，重登一次拿真实状态
        c2 = Client(a.base)
        code, who = c2.login('h127-bootstrap', boot_cur)
        steps.append({'step': 'relogin-bootstrap', 'http': code,
                      'mustChangePassword': who.get('mustChangePassword')})
        c = c2

    # 建运维账号：真实端点是 /api/v1/security/users（UserCreateRequest 只有四个字段，
    # mustChangePassword 由服务端强制置 true，不接受客户端传参）
    code, body = c.req('POST', '/api/v1/security/users',
                       body={'username': OPS_USER, 'displayName': OPS_USER,
                             'password': OPS_INITIAL_PASS,
                             'roles': ['SUPER_ADMIN']})
    steps.append({'step': 'create-ops', 'http': code, 'body': body[:200]})

    # 已存在（409）时由管理员重置临时口令 —— 幂等重跑必须能走到这里
    if code != 200:
        lcode, lbody = c.req('GET', '/api/v1/security/users?page=0&size=50&username=' + OPS_USER)
        target_id = None
        try:
            for row in (json.loads(lbody).get('data') or {}).get('content') or []:
                if row.get('username') == OPS_USER:
                    target_id = row.get('id')
                    break
        except Exception:  # noqa: BLE001
            pass
        steps.append({'step': 'lookup-ops', 'http': lcode, 'id': target_id})
        if target_id is not None:
            rcode, rbody = c.req('POST', '/api/v1/security/users/%s/reset-password' % target_id,
                                 body={'temporaryPassword': OPS_INITIAL_PASS})
            steps.append({'step': 'reset-ops-password', 'http': rcode, 'body': rbody[:200]})
            if rcode == 200:
                code = 200

    # 运维账号：首登（可能被强制改密）→ 改到驱动期望的密码
    oc = Client(a.base)
    code, owho = oc.login(OPS_USER, OPS_INITIAL_PASS)
    ops_logged_in = (code == 200)
    steps.append({'step': 'login-ops', 'http': code,
                  'mustChangePassword': owho.get('mustChangePassword')})
    if code == 200 and owho.get('mustChangePassword'):
        code2, body2 = oc.req('POST', '/api/v1/auth/change-password',
                              body={'oldPassword': OPS_INITIAL_PASS,
                                    'newPassword': OPS_FINAL_PASS})
        steps.append({'step': 'change-ops-password', 'http': code2, 'body': body2[:160]})
        if code2 == 200:
            write_pw(ops_file, OPS_FINAL_PASS)
    elif code == 200:
        # 已经不需要改密：密码就是初始值，直接固化到文件供驱动使用
        write_pw(ops_file, OPS_INITIAL_PASS)

    # 关键端点回核（这才是"能不能用"的判据，而不是登录 200）
    # 运维账号没建成时退回到 bootstrap 会话，避免把"没登录"的 401 当成"功能不可用"。
    probe = oc if ops_logged_in else c
    checks = {}
    for path in ('/api/v1/metrics/catalog', '/api/v1/sessions?page=0&size=1',
                 '/api/v1/traces?page=0&size=1'):
        checks[path] = probe.req('GET', path)[0]
    ok = all(v == 200 for v in checks.values())

    out = {'verdict': 'PASS' if ok else 'FAIL', 'base': a.base,
           'steps': steps, 'endpointChecks': checks,
           'opsPassFile': os.path.relpath(ops_file, REPO),
           'checkedWith': 'ops' if probe is oc else 'bootstrap',
           'note': ('mustChangePassword 状态下 MustChangePasswordFilter 会把 /api/v1/** 全拒成 403；'
                    '本脚本只做一次性的首改密与建号，不改产品代码。')}
    print(json.dumps(out, ensure_ascii=False, indent=1))
    return 0 if ok else 1


if __name__ == '__main__':
    sys.exit(main())
