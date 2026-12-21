#!/usr/bin/env python3
"""AI 洞察自有窗口后端入口（1030 F-4）。

背景：DIAG / UI 窗口的三个驱动（window_p_driver.py / window_si_driver.py /
ui_setup_driver.py）都硬编码 19090 且**只等待、不自启**后端——没有这个入口，
它们只能空转等 12 分钟然后报「环境错误」。官方 runner 里唯一会自启自有后端的
是 IsolatedIngest，它此前被 F-1（pptx 独占）卡死，形成闭环阻塞。

本脚本只做一件事：按 S2 预案口径起一个**自有**后端窗口，并留下可核验的账。

  指纹：冻结 release jar（默认 rel-20261028-170206-t13v2），记录 sha256；
  隔离：独立 H2 库（默认 tmp/test/h127/authwin，AUTO_SERVER=TRUE 供外部核对）；
  端口：19090 业务 / 19092 管理（与驱动硬编码一致）；
  账号：空库时用 OBS_BOOTSTRAP_ADMIN_* 播种（非空库时 Spring 自己跳过，不重复造）；
  证据：<evidence>/window-backend.json + append-only pid-ledger.jsonl；
  纪律：端口被占一律拒绝（不杀占用者）；不打日志里的凭据值。

用法：
  python window-backend-launch.py                       # 起窗口后端并等到 health UP
  python window-backend-launch.py --wait-seconds 480
  python window-backend-launch.py --stop                # 按账本停（核验 exePath+startUtc）
  python window-backend-launch.py --status              # 只查状态

退出码：0 成功；2 参数/环境错误；3 端口被占；4 启动后未达 UP；5 停止失败。
"""
from __future__ import annotations

import argparse
import base64
import datetime as dt
import hashlib
import json
import os
import secrets
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', '..'))
DEFAULT_JAR = os.path.join(REPO, 'tmp', 'test', 'releases', 'rel-20261028-170206-t13v2',
                           'observability-backend-0.1.0-SNAPSHOT.jar')
DEFAULT_JAVA = r'C:\Program Files\Eclipse Adoptium\jdk-17.0.19.10-hotspot\bin\java.exe'
# 窗口前端 dev server 的默认来源；产品 application.yml 的白名单里没有 18765。
DEFAULT_UI_ORIGINS = ('http://127.0.0.1:18765,http://localhost:18765,'
                      'http://127.0.0.1:8765,http://localhost:8765')
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def now_iso() -> str:
    return dt.datetime.now().astimezone().isoformat(timespec='seconds')


def port_open(port: int, host: str = '127.0.0.1', timeout: float = 0.6) -> bool:
    s = socket.socket()
    s.settimeout(timeout)
    try:
        s.connect((host, port))
        return True
    except OSError:
        return False
    finally:
        s.close()


def netstat_owner(port: int) -> str:
    """不杀占用者，只报它是谁——拒绝接管未知实例。"""
    try:
        out = subprocess.run(['netstat', '-ano'], capture_output=True, text=True, timeout=20).stdout
    except Exception:
        return 'owner-unknown'
    pids = set()
    for line in out.splitlines():
        parts = line.split()
        if len(parts) >= 5 and parts[1].endswith(':%d' % port) and parts[3].upper() == 'LISTENING':
            pids.add(parts[4])
    return ','.join(sorted(pids)) or 'owner-unknown'


def sha256_of(path: str) -> str:
    h = hashlib.sha256()
    with open(path, 'rb') as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def process_start_utc(pid: int) -> str | None:
    """用 PowerShell 取进程创建时间（python 自身无跨平台等值 API）。"""
    ps = ('$p = Get-Process -Id {0} -ErrorAction SilentlyContinue; '
          'if ($p) {{ $p.StartTime.ToUniversalTime().ToString("o") }}').format(pid)
    try:
        r = subprocess.run(['pwsh', '-NoProfile', '-Command', ps], capture_output=True, text=True, timeout=30)
        v = (r.stdout or '').strip()
        return v or None
    except Exception:
        return None


def exe_path(pid: int) -> str | None:
    ps = ('$p = Get-Process -Id {0} -ErrorAction SilentlyContinue; '
          'if ($p) {{ try {{ $p.Path }} catch {{ }} }}').format(pid)
    try:
        r = subprocess.run(['pwsh', '-NoProfile', '-Command', ps], capture_output=True, text=True, timeout=30)
        v = (r.stdout or '').strip()
        return v or None
    except Exception:
        return None


def ledger_append(path: str, record: dict) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'a', encoding='utf-8') as fh:
        fh.write(json.dumps(record, ensure_ascii=False) + '\n')


def ledger_read(path: str) -> list[dict]:
    if not os.path.exists(path):
        return []
    rows = []
    with open(path, encoding='utf-8') as fh:
        for line in fh:
            line = line.strip()
            if not line:
                continue
            try:
                rows.append(json.loads(line))
            except json.JSONDecodeError:
                continue
    return rows


def active_starts(rows: list[dict]) -> dict[int, dict]:
    """start 且未被 stop 覆盖的 pid —— 历史只追加，不覆盖。"""
    started: dict[int, dict] = {}
    for row in rows:
        pid = row.get('pid')
        if not isinstance(pid, int):
            continue
        if row.get('event') == 'start':
            started[pid] = row
        elif row.get('event') == 'stop':
            started.pop(int(row.get('pid')), None)
    return started


def health_state(port: int, user: str, password: str) -> tuple[int | None, str | None]:
    """先无鉴权探，再带 Basic。

    实测（1030）：/actuator/health 对「无 Authorization」返回 200，对「带错误 Basic」
    返回 401。所以把 Basic 当默认探测方式会永远看不到 UP（也让 window_p_driver 空转 12 分钟）。
    """
    def _get(headers):
        req = urllib.request.Request('http://127.0.0.1:%d/actuator/health' % port, headers=headers)
        try:
            with OPENER.open(req, timeout=5) as resp:
                body = resp.read().decode('utf-8', 'replace')
                try:
                    return resp.status, json.loads(body).get('status')
                except json.JSONDecodeError:
                    return resp.status, None
        except urllib.error.HTTPError as exc:
            return exc.code, None
        except Exception:
            return None, None

    status, health = _get({})
    if status == 200:
        return status, health
    auth = base64.b64encode(('%s:%s' % (user, password)).encode()).decode()
    return _get({'Authorization': 'Basic ' + auth})


def cmd_status(args) -> int:
    rows = ledger_read(args.ledger)
    active = active_starts(rows)
    print('active entries: %d' % len(active))
    for pid, row in active.items():
        alive = os.path.exists('/proc/%d' % pid) or subprocess.run(
            ['pwsh', '-NoProfile', '-Command', 'if (Get-Process -Id %d -ErrorAction SilentlyContinue) {"1"}' % pid],
            capture_output=True, text=True).stdout.strip() == '1'
        print('  pid=%s alive=%s ports=%s exe=%s' % (pid, alive, row.get('ports'), row.get('exePath')))
    st, health = health_state(args.mgmt_port, args.mgmt_user, args.mgmt_password)
    print('health: http=%s status=%s (port %d)' % (st, health, args.mgmt_port))
    return 0


def cmd_stop(args) -> int:
    rows = ledger_read(args.ledger)
    active = active_starts(rows)
    if not active:
        print('[stop] no active start record; nothing to do')
        return 0
    failures = 0
    for pid, row in active.items():
        live_exe = exe_path(pid)
        live_start = process_start_utc(pid)
        if live_exe is None and live_start is None:
            print('[stop] pid=%d already gone' % pid)
            ledger_append(args.ledger, {
                'event': 'stop', 'pid': pid, 'createdAt': now_iso(), 'exePath': row.get('exePath'),
                'owner': 'aic-window', 'parentPid': row.get('parentPid'), 'ports': row.get('ports'),
                'requestedBy': 'window-backend-launch --stop', 'actualExit': 'not-found',
            })
            continue
        # 核验：路径与启动时间都必须与账本一致，否则拒停（PID 复用防护）
        if (row.get('exePath') and live_exe and
                os.path.normcase(os.path.abspath(live_exe)) != os.path.normcase(os.path.abspath(row['exePath']))):
            print('[stop][KEEP] pid=%d exe mismatch: ledger=%s live=%s' % (pid, row.get('exePath'), live_exe))
            failures += 1
            continue
        if row.get('startUtc') and live_start and row['startUtc'] != live_start:
            print('[stop][KEEP] pid=%d startUtc mismatch: ledger=%s live=%s' % (pid, row['startUtc'], live_start))
            failures += 1
            continue
        actual = None
        try:
            subprocess.run(['taskkill', '/PID', str(pid)], capture_output=True, text=True, timeout=30)
            deadline = time.time() + 30
            while time.time() < deadline:
                if not port_open(args.port) and not port_open(args.mgmt_port):
                    break
                time.sleep(0.5)
            subprocess.run(['taskkill', '/PID', str(pid), '/F'], capture_output=True, text=True, timeout=30)
            alive = subprocess.run(
                ['pwsh', '-NoProfile', '-Command',
                 'if (Get-Process -Id %d -ErrorAction SilentlyContinue) {"1"} else {"0"}' % pid],
                capture_output=True, text=True).stdout.strip() == '1'
            actual = 'alive-after-kill' if alive else 0
        except Exception as exc:  # noqa: BLE001
            actual = 'error:%s' % exc
        print('[stop] pid=%d actualExit=%s' % (pid, actual))
        ledger_append(args.ledger, {
            'event': 'stop', 'pid': pid, 'createdAt': now_iso(), 'exePath': row.get('exePath'),
            'owner': 'aic-window', 'parentPid': row.get('parentPid'), 'ports': row.get('ports'),
            'requestedBy': 'window-backend-launch --stop', 'actualExit': actual,
        })
        if actual != 0:
            failures += 1
    return 0 if failures == 0 else 5


def seed_ops_admin(api_port: int, bootstrap_user: str, bootstrap_password: str,
                   ops_user: str, ops_password: str, ops_roles: list[str] | None = None,
                   ops_initial_password: str | None = None,
                   credentials_dir: str | None = None) -> dict:
    """用 bootstrap 管理员建出 window_p_driver 需要的 h127-ops（ADMIN）。

    为什么需要这一步：UI 驱动与 DIAG 驱动对「管理员账号」的期望不一致——
      ui_setup_driver.py      → bootstrap（由调用者提供）
      window_p_driver.py      → ops（管理口 Basic 单独配置）
    非空库不能再次 bootstrap（SecurityBootstrapInitializer 以 userRepository.count()>0 跳过），
    所以第二个管理员只能由第一个通过 API 建出来。
    """
    import http.cookiejar
    if not ops_initial_password:
        ops_initial_password = 'T4!p' + secrets.token_hex(18)

    class Client:
        def __init__(self):
            self.jar = http.cookiejar.CookieJar()
            self.op = urllib.request.build_opener(
                urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(self.jar))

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
            if method not in ('GET', 'HEAD') and data is not None:
                token = self.csrf()
                if token:
                    headers['X-XSRF-TOKEN'] = token
            request = urllib.request.Request('http://127.0.0.1:%d%s' % (api_port, path),
                                             data=data, headers=headers, method=method)
            try:
                with self.op.open(request, timeout=30) as resp:
                    return resp.status, resp.read(3000).decode('utf-8', 'replace')
            except urllib.error.HTTPError as exc:
                return exc.code, exc.read(3000).decode('utf-8', 'replace')
            except Exception as exc:  # noqa: BLE001
                return None, str(exc)

    client = Client()
    client.req('GET', '/api/v1/auth/csrf')
    login_code, login_body = client.req('POST', '/api/v1/auth/login',
                                        form={'username': bootstrap_user, 'password': bootstrap_password})
    result = {'bootstrapUser': bootstrap_user, 'login': login_code, 'created': None, 'createHttp': None}
    if login_code != 200:
        result['error'] = 'bootstrap login failed: %s %s' % (login_code, login_body[:160])
        return result

    # R127：bootstrap 自己也可能带 mustChangePassword=true（空库播种必然如此）。
    # 这个标记下 MustChangePasswordFilter 把 /api/v1/** 全拒成 403001 —— 不改密就建不了号。
    must_change = False
    try:
        must_change = bool((json.loads(login_body).get('data') or {}).get('mustChangePassword'))
    except Exception:  # noqa: BLE001
        must_change = False
    result['bootstrapMustChange'] = must_change
    if must_change:
        rotated = bootstrap_password + '-rotated'
        code_ch, body_ch = client.req('POST', '/api/v1/auth/change-password',
                                      body={'oldPassword': bootstrap_password, 'newPassword': rotated})
        result['bootstrapChangePassword'] = code_ch
        if code_ch != 200:
            result['error'] = 'bootstrap change-password failed: %s %s' % (code_ch, body_ch[:160])
            return result
        relog = Client()
        relog.req('GET', '/api/v1/auth/csrf')
        code2, body2 = relog.req('POST', '/api/v1/auth/login',
                                 form={'username': bootstrap_user, 'password': rotated})
        result['bootstrapRelogin'] = code2
        if code2 != 200:
            result['error'] = 'bootstrap relogin after change failed: %s %s' % (code2, body2[:160])
            return result
        client = relog
        if credentials_dir:
            try:
                os.makedirs(credentials_dir, exist_ok=True)
                io.open(os.path.join(credentials_dir, 'bootstrap-pass.txt'), 'w',
                        encoding='utf-8', newline='\n').write(rotated + '\n')
                result['bootstrapPassFile'] = os.path.join(credentials_dir, 'bootstrap-pass.txt')
            except Exception as exc:  # noqa: BLE001
                result['bootstrapPassFileError'] = str(exc)
    def create_user():
        return client.req('POST', '/api/v1/security/users',
                          body={'username': ops_user, 'displayName': ops_user,
                                'password': ops_initial_password,
                                'roles': (ops_roles or ['SUPER_ADMIN'])})

    code, body = create_user()
    result['createHttp'] = code
    result['created'] = code in (200, 201)
    if code not in (200, 201):
        # 已存在：改用 reset-password 把临时密码重置回初始值，再走「登录 + 改密」。
        # （没有 DELETE 接口；实测 DELETE /{id} → 403，不要在这上面绕。）
        listing = client.req('GET', '/api/v1/security/users?size=200')
        items = []
        try:
            data = json.loads(listing[1])['data']
            items = data if isinstance(data, list) else data.get('content', [])
        except Exception:
            items = []
        target = next((u for u in items if u.get('username') == ops_user), None)
        if not target:
            result['createBody'] = body[:200]
            return result
        result['existingUser'] = target.get('id')
        reset = client.req('POST', '/api/v1/security/users/%s/reset-password' % target['id'],
                           body={'temporaryPassword': ops_initial_password,
                                 'version': target.get('version')})
        result['resetHttp'] = reset[0]
        if reset[0] not in (200, 201):
            result['resetBody'] = reset[1][:200]
            return result
        result['created'] = True  # 语义：账号已可用（重置即等价于「可登录的初始态」）

    # 新建账号带「首次登录必须改密」标记，此时 Basic 认证一律 401
    # （1030 实测：ops 建好但 Basic 仍 401，garbage 与无凭据也是 401）。
    # 必须像 ui_setup_driver 那样先登录、再改到最终密码，账号才真正可用。
    ops = Client()
    ops.req('GET', '/api/v1/auth/csrf')
    first = ops.req('POST', '/api/v1/auth/login',
                    form={'username': ops_user, 'password': ops_initial_password})[0]
    result['opsFirstLogin'] = first
    if first == 200:
        change = ops.req('POST', '/api/v1/auth/change-password',
                         body={'oldPassword': ops_initial_password, 'newPassword': ops_password})[0]
        result['opsChangePassword'] = change
    return result


def cmd_start(args) -> int:
    jar = os.path.abspath(args.jar)
    if not os.path.isfile(jar):
        print('[fail] jar missing: %s' % jar)
        return 2
    java = args.java if os.path.isfile(args.java) else 'java'
    db_dir = os.path.abspath(args.db_dir)
    os.makedirs(db_dir, exist_ok=True)
    db_file = os.path.join(db_dir, args.db_name)
    db_url = 'jdbc:h2:file:%s;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE' % db_file.replace('\\', '/')
    os.makedirs(args.evidence_dir, exist_ok=True)

    occupied = [p for p in (args.port, args.mgmt_port) if port_open(p)]
    if occupied:
        for p in occupied:
            print('[fail] port %d already listening (owner pid=%s); refusing to take over' % (p, netstat_owner(p)))
        return 3

    jar_sha = sha256_of(jar)
    log_out = os.path.join(args.evidence_dir, 'window-backend.console.log')
    log_err = os.path.join(args.evidence_dir, 'window-backend.error.log')
    env = os.environ.copy()
    env['NO_PROXY'] = '*'
    env['no_proxy'] = '*'
    for key in ('HTTP_PROXY', 'HTTPS_PROXY', 'http_proxy', 'https_proxy'):
        env.pop(key, None)
    # CORS：产品默认白名单只有 3000/5173/8765（见 application.yml app.cors.allowed-origins），
    # 旁路窗口的前端 dev server 在 18765 ⇒ 浏览器打 POST /api/v1/auth/login 会得
    # 403 {"code":403002,"message":"Invalid CORS request"}，表象极像「口令错」。
    # 1030 实测踩过：UI 门三个用例全挂在登录页。这里给窗口兜一层默认白名单，
    # 调用方显式设置 OBS_CORS_ALLOWED_ORIGINS 时以调用方为准。
    if not env.get('OBS_CORS_ALLOWED_ORIGINS'):
        env['OBS_CORS_ALLOWED_ORIGINS'] = DEFAULT_UI_ORIGINS
    # 空库才播种（Spring 侧以 userRepository.count()>0 自行跳过）；值只进环境，不进命令行/证据
    env['OBS_BOOTSTRAP_ADMIN_USERNAME'] = args.admin_user
    env['OBS_BOOTSTRAP_ADMIN_PASSWORD'] = args.admin_password
    # 管理端口的 Basic 是**独立运维凭据**（SecurityConfig → management.security.*），
    # 与用户库无关。1030 实测：拿库里的 h127-ops 打 /actuator/health 恒 401，
    # 因为管理端口压根不查用户表。window_p_driver 硬编码的正是这组值。
    # 走环境变量而不是 --management.security.password=...：命令行会出现在进程列表里。
    env['MANAGEMENT_SECURITY_USERNAME'] = args.mgmt_user
    env['MANAGEMENT_SECURITY_PASSWORD'] = args.mgmt_password
    # 摄入令牌：不注入时后端 fail-closed，任何 OTLP 投递（含正确 Bearer）都是 401
    # ——1030 实测：九格三正格全 401，先误判成「令牌不匹配」，实为「后端没有权威值」。
    ingest_token = None
    if os.path.isfile(args.ingest_token_file):
        ingest_token = open(args.ingest_token_file, encoding='utf-8').read().strip()
    if not ingest_token:
        print('[fail] ingest token unavailable: %s' % args.ingest_token_file)
        return 2
    # 指标查询源：默认 prometheus，而**本 run 没有 prometheus**。若不显式设成 sql，
    # /metrics/query（九格用它做"本格身份/固定标签"校验）会去问一个不存在的
    # prometheus，返回非 0 退出 —— 表现为九格全红，却与持久化本身无关。
    env['OBS_METRIC_QUERY_SOURCE'] = args.metric_query_source
    env['OBS_PROMETHEUS_ENABLED'] = ('true' if args.metric_query_source == 'prometheus'
                                     else 'false')
    env['OBS_INGEST_TOKEN'] = ingest_token
    env['OBS_E2E_INGEST_TOKEN'] = ingest_token
    env['BANK_OBS_INGEST_TOKEN'] = ingest_token

    argv = [
        java, '-jar', jar,
        '--server.port=%d' % args.port,
        '--management.server.port=%d' % args.mgmt_port,
        '--spring.datasource.url=%s' % db_url,
        '--spring.h2.console.enabled=false',
        '--logging.file.name=%s' % os.path.join(args.evidence_dir, 'window-backend.app.log'),
    ]
    print('[start] jar=%s' % jar)
    print('[start] sha256=%s' % jar_sha)
    print('[start] db=%s' % db_url)
    started_at = now_iso()
    with open(log_out, 'w', encoding='utf-8') as out, open(log_err, 'w', encoding='utf-8') as err:
        proc = subprocess.Popen(argv, stdout=out, stderr=err, cwd=REPO, env=env,
                                creationflags=getattr(subprocess, 'CREATE_NEW_PROCESS_GROUP', 0))
    print('[start] pid=%d' % proc.pid)
    ledger_append(args.ledger, {
        'event': 'start', 'pid': proc.pid, 'createdAt': started_at, 'exePath': exe_path(proc.pid),
        'owner': 'aic-window', 'parentPid': os.getpid(), 'ports': [args.port, args.mgmt_port],
        'requestedBy': 'window-backend-launch', 'jar': jar, 'jarSha256': jar_sha,
        'dbUrl': db_url, 'startUtc': process_start_utc(proc.pid),
    })

    deadline = time.time() + args.wait_seconds
    probes = []
    st = health = None
    while time.time() < deadline:
        if proc.poll() is not None:
            print('[fail] backend exited early code=%s' % proc.returncode)
            print('[fail] see %s / %s' % (log_out, log_err))
            return 4
        st, health = health_state(args.mgmt_port, args.mgmt_user, args.mgmt_password)
        probes.append({'at': now_iso(), 'http': st, 'status': health})
        print('[wait] %s http=%s status=%s' % (now_iso(), st, health))
        if st == 200 and (health in (None, 'UP')):
            break
        time.sleep(args.poll_seconds)

    record = {
        'schemaVersion': 'aic-window-backend/1',
        'runId': args.run_id,
        'jar': jar,
        'jarSha256': jar_sha,
        'dbUrl': db_url,
        'dbFile': db_file,
        'ports': {'api': args.port, 'management': args.mgmt_port},
        'pid': proc.pid,
        'exePath': exe_path(proc.pid),
        'startUtc': process_start_utc(proc.pid),
        'startedAt': started_at,
        'health': {'http': st, 'status': health},
        'probes': probes,
        'ready': bool(st == 200 and health in (None, 'UP')),
        'logs': {'console': log_out, 'error': log_err},
        'note': ('非空库时 Spring 跳过 bootstrap（userRepository.count()>0），'
                 '不会覆盖既有账号；凭据只经环境变量传入，未写入本文件'),
    }
    if record['ready'] and not args.no_seed_ops:
        seed = seed_ops_admin(args.port, args.admin_user, args.admin_password,
                              args.ops_user, args.ops_password, [r.strip() for r in args.ops_roles.split(',') if r.strip()],
                              credentials_dir=os.path.join(os.path.dirname(os.path.abspath(args.evidence_dir)), 'credentials')
                              if getattr(args, 'evidence_dir', None) else None)
        record['seeding'] = seed
        print('[seed] bootstrap login=%s create %s=%s' % (seed['login'], args.ops_user, seed['createHttp']))
        st2, health2 = health_state(args.mgmt_port, args.mgmt_user, args.mgmt_password)
        record['seeding']['opsMgmtProbe'] = {'http': st2, 'status': health2}
        print('[seed] ops Basic on mgmt port -> http=%s status=%s' % (st2, health2))
    out_path = os.path.join(args.evidence_dir, 'window-backend.json')
    with open(out_path, 'w', encoding='utf-8') as fh:
        json.dump(record, fh, ensure_ascii=False, indent=1)
    print('[evidence] %s' % out_path)
    if not record['ready']:
        print('[fail] backend not UP within %ds; tail %s:' % (args.wait_seconds, log_out))
        try:
            with open(log_out, encoding='utf-8', errors='replace') as fh:
                for line in fh.readlines()[-20:]:
                    print('   ' + line.rstrip())
        except OSError:
            pass
        return 4
    print('[ready] pid=%d api=%d mgmt=%d' % (proc.pid, args.port, args.mgmt_port))
    if args.hold_seconds > 0:
        # 本工具会话结束时子进程会被连带回收（1030 实测：证据刚写完 java 就没了）。
        # 窗口期间用 --hold-seconds 让发起进程常驻，java 才会活到 --stop。
        print('[hold] staying alive up to %ds (pid=%d)' % (args.hold_seconds, proc.pid))
        deadline = time.time() + args.hold_seconds
        while time.time() < deadline:
            if proc.poll() is not None:
                print('[hold] backend exited code=%s' % proc.returncode)
                return 4
            time.sleep(5)
        print('[hold] hold window elapsed; backend left running (use --stop)')
    return 0


def main() -> int:
    # 后台跑时 stdout 若被缓冲，进度就看不到（1030 实测：Tee 到文件 60s 仍是空文件）
    try:
        sys.stdout.reconfigure(line_buffering=True)
    except Exception:
        pass
    ap = argparse.ArgumentParser()
    ap.add_argument('--jar', default=DEFAULT_JAR)
    ap.add_argument('--java', default=DEFAULT_JAVA)
    ap.add_argument('--db-dir', default=os.path.join(REPO, 'tmp', 'test', 'h127'))
    # 默认用新库：authwin.mv.db 是 1029 的既有证据（非空库 ⇒ Spring 跳过 bootstrap，
    # 里面没有本轮的 h127-ops），复用它会让窗口拿不到账号。要复用旧库请显式 --db-name authwin。
    ap.add_argument('--db-name', default='s2win')
    ap.add_argument('--port', type=int, default=19090)
    ap.add_argument('--mgmt-port', type=int, default=19092)
    ap.add_argument('--evidence-dir', default=os.path.join(REPO, 'tmp', 'test', 'h127', 'window-backend'))
    ap.add_argument('--run-id', default=time.strftime('aic-window-%Y%m%d-%H%M%S'))
    ap.add_argument('--admin-user', default='h127-bootstrap')
    ap.add_argument('--admin-password', default=os.environ.get('OBS_BOOTSTRAP_ADMIN_PASSWORD', ''), help='默认取 OBS_BOOTSTRAP_ADMIN_PASSWORD')
    # 第二个管理员：DIAG 驱动的管理口 Basic 用它（见 seed_ops_admin 注释）
    ap.add_argument('--ops-user', default='h127-ops')
    ap.add_argument('--ops-password', default=os.environ.get('OBS_E2E_OPS_PASSWORD', ''), help='默认取 OBS_E2E_OPS_PASSWORD')
    # 角色码必须是库里真实存在的：1030 实测只有 AUDITOR / OPERATOR / SUPER_ADMIN / VIEWER
    # （传 'ADMIN' 会得到 400 UNKNOWN_ROLE_CODE）。
    ap.add_argument('--ops-roles', default='SUPER_ADMIN')
    # 管理端口 Basic 与运维账号分开配置，驱动须使用同一管理端口凭据。
    ap.add_argument('--mgmt-user', default='h127-ops')
    ap.add_argument('--mgmt-password', default=os.environ.get('OBS_ACTUATOR_PASSWORD', ''), help='默认取 OBS_ACTUATOR_PASSWORD')
    ap.add_argument('--ingest-token-file',
                    default=os.path.join(REPO, 'observability', 'backend', 'data', 'obs-ingest-token.txt'))
    ap.add_argument('--metric-query-source', choices=['sql', 'prometheus'], default='sql',
                    help='本 run 无 prometheus 时必须是 sql，否则指标查询走空源')
    ap.add_argument('--no-seed-ops', action='store_true')
    ap.add_argument('--wait-seconds', type=int, default=480)
    ap.add_argument('--poll-seconds', type=float, default=5.0)
    ap.add_argument('--stop', action='store_true')
    ap.add_argument('--status', action='store_true')
    ap.add_argument('--hold-seconds', type=int, default=0,
                    help='就绪后常驻 N 秒（工具会话结束会回收子进程；窗口期用它撑住）')
    ap.add_argument('--seed-ops-only', action='store_true',
                    help='不启动后端，只对已在跑的后端补建 ops 管理员')
    args = ap.parse_args()
    args.ledger = os.path.join(args.evidence_dir, 'pid-ledger.jsonl')
    if args.status:
        return cmd_status(args)
    if args.stop:
        return cmd_stop(args)
    if not args.admin_password.strip() or not args.mgmt_password.strip():
        ap.error('Set OBS_BOOTSTRAP_ADMIN_PASSWORD and OBS_ACTUATOR_PASSWORD for this isolated window')
    if (args.seed_ops_only or not args.no_seed_ops) and not args.ops_password.strip():
        ap.error('Set OBS_E2E_OPS_PASSWORD for ops account setup')
    if args.seed_ops_only:
        seed = seed_ops_admin(args.port, args.admin_user, args.admin_password,
                              args.ops_user, args.ops_password, [r.strip() for r in args.ops_roles.split(',') if r.strip()],
                              credentials_dir=os.path.join(os.path.dirname(os.path.abspath(args.evidence_dir)), 'credentials')
                              if getattr(args, 'evidence_dir', None) else None)
        print(json.dumps(seed, ensure_ascii=False, indent=1))
        st, health = health_state(args.mgmt_port, args.mgmt_user, args.mgmt_password)
        print('[probe] ops Basic -> http=%s status=%s' % (st, health))
        return 0 if seed.get('created') or seed.get('createHttp') in (200, 201) else 5
    return cmd_start(args)


if __name__ == '__main__':
    sys.exit(main())
