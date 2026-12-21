#!/usr/bin/env python3
"""PERF-03 冷请求分段诊断观测窗口（1029）。

合同：docs/tests/observability/AI洞察-遗留整改-测试方案与用例-1022.md §9:164-174
  冷请求按段计时（排队/SQL/读取/映射/规则/序列化）+ JDBC 绑定及执行计划 + 未解释时间归因；
  重叠区间不直接相加，CPU/JFR 占比不冒墙钟占比；不实施未授权优化。
副本：tmp/test/h127/coldcopy/observability.mv.db（PERF-01 一致性副本，1.5GB，全程不触共享源）。
手段：JFR profile 采样（dumponexit）+ H2 TRACE_LEVEL_FILE=3（SQL 明细+绑定参数）+ 冷/热 overview 对齐 PERF-02。
输出：tmp/test/h127/perf03-phase-window.json + perf03.jfr + h2-trace.log。
"""
import base64
import http.cookiejar
import io
import json
import os
import socket
import secrets
import statistics
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request

ROOT = 'D:/GitHub/mobile-ai-bank-demo'
COPY = ROOT + '/tmp/test/h127/coldcopy/observability'
JAR = ROOT + '/tmp/test/releases/rel-20261028-170206-t13v2/observability-backend-0.1.0-SNAPSHOT.jar'
RUNDIR = ROOT + '/tmp/test/h127/perf03-window'
BASE = 'http://127.0.0.1:19090'
admin_login = os.environ.get('OBS_E2E_ADMIN_PASSWORD', '')
if not admin_login.strip():
    raise SystemExit('OBS_E2E_ADMIN_PASSWORD is required for the isolated database copy')
ops_user = 'h127-ops'
ops_key = 'K7!p' + secrets.token_hex(18)
OPS = base64.b64encode(f'{ops_user}:{ops_key}'.encode()).decode()
op = urllib.request.build_opener(urllib.request.ProxyHandler({}))
os.makedirs(RUNDIR, exist_ok=True)
out = {'generatedAt': time.strftime('%Y-%m-%dT%H:%M:%S'),
       'copy': COPY, 'copyBytes': os.path.getsize(COPY + '.mv.db'),
       'window': 'isolated coldcopy (no shared service touched)'}

env = {**os.environ,
       'OBS_INGEST_TOKEN': open(ROOT + '/observability/backend/data/obs-ingest-token.txt').read().strip(),
       'OBS_ACTUATOR_USERNAME': ops_user, 'OBS_ACTUATOR_PASSWORD': ops_key,
       'MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE': 'health,info,metrics,shutdown',
       'MANAGEMENT_ENDPOINT_SHUTDOWN_ENABLED': 'true',
       'NO_PROXY': '127.0.0.1,localhost'}

H2_URL = ('jdbc:h2:file:' + COPY + ';MODE=MySQL;DATABASE_TO_LOWER=TRUE'
          ';TRACE_LEVEL_FILE=3')
JFR = RUNDIR + '/perf03.jfr'

t0 = time.time()
proc = subprocess.Popen(
    [r'C:\Program Files\Eclipse Adoptium\jdk-17.0.19.10-hotspot\bin\java.exe',
     '-Dfile.encoding=UTF-8', '-Xmx2g',
     '-Dh2.traceFile=' + RUNDIR + '/h2-trace',
     '-XX:StartFlightRecording=filename=' + JFR + ',settings=profile,dumponexit=true',
     '-jar', JAR,
     '--server.port=19090', '--management.server.port=19092',
     '--spring.datasource.url=' + H2_URL,
     '--spring.datasource.username=sa', '--spring.datasource.password=',
     '--management.endpoint.health.probes.enabled=true'],
    stdout=open(RUNDIR + '/backend.log', 'w', encoding='utf-8', errors='replace'),
    stderr=subprocess.STDOUT, env=env)

ready_at = None
deadline = time.time() + 900
while time.time() < deadline:
    if proc.poll() is not None:
        out['startup'] = {'crashed': True, 'code': proc.returncode}
        break
    try:
        req = urllib.request.Request('http://127.0.0.1:19092/actuator/health',
                                     headers={'Authorization': 'Basic ' + OPS})
        with op.open(req, timeout=5) as r:
            if r.status == 200 and b'"UP"' in r.read(200):
                ready_at = time.time()
                break
    except Exception:
        pass
    time.sleep(2)
startup_seconds = round(ready_at - t0, 1) if ready_at else None
if ready_at:
    out['startup'] = {'readySeconds': startup_seconds, 'pid': proc.pid, 'jfr': JFR}
else:
    out['startup'] = {'crashedOrTimeout': True, 'readySeconds': None, 'pid': proc.pid, 'jfr': JFR}
print('startup ready:', startup_seconds, 's')

if ready_at:
    time.sleep(10)  # 子上下文/编译余量（与 PERF-02 窗口同口径）
    jar = http.cookiejar.CookieJar()
    sess = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(jar))

    def sess_req(path, body=None, form=None, method=None):
        h = {}
        data = None
        if form is not None:
            data = urllib.parse.urlencode(form).encode()
            h['Content-Type'] = 'application/x-www-form-urlencoded'
        elif body is not None:
            data = json.dumps(body).encode()
            h['Content-Type'] = 'application/json'
        if data is not None:
            t = next((c.value for c in jar if c.name == 'XSRF-TOKEN'), '')
            if t:
                h['X-XSRF-TOKEN'] = t
        req = urllib.request.Request(BASE + path, data=data, headers=h,
                                     method=method or ('POST' if data is not None else 'GET'))
        tt = time.time()
        try:
            with sess.open(req, timeout=120) as r:
                r.read(200)
                return round(time.time() - tt, 3), r.status
        except urllib.error.HTTPError as e:
            e.read(200)
            return round(time.time() - tt, 3), e.code

    # 登录（副本库账号，与 perf_window_driver 同一凭据）
    sess_req('/api/v1/auth/csrf')
    login_sec, login_code = sess_req('/api/v1/auth/login',
                                     form={'username': 'admin', 'password': admin_login})
    out['login'] = {'seconds': login_sec, 'code': login_code}
    print('login:', login_code)
    if login_code == 200:
        # 冷 overview（一次）+ 热 3 次（对齐 PERF-02 口径 range=24h）
        cold, c1 = sess_req('/api/v1/ai/insights/v2/overview?range=24h')
        warms = []
        for _ in range(3):
            w, s = sess_req('/api/v1/ai/insights/v2/overview?range=24h')
            warms.append(w)
        out['PERF-03_coldOverview'] = {'wallSeconds': cold, 'status': c1}
        out['PERF-03_warmOverviews'] = warms
        print('cold overview:', cold, 's status', c1, '| warm:', warms)
        # 冷批查一次（metric 层读取路径）
        coldb, cb = sess_req('/api/v1/metrics/query/batch',
                             body={'systemKey': 'mbank-demo', 'metricIds': ['RUN-011'],
                                   'from': '2026-10-20T00:00:00.000Z', 'to': '2026-10-28T00:00:00.000Z'})
        out['PERF-03_coldBatchQuery'] = {'wallSeconds': coldb, 'status': cb}
        print('cold batch:', coldb, 's status', cb)
        # actuator metrics 快照（http.server.requests 计时器，供段间互核）
        try:
            req = urllib.request.Request(
                BASE + '/actuator/metrics/http.server.requests?tag=uri:/api/v1/ai/insights/v2/overview',
                headers={'Authorization': 'Basic ' + OPS})
            with op.open(req, timeout=10) as r:
                out['httpServerRequestsOverview'] = json.loads(r.read().decode())['measurements']
        except Exception as e:
            out['httpServerRequestsOverview'] = str(e)[:80]
    # 优雅关停 → JFR dumponexit
    req = urllib.request.Request('http://127.0.0.1:19092/actuator/shutdown', data=b'{}',
                                 headers={'Authorization': 'Basic ' + OPS, 'Content-Type': 'application/json'},
                                 method='POST')
    try:
        with op.open(req, timeout=60) as r:
            out['shutdown'] = r.status
    except Exception as e:
        out['shutdown'] = str(e)[:60]
    try:
        proc.wait(timeout=120)
    except Exception:
        proc.kill()
    time.sleep(3)
    try:
        op.open('http://127.0.0.1:19092/actuator/health', timeout=5)
        out['postState'] = 'up'
    except Exception:
        out['postState'] = 'down-graceful'
    out['jfrExists'] = os.path.isfile(JFR)
    out['jfrBytes'] = os.path.getsize(JFR) if os.path.isfile(JFR) else 0
    out['h2TraceExists'] = os.path.isfile(RUNDIR + '/h2-trace.log')

io.open(RUNDIR + '/perf03-phase-window.json', 'w', encoding='utf-8').write(
    json.dumps(out, ensure_ascii=False, indent=2))
print(json.dumps(out, ensure_ascii=False, indent=1)[:1500])
