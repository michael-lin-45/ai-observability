// scope10 驱动（1029）：AIC-AUTH-04..09 共 10 腿真实重放（probe-scope producer）。
// 隔离 backend（全新 H2，schema.sql 自带 credit-mall-lc 登记）+ prepare-scope.mjs 完整夹具
// （五账号 r3-ua/uab/u0/un/opa，管理 API 创建+授权，真实改密链）+ 逐腿断言。
// 腿语义与 final6 note 一一对应；判定 = 真实 HTTP 响应，写 replay-summary.json。
import { randomBytes } from 'node:crypto';
import { spawn, spawnSync } from 'node:child_process';
import fs from 'node:fs';
import net from 'node:net';
import path from 'node:path';

const ROOT = 'D:/GitHub/mobile-ai-bank-demo';
const REL = process.env.AIC_RELEASE_DIR || `${ROOT}/tmp/test/releases/rel-20261028-170206-t13v2`;
const JAVA = 'C:/Program Files/Eclipse Adoptium/jdk-17.0.19.10-hotspot/bin/java.exe';
const runId = 'scope10-' + new Date().toISOString().replace(/[-:T.]/g, '').slice(0, 14);
const runDir = path.join(ROOT, 'tmp', 'test', 'ai-insight-closure', runId);
fs.mkdirSync(path.join(runDir, 'logs'), { recursive: true });

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const portFree = (port) => new Promise((resolve) => {
  const s = net.createConnection({ host: '127.0.0.1', port }, () => { s.destroy(); resolve(false); });
  s.on('error', () => resolve(true));
  s.setTimeout(800, () => { s.destroy(); resolve(true); });
});
for (const p of [19090, 19092]) {
  if (!(await portFree(p))) { console.error('PRECHECK FAIL 端口占用', p); process.exit(6); }
}

const token = fs.readFileSync(path.join(REL, 'obs-ingest-token.txt'), 'utf8').trim();
const h2Url = `jdbc:h2:file:${runDir}/obs-backend;MODE=MySQL;DATABASE_TO_LOWER=TRUE`;
const ADMIN_U = 'scope10-bootstrap';
const freshPassword = () => 'W9!s' + randomBytes(18).toString('hex');
const opsUser = 'lifecycle-ops';
const opsKey = freshPassword();
const opsBasic = Buffer.from(opsUser + ':' + opsKey).toString('base64');
const ADMIN_P0 = freshPassword();
const ADMIN_P1 = freshPassword();
const ACC_PWD = freshPassword();

// ---------- 1) 隔离 backend ----------
const fd = fs.openSync(path.join(runDir, 'logs', 'backend.log'), 'a');
const backend = spawn(JAVA, ['-Dfile.encoding=UTF-8', '-jar', `${REL}/observability-backend-0.1.0-SNAPSHOT.jar`,
  '--server.port=19090', '--management.server.port=19092', '--management.server.address=127.0.0.1',
  `--spring.datasource.url=${h2Url}`, '--spring.datasource.username=sa', '--spring.datasource.password=',
  '--observability.metrics.query-source=sql',
  '--management.endpoint.shutdown.enabled=true', '--management.endpoint.health.probes.enabled=true',
  '--management.endpoints.web.exposure.include=health,info,metrics,shutdown',
], { cwd: `${ROOT}/observability/backend`, stdio: ['ignore', fd, fd],
     env: { ...process.env, OBS_INGEST_TOKEN: token,
            OBS_BOOTSTRAP_ADMIN_USERNAME: ADMIN_U, OBS_BOOTSTRAP_ADMIN_PASSWORD: ADMIN_P0,
            OBS_ACTUATOR_USERNAME: opsUser, OBS_ACTUATOR_PASSWORD: opsKey,
            NO_PROXY: '127.0.0.1,localhost' } });
fs.closeSync(fd);

const readLog = () => { try { return fs.readFileSync(path.join(runDir, 'logs', 'backend.log'), 'utf8'); } catch { return ''; } };
let ready = false;
{
  const deadline = Date.now() + 300_000;
  const auth = opsBasic;
  while (Date.now() < deadline) {
    if (backend.exitCode !== null) break;
    if (readLog().includes('Started ObservabilityBackendApplication')) {
      try {
        const r = await fetch('http://127.0.0.1:19092/actuator/health', { headers: { Authorization: 'Basic ' + auth }, signal: AbortSignal.timeout(5000) });
        if (r.status === 200 && /"status"\s*:\s*"UP"/.test(await r.text())) { ready = true; break; }
      } catch { /* retry */ }
    }
    await sleep(2000);
  }
}
if (!ready) { console.error('BACKEND NOT READY'); process.exit(7); }
console.log('backend ready pid=' + backend.pid);

// ---------- 2) prepare-scope 夹具（管理 API 全链；两阶段） ----------
// 阶段1：全新库建号/授权（r3-ua/r3-un 的同值改密会 400001，属预期产物，只放行这两项 FAIL）；
// 阶段2：复用路径 reset→约定值+T→真实改密到约定值，全链应 PASS。
const PREP_ENV = { ...process.env, OBS_BASE: 'http://127.0.0.1:19090',
                   OBS_E2E_ADMIN_USERNAME: ADMIN_U, OBS_E2E_ADMIN_PASSWORD: ADMIN_P0,
                   OBS_E2E_ADMIN_NEW_PASSWORD: ADMIN_P1,
                   R3_ACCOUNT_PASSWORD: ACC_PWD,
                   NO_PROXY: '127.0.0.1,localhost' };
let phaseSuffix = '-p1';
function runPrepare() {
  // P2 时管理员密码已被 P1 轮转（change-password 复现于阶段1），登录须用 ADMIN_P1
  const env = { ...PREP_ENV, R3_RUN_ID: runId + phaseSuffix,
                OBS_E2E_ADMIN_PASSWORD: phaseSuffix === '-p2' ? ADMIN_P1 : ADMIN_P0 };
  const p = spawnSync('node', [`${ROOT}/test/observability/ai-insight-closure/prepare-scope.mjs`,
    '--out', path.join(runDir, 'prepare' + phaseSuffix),
    '--system-a', 'mbank-demo', '--system-b', 'credit-mall-lc'],
    { cwd: ROOT, encoding: 'utf8', timeout: 600_000, env });
  fs.writeFileSync(path.join(runDir, `prepare${phaseSuffix}-stdout.txt`), p.stdout || '');
  fs.writeFileSync(path.join(runDir, `prepare${phaseSuffix}-stderr.txt`), p.stderr || '');
  return { status: p.status, out: p.stdout || '', err: p.stderr || '' };
}

let prep = runPrepare();
console.log('prepare[p1] exit=' + prep.status);
// 阶段1门：只允许 R3-PREP-07 / R3-PREP-10b 两项 FAIL（同值改密 400001，阶段2以「reset→改密」复现真实链）
const p1File = path.join(runDir, 'prepare-p1', `prepare-scope-results-${runId}-p1.json`);
const p1 = JSON.parse(fs.readFileSync(p1File, 'utf8'));
const p1Fails = p1.results.filter((r) => r.state === 'FAIL' || r.state === 'BLOCKED');
const p1Allowed = p1Fails.filter((r) => ['R3-PREP-07', 'R3-PREP-10b'].some((p) => r.id.startsWith(p)));
if (prep.status === 8 || p1Fails.length !== p1Allowed.length || p1Allowed.length > 2) {
  console.error('PREPARE P1 FAILED 超预期:', JSON.stringify(p1Fails, null, 1));
  console.error((prep.out || '').split('\n').slice(-4).join('\n'));
  process.exit(8);
}
// 阶段2：复用路径全链（reset→A+T→改密到 A），必须无 FAIL
phaseSuffix = '-p2';
prep = runPrepare();
console.log('prepare[p2] exit=' + prep.status);
console.log((prep.out || '').split('\n').slice(-4).join('\n'));
if (prep.status !== 0 && prep.status !== 4) { console.error('PREPARE P2 FAILED'); process.exit(8); }
const prepExit = prep.status;

// ---------- 3) 会话客户端（每账号独立 cookie jar） ----------
const BASE = 'http://127.0.0.1:19090';
function makeClient() {
  const jar = new Map();
  const cookieHeader = () => [...jar.entries()].map(([k, v]) => `${k}=${v}`).join('; ');
  const xsrf = () => jar.get('XSRF-TOKEN') || '';
  async function req(method, p, { body, form } = {}) {
    const h = { Cookie: cookieHeader() };
    let payload;
    if (form) {
      payload = new URLSearchParams(form).toString();
      h['Content-Type'] = 'application/x-www-form-urlencoded';
    } else if (body !== undefined) {
      payload = JSON.stringify(body);
      h['Content-Type'] = 'application/json';
    }
    // 无体的 POST/PUT/DELETE 同样受 CSRF 约束（403002 坑，probe-scope.py 同注记）
    if (method.toUpperCase() !== 'GET' && xsrf()) h['X-XSRF-TOKEN'] = xsrf();
    const res = await fetch(`${BASE}${p}`, { method, headers: h, body: payload, redirect: 'manual' });
    for (const line of (res.headers.getSetCookie ? res.headers.getSetCookie() : [])) {
      const [pair] = line.split(';');
      const eq = pair.indexOf('=');
      if (eq > 0) jar.set(pair.slice(0, eq).trim(), pair.slice(eq + 1).trim());
    }
    const text = await res.text();
    let json = null;
    try { json = JSON.parse(text); } catch { /* 非 JSON */ }
    return { status: res.status, json, text: text.slice(0, 400) };
  }
  async function login(user, pass) {
    await req('GET', '/api/v1/auth/csrf');
    const r = await req('POST', '/api/v1/auth/login', { form: { username: user, password: pass } });
    return { status: r.status, mustChange: !!r.json?.data?.mustChangePassword };
  }
  async function ensureSession(user, pass) {
    // 密码状态机：阶段2 reset 后中间账号 = pass+'T'（mustChange）；
    // r3-ua/r3-un 已被 prepare 真实改密到 pass。回退序：pass → pass+'T'。
    let l = await login(user, pass);
    let cur = pass;
    if (l.status !== 200) {
      cur = pass + 'T';
      l = await login(user, cur);
      if (l.status !== 200) return { ok: false, status: l.status, stage: 'login-both' };
    }
    if (l.mustChange) {
      const cp = await req('POST', '/api/v1/auth/change-password', { body: { oldPassword: cur, newPassword: pass } });
      if (cp.status !== 200) return { ok: false, status: cp.status, stage: 'change-password' };
      l = await login(user, pass);
      if (l.status !== 200 || l.mustChange) return { ok: false, status: l.status, stage: 'relogin' };
    }
    return { ok: true };
  }
  return { req, login, ensureSession };
}

const legs = [];
const rec = (caseId, legId, ok, detail) => {
  const item = { caseId, legId, runId, producer: 'probe-scope', mode: 'ScopeUi', exit: 0,
                 status: ok ? 'PASS' : 'FAIL', detail };
  legs.push(item);
  console.log(`[${item.status}] ${legId} — ${JSON.stringify(detail).slice(0, 180)}`);
};
const overview = (c, q = 'range=6h') => c.req('GET', `/api/v1/ai/insights/v2/overview?${q}`);

// ---------- 4) 十腿判定 ----------
// 4.1 account-U-N：r3-un（R3_NO_INSIGHT，有 A 范围）overview=403（无 OBS_INSIGHT_READ）
{
  const c = makeClient();
  const s = await c.ensureSession('r3-un', ACC_PWD);
  const r = s.ok ? await overview(c) : { status: -1 };
  rec('AIC-AUTH-04', 'account-U-N', s.ok && r.status === 403,
      { account: 'r3-un', session: s, overviewHttp: r.status });
}
// 4.2 account-U-0：r3-u0（VIEWER，零 scope）overview=403
{
  const c = makeClient();
  const s = await c.ensureSession('r3-u0', ACC_PWD);
  const r = s.ok ? await overview(c) : { status: -1 };
  rec('AIC-AUTH-04', 'account-U-0', s.ok && r.status === 403,
      { account: 'r3-u0', session: s, overviewHttp: r.status });
}
// 4.3 account-U-A：r3-ua（VIEWER，A 范围）overview=200
{
  const c = makeClient();
  const s = await c.ensureSession('r3-ua', ACC_PWD);
  const r = s.ok ? await overview(c) : { status: -1 };
  const applied = r.json?.data?.appliedSystems;
  rec('AIC-AUTH-04', 'account-U-A', s.ok && r.status === 200 && r.json?.code === 0
      && JSON.stringify([...(applied || [])].sort()) === JSON.stringify(['mbank-demo'])
      && !!r.json?.data?.snapshotId,
      { account: 'r3-ua', session: s, overviewHttp: r.status, code: r.json?.code,
        appliedSystems: applied, snapshotId: !!r.json?.data?.snapshotId });
}
// 4.4 account-U-AB：r3-uab（VIEWER，A+B 范围）overview=200
{
  const c = makeClient();
  const s = await c.ensureSession('r3-uab', ACC_PWD);
  const r = s.ok ? await overview(c) : { status: -1 };
  const applied = r.json?.data?.appliedSystems;
  rec('AIC-AUTH-04', 'account-U-AB', s.ok && r.status === 200 && r.json?.code === 0
      && JSON.stringify([...(applied || [])].sort()) === JSON.stringify(['credit-mall-lc', 'mbank-demo']),
      { account: 'r3-uab', session: s, overviewHttp: r.status, code: r.json?.code,
        appliedSystems: applied });
}
// 4.5 action-with-only-A：r3-opa（OPERATOR，仅 A）refresh A=200
{
  const c = makeClient();
  const s = await c.ensureSession('r3-opa', ACC_PWD);
  const r = s.ok ? await c.req('POST', '/api/v1/ai/insights/v2/refresh?range=6h') : { status: -1 };
  rec('AIC-AUTH-04', 'action-with-only-A', s.ok && r.status === 200 && r.json?.code === 0,
      { account: 'r3-opa', session: s, refreshHttp: r.status, code: r.json?.code,
        snapshotId: r.json?.data?.snapshotId || null });
}
// 4.6 owner-sees-own-only：r3-ua 越查 B=403（仅 A 可见）
{
  const c = makeClient();
  const s = await c.ensureSession('r3-ua', ACC_PWD);
  const r = s.ok ? await overview(c, 'range=6h&systemKey=credit-mall-lc') : { status: -1 };
  rec('AIC-AUTH-05', 'owner-sees-own-only', s.ok && r.status === 403,
      { account: 'r3-ua', session: s, bQueryHttp: r.status, code: r.json?.code });
}
// 4.7 no-grant-denied：r3-u0 显式查 A 被拒=403（非 200 空数据）
{
  const c = makeClient();
  const s = await c.ensureSession('r3-u0', ACC_PWD);
  const r = s.ok ? await overview(c, 'range=6h&systemKey=mbank-demo') : { status: -1 };
  rec('AIC-AUTH-06', 'no-grant-denied', s.ok && r.status === 403,
      { account: 'r3-u0', session: s, aQueryHttp: r.status, code: r.json?.code });
}
// 4.8 forged-system-key-denied：r3-uab 伪造 systemKey=403 403001 ACCESS_DENIED
{
  const c = makeClient();
  const s = await c.ensureSession('r3-uab', ACC_PWD);
  const r = s.ok ? await overview(c, 'range=6h&systemKey=no-such-system-xyz') : { status: -1 };
  rec('AIC-AUTH-07', 'forged-system-key-denied',
      s.ok && r.status === 403 && r.json?.code === 403001 && r.json?.message === 'ACCESS_DENIED',
      { account: 'r3-uab', session: s, forgedHttp: r.status, code: r.json?.code,
        message: r.json?.message });
}
// 4.9 admin-only-endpoint-denied：r3-ua（VIEWER）调管理端点=403 ACCESS_DENIED
{
  const c = makeClient();
  const s = await c.ensureSession('r3-ua', ACC_PWD);
  const r = s.ok ? await c.req('POST', '/api/v1/admin/system-scope',
                              { body: { userId: 1, systemKey: 'mbank-demo' } }) : { status: -1 };
  rec('AIC-AUTH-08', 'admin-only-endpoint-denied',
      s.ok && r.status === 403 && r.json?.message === 'ACCESS_DENIED',
      { account: 'r3-ua', session: s, adminHttp: r.status, code: r.json?.code,
        message: r.json?.message });
}
// 4.10 session-expiry-redirect：无会话 overview=401（前端登录重定向前提）
{
  const c = makeClient();
  const r = await overview(c);
  rec('AIC-AUTH-09', 'session-expiry-redirect', r.status === 401,
      { session: 'none', overviewHttp: r.status });
}

// ---------- 5) 汇总 + 优雅停 ----------
const counts = legs.reduce((m, l) => (m[l.status] = (m[l.status] || 0) + 1, m), {});
fs.writeFileSync(path.join(runDir, 'replay-summary.json'), JSON.stringify({
  runId, base: BASE, generatedAt: new Date().toISOString(),
  prepareExit: prep.status, accountPasswordPolicy: 'shared (R3_ACCOUNT_PASSWORD), not persisted',
  legs, counts,
}, null, 2));
console.log('counts =', JSON.stringify(counts));

try {
  const auth = opsBasic;
  const r = await fetch('http://127.0.0.1:19092/actuator/shutdown', { method: 'POST', headers: { Authorization: 'Basic ' + auth }, signal: AbortSignal.timeout(10_000) });
  console.log('shutdown http=' + r.status);
} catch (e) { console.log('shutdown err ' + e); }
await new Promise((resolve) => {
  const t = setTimeout(() => resolve(false), 30_000);
  backend.on('exit', () => { clearTimeout(t); resolve(true); });
});

const fails = legs.filter((l) => l.status !== 'PASS');
console.log(fails.length ? 'RESULT FAIL x' + fails.length : 'RESULT ALL PASS');
process.exit(fails.length ? 9 : 0);
