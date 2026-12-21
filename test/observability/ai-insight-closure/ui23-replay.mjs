// ui23 驱动（1029）：AIC-UI-01..05 共 23 腿真实重放（page-check producer）。
// Phase A（免栈）：vitest 全量（InsightReadinessBar 两文件）+ vite build。
// Phase B（隔离栈）：backend 19090（全新 H2）+ 账号夹具（h127-bootstrap/u4a/u4ab）+
//   vite dev 18765（代理→19090）+ insight-tabs-probe.mjs（UI-02 两腿）+
//   h127-ui-deep.spec.mjs（16 腿）+ CookieJar 旧会话重放（old-jar-me-401）。
// 证据只写入本轮独立目录，不覆盖历史记录。
import { fileURLToPath } from 'node:url';
import { windowEnv, redactWindowLog } from './window-accounts.mjs';
import crypto from 'node:crypto';
import { validTabEvidence, missingRequired } from './ui23-contract.mjs';
const freshPassword = () => 'W9!s' + crypto.randomBytes(18).toString('hex');
const opsUser = 'lifecycle-ops';
const opsKey = freshPassword();
const opsBasic = Buffer.from(opsUser + ':' + opsKey).toString('base64');
import { spawn, spawnSync } from 'node:child_process';
import fs from 'node:fs';
import net from 'node:net';
import path from 'node:path';

const ROOT = path.resolve(fileURLToPath(new URL('../../../', import.meta.url)));
const tabsProbe = process.env.AIC_TABS_PROBE || fileURLToPath(new URL('./insight-tabs-probe.mjs', import.meta.url));
const REL = process.env.AIC_RELEASE_DIR || path.join(ROOT, 'observability', 'backend', 'target');
const jar = path.resolve(REL, 'observability-backend-0.1.0-SNAPSHOT.jar');
if (!fs.existsSync(jar)) throw new Error('Build the platform backend or set AIC_RELEASE_DIR first');
const JAVA = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'java') : 'java';
const FE = `${ROOT}/observability/frontend`;
const runId = 'ui23-' + new Date().toISOString().replace(/[-:T.]/g, '').slice(0, 14) + '-' + crypto.randomUUID();
const runDir = path.join(ROOT, 'tmp', 'test', 'ai-insight-closure', runId);
const H127 = path.join(runDir, 'h127');
fs.mkdirSync(H127, { recursive: true });
fs.mkdirSync(path.join(runDir, 'logs'), { recursive: true });
const log = (m) => { console.log(m); fs.appendFileSync(path.join(runDir, 'driver.log'), m + '\n'); };

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const portFree = (port) => new Promise((resolve) => {
  const s = net.createConnection({ host: '127.0.0.1', port }, () => { s.destroy(); resolve(false); });
  s.on('error', () => resolve(true));
  s.setTimeout(800, () => { s.destroy(); resolve(true); });
});
for (const p of [19090, 19092, 18765]) {
  if (!(await portFree(p))) { log('PRECHECK FAIL 端口占用 ' + p); process.exit(6); }
}

// ================= Phase A：vitest + build =================
log('[A] vitest full suite...');
const vit = spawnSync('node', ['node_modules/vitest/vitest.mjs', 'run',
  '--pool=threads', '--minWorkers=1', '--maxWorkers=3', '--reporter=json', `--outputFile=${path.join(runDir, 'ui-vitest.json')}`],
  { cwd: FE, encoding: 'utf8', timeout: 2_400_000, maxBuffer: 16 * 1024 * 1024, env: { ...process.env, NO_PROXY: '127.0.0.1,localhost' } });
fs.writeFileSync(path.join(runDir, 'logs', 'vitest-stdout.txt'), (vit.stdout || '').slice(-4000));
fs.writeFileSync(path.join(runDir, 'logs', 'vitest-stderr.txt'), (vit.stderr || '').slice(-4000));
let vitSummary = null;
try {
  const vj = JSON.parse(fs.readFileSync(path.join(runDir, 'ui-vitest.json'), 'utf8'));
  vitSummary = { total: vj.numTotalTests, passed: vj.numPassedTests, failed: vj.numFailedTests, skipped: vj.numPendingTests, todo: vj.numTodoTests, success: vj.success };
} catch (e) { vitSummary = { error: String(e) }; }
log('[A] vitest = ' + JSON.stringify(vitSummary) + ' exit=' + vit.status);

log('[A] vite build...');
const build = spawnSync('node', ['node_modules/vite/bin/vite.js', 'build',
  '--outDir', path.join(runDir, 'ui-dist'), '--emptyOutDir'],
  { cwd: FE, encoding: 'utf8', timeout: 600_000,
      env: { ...process.env, NO_PROXY: '127.0.0.1,localhost' } });
const buildOut = ((build.stdout || '') + '\n' + (build.stderr || '')).slice(-3000);
fs.writeFileSync(path.join(runDir, 'ui-build.log'), buildOut);
log('[A] build exit=' + build.status);

// ================= Phase B：隔离栈 =================
// No external producers participate in this isolated UI run.
const token = crypto.randomBytes(32).toString('hex');
const h2Url = `jdbc:h2:file:${runDir}/obs-backend;MODE=MySQL;DATABASE_TO_LOWER=TRUE`;
const ADMIN_U = 'h127-bootstrap';
const ADMIN_P0 = freshPassword();
const ADMIN_P1 = freshPassword();
const U4A_PW = freshPassword();
const U4AB_PW = freshPassword();

const fd = fs.openSync(path.join(runDir, 'logs', 'backend.log'), 'a');
const backend = spawn(JAVA, ['-Xmx512m', '-XX:ActiveProcessorCount=3', '-Dfile.encoding=UTF-8', '-jar', jar,
  '--server.port=19090', '--server.address=127.0.0.1', '--management.server.port=19092', '--management.server.address=127.0.0.1',
  `--spring.datasource.url=${h2Url}`, '--spring.datasource.username=sa', '--spring.datasource.password=',
  '--observability.metrics.query-source=sql', '--observability.demo.seed-systems=true',
  // CORS 白名单须含 UI 端口 18765（默认仅 3000/5173/8765，缺 18765 时浏览器登录 403 Invalid CORS request）
  '--app.cors.allowed-origins=http://127.0.0.1:18765,http://localhost:18765,http://127.0.0.1:8765,http://localhost:8765',
  '--management.endpoint.shutdown.enabled=true', '--management.endpoint.health.probes.enabled=true',
  '--management.endpoints.web.exposure.include=health,info,metrics,shutdown',
], { cwd: `${ROOT}/observability/backend`, stdio: ['ignore', fd, fd],
     env: { ...process.env, OBS_INGEST_TOKEN: token,
            OBS_BOOTSTRAP_ADMIN_USERNAME: ADMIN_U, OBS_BOOTSTRAP_ADMIN_PASSWORD: ADMIN_P0,
            OBS_ACTUATOR_USERNAME: opsUser, OBS_ACTUATOR_PASSWORD: opsKey,
            NO_PROXY: '127.0.0.1,localhost' } });
fs.closeSync(fd);
process.once('exit', () => { if (backend.exitCode === null && !backend.killed) backend.kill(); });

let ready = false;
{
  const deadline = Date.now() + 300_000;
  const auth = opsBasic;
  while (Date.now() < deadline) {
    if (backend.exitCode !== null) break;
    try {
      const s = fs.readFileSync(path.join(runDir, 'logs', 'backend.log'), 'utf8');
      if (s.includes('Started ObservabilityBackendApplication')) {
        const r = await fetch('http://127.0.0.1:19092/actuator/health', { headers: { Authorization: 'Basic ' + auth }, signal: AbortSignal.timeout(5000) });
        if (r.status === 200 && /"status"\s*:\s*"UP"/.test(await r.text())) { ready = true; break; }
      }
    } catch { /* retry */ }
    await sleep(2000);
  }
}
if (!ready) { log('BACKEND NOT READY'); process.exit(7); }
log('backend ready pid=' + backend.pid);

// ---------- 账号夹具（管理 API 全链） ----------
function makeClient() {
  const jar = new Map();
  const cookieHeader = () => [...jar.entries()].map(([k, v]) => `${k}=${v}`).join('; ');
  const xsrf = () => jar.get('XSRF-TOKEN') || '';
  async function req(method, p, { body, form } = {}) {
    // spawnSync blocks the event loop throughout the browser run. Do not reuse an idle socket afterwards.
    const h = { Cookie: cookieHeader(), Connection: 'close' };
    let payload;
    if (form) {
      payload = new URLSearchParams(form).toString();
      h['Content-Type'] = 'application/x-www-form-urlencoded';
    } else if (body !== undefined) {
      payload = JSON.stringify(body);
      h['Content-Type'] = 'application/json';
    }
    if (method.toUpperCase() !== 'GET' && xsrf()) h['X-XSRF-TOKEN'] = xsrf();
    const res = await fetch('http://127.0.0.1:19090' + p, { method, headers: h, body: payload, redirect: 'manual', signal: AbortSignal.timeout(15_000) });
    for (const line of (res.headers.getSetCookie ? res.headers.getSetCookie() : [])) {
      const [pair] = line.split(';');
      const eq = pair.indexOf('=');
      if (eq > 0) jar.set(pair.slice(0, eq).trim(), pair.slice(eq + 1).trim());
    }
    const text = await res.text();
    let json = null;
    try { json = JSON.parse(text); } catch { /* 非 JSON */ }
    return { status: res.status, json, text };
  }
  async function login(user, pass) {
    await req('GET', '/api/v1/auth/csrf');
    const r = await req('POST', '/api/v1/auth/login', { form: { username: user, password: pass } });
    return { status: r.status, mustChange: !!r.json?.data?.mustChangePassword };
  }
  return { req, login, jar };
}

let setupOk = true;
const creds = {};
try {
  const admin = makeClient();
  let l = await admin.login(ADMIN_U, ADMIN_P0);
  if (l.status !== 200) throw new Error('admin login ' + l.status);
  const rotated = l.mustChange;
  if (rotated) {
    const cp = await admin.req('POST', '/api/v1/auth/change-password', { body: { oldPassword: ADMIN_P0, newPassword: ADMIN_P1 } });
    if (cp.status !== 200) throw new Error('admin change ' + cp.status);
    l = await admin.login(ADMIN_U, ADMIN_P1);
    if (l.status !== 200 || l.mustChange) throw new Error('admin relogin');
  }
  creds.admin = { user: ADMIN_U, pass: rotated ? ADMIN_P1 : ADMIN_P0 };
  log('admin ready');

  const st = await admin.req('PATCH', '/api/v1/settings', { body: { aiInsightsEnabled: true, displayOptions: { showInsightDiagnostics: true } } });
  log('settings aiInsightsEnabled=' + st.status);
  if (st.status !== 200) throw new Error('settings');

  const me = await admin.req('GET', '/api/v1/auth/me');
  const adminId = me.json?.data?.id;
  // Explicitly opt the two test systems into this H2 window only.
  const keys = ['mbank-demo', 'credit-mall-lc'];
  for (const systemKey of keys) {
    const grant = await admin.req('POST', '/api/v1/admin/system-scope', { body: { userId: adminId, systemKey } });
    if (grant.status !== 200) throw new Error('grant admin ' + grant.status);
  }
  const scope = await admin.req('PATCH', '/api/v1/settings', {
    body: { authorizedSystems: keys.map(systemKey => ({ systemKey, includedInAll: true })) },
  });
  const state = (await admin.req('GET', '/api/v1/auth/me')).json?.data;
  const visible = state?.rollupSystemKeys;
  if (scope.status !== 200 || !state?.featureFlags?.showInsightDiagnostics || !keys.every(key => visible?.includes(key))) throw new Error('settings scope');
  log('both test systems available');

  for (const [uname, role, initPw, finalPw] of [
    ['h127-u4a', ['AUDITOR'], freshPassword(), U4A_PW],
    ['h127-u4ab', ['AUDITOR'], freshPassword(), U4AB_PW],
  ]) {
    const c = makeClient();
    const cr = await admin.req('POST', '/api/v1/security/users',
      { body: { username: uname, displayName: uname, password: initPw, roles: role } });
    if (cr.status !== 200 && cr.status !== 201) throw new Error('create ' + uname + ' ' + cr.status);
    const lc = await c.login(uname, initPw);
    if (lc.status !== 200) throw new Error('login ' + uname);
    const cp = await c.req('POST', '/api/v1/auth/change-password', { body: { oldPassword: initPw, newPassword: finalPw } });
    if (cp.status !== 200) throw new Error('change ' + uname + ' ' + cp.status);
    creds[uname] = { user: uname, pass: finalPw };
    log('account ready: ' + uname);
  }
  const ul = await admin.req('GET', '/api/v1/security/users?page=0&size=50');
  const items = ul.json?.data?.content || [];
  const uid = Object.fromEntries(items.map((u) => [u.username, u.id]));
  for (const [uname, keys] of [['h127-u4a', ['mbank-demo']], ['h127-u4ab', ['mbank-demo', 'credit-mall-lc']]]) {
    for (const k of keys) {
      const g = await admin.req('POST', '/api/v1/admin/system-scope', { body: { userId: uid[uname], systemKey: k } });
      if (g.status !== 200) throw new Error('grant ' + uname + ' ' + k);
    }
  }
} catch (e) {
  setupOk = false;
  log('SETUP FAIL: ' + (/^(admin (login|change|relogin)|settings|create |grant |change |login )/.test(e.message) ? e.message : 'account or grant initialization failed'));
}
if (!setupOk) { process.exit(8); }

// ---------- vite dev 18765 ----------
const viteLog = fs.openSync(path.join(runDir, 'logs', 'vite.log'), 'a');
const vite = spawn('node', ['node_modules/vite/bin/vite.js', '--host', '127.0.0.1', '--port', '18765', '--strictPort'],
  { cwd: FE, stdio: ['ignore', viteLog, viteLog],
    env: { ...process.env, OBS_UI_PORT: '18765', OBS_API_PROXY_TARGET: 'http://127.0.0.1:19090',
           NO_PROXY: '127.0.0.1,localhost' } });
fs.closeSync(viteLog);
process.once('exit', () => { if (vite.exitCode === null && !vite.killed) vite.kill(); });
let uiReady = false;
for (let i = 0; i < 90; i++) {
  if (vite.exitCode !== null) break;
  try {
    const r = await fetch('http://127.0.0.1:18765/', { signal: AbortSignal.timeout(3000) });
    if (r.status < 500) { uiReady = true; break; }
  } catch { /* retry */ }
  await sleep(1500);
}
if (!uiReady) { log('UI NOT READY'); process.exit(9); }
log('vite dev ready pid=' + vite.pid);

// ---------- insight-tabs probe（UI-02 两腿；加固版：登录重试+URL 等待） ----------
let tabsRaw = null;
{
  const pr = spawnSync(process.execPath, [tabsProbe],
    { cwd: ROOT, encoding: 'utf8', timeout: 300_000,
      env: { ...process.env, NO_PROXY: '127.0.0.1,localhost',
             UI_BASE: 'http://127.0.0.1:18765', UI_USER: ADMIN_U, UI_PASS: creds.admin.pass,
             UI_OUT: `${H127}/insight-tabs-raw.json` } });
  fs.writeFileSync(path.join(runDir, 'logs', 'tabs-probe-stdout.txt'), redactWindowLog(pr.stdout, creds));
  fs.writeFileSync(path.join(runDir, 'logs', 'tabs-probe-stderr.txt'), redactWindowLog(pr.stderr, creds));
  try {
    const parsed = JSON.parse(fs.readFileSync(`${H127}/insight-tabs-raw.json`, 'utf8'));
    if (pr.status === 0 && validTabEvidence(parsed)) tabsRaw = parsed;
  } catch { /* missing probe evidence fails UI-02 */ }
  if (tabsRaw) fs.copyFileSync(`${H127}/insight-tabs-raw.json`, path.join(runDir, 'insight-tabs-raw.json'));
}
log('tabs probe done: ' + (tabsRaw ? `${tabsRaw.results.length} tabs, apiTotal=${tabsRaw.apiTotal}` : 'NO OUTPUT'));

// ---------- playwright ui-deep（16 腿） ----------
let deepStatus = null;
{
  // 独立 config：仓库 config 的 testMatch 只收 e2e-*，须显式匹配本 spec
  const cfgPath = path.join(runDir, 'pw-ui23.config.mjs');
  fs.writeFileSync(cfgPath, `import { defineConfig } from '@playwright/test';
export default defineConfig({
  testDir: ${JSON.stringify(path.join(ROOT, 'test/observability/ai-insight-closure'))},
  testMatch: /h127-ui-deep\\.spec\\.mjs$/,
  timeout: 150000, workers: 1,
  outputDir: ${JSON.stringify(path.join(runDir, 'pw-output'))},
  use: { headless: true, locale: 'zh-CN', screenshot: 'on' },
  projects: [{ name: 'chromium', use: { browserName: 'chromium' } }],
});
`);
  const pw = spawnSync('node', ['node_modules/@playwright/test/cli.js', 'test',
    '--config', cfgPath, 'test/observability/ai-insight-closure/h127-ui-deep.spec.mjs', '--reporter=line'],
    { cwd: ROOT, encoding: 'utf8', timeout: 600_000,
      env: windowEnv(creds, H127, { ...process.env, NO_PROXY: '127.0.0.1,localhost' }) });
  deepStatus = pw.status;
  fs.writeFileSync(path.join(runDir, 'logs', 'ui-deep-stdout.txt'), redactWindowLog(pw.stdout, creds));
  fs.writeFileSync(path.join(runDir, 'logs', 'ui-deep-stderr.txt'), redactWindowLog(pw.stderr, creds));
  if (fs.existsSync(`${H127}/ui-deep-results.json`)) fs.copyFileSync(`${H127}/ui-deep-results.json`, path.join(runDir, 'ui-deep-results.json'));
}
log('playwright exit=' + deepStatus);
// 只认本次产物：ui-deep-results.json 必须在清残留后新产出，且带本次运行特征（4 测试）
let deepResults = [];
try {
  deepResults = JSON.parse(fs.readFileSync(path.join(runDir, 'ui-deep-results.json'), 'utf8'));
} catch { /* */ }
if (!Array.isArray(deepResults) || deepResults.length === 0) {
  log('FATAL: ui-deep-results.json 缺失或为空（playwright 未真跑）');
  process.exit(10);
}

// ---------- old-jar-me-401（CookieJar 会话语义重放） ----------
let staleOk = false, staleDetail = '';
{
  const c = makeClient();
  try {
    const l = await c.login('h127-u4ab', U4AB_PW);
    if (l.status === 200) {
      const obs = c.jar.get('OBSSESSION') || '';
      const before = await c.req('GET', '/api/v1/auth/me');
      if (!obs || before.status !== 200 || before.json?.data?.username !== 'h127-u4ab') {
        throw new Error('Missing authenticated session before logout');
      }
      const lo = await c.req('POST', '/api/v1/auth/logout');
      // 旧会话 cookie 重放：新 jar 只带登出前的 OBSSESSION（401 判定带 3 次重试）
      let meStatus = -1;
      for (let i = 0; i < 3; i++) {
        const stale = makeClient();
        stale.jar.set('OBSSESSION', obs);
        try {
          const replay = await stale.req('GET', '/api/v1/auth/me');
          meStatus = replay.status;
          if (meStatus === 401 && /h127-|mbank-demo|credit-mall|snapshotId|appliedSystems/.test(replay.text)) {
            meStatus = -1;
            break;
          }
          break; // Retry transport errors only. A non-401 response is a failure.
        } catch (e) { if (i === 2) staleDetail = 'transport: ' + (e?.cause?.code || e?.message || e); }
        await sleep(2000);
      }
      staleOk = lo.status === 200 && meStatus === 401;
      staleDetail = `logout=${lo.status} stale-cookie /me=${meStatus}（应 401）` + (staleDetail ? '；' + staleDetail : '');
    } else staleDetail = `u4ab login=${l.status}`;
  } catch (e) { staleDetail = 'transport: ' + (e?.cause?.code || e?.message || e); }
  fs.writeFileSync(path.join(runDir, 'ui05-stale-cookie.json'),
    JSON.stringify({ runId, ok: staleOk, detail: staleDetail, at: new Date().toISOString() }, null, 2));
}
log('stale-cookie: ' + staleDetail);

// ---------- 停 vite / 停 backend ----------
try { vite.kill(); } catch { /* */ }
try {
  const auth = opsBasic;
  await fetch('http://127.0.0.1:19092/actuator/shutdown', { method: 'POST', headers: { Authorization: 'Basic ' + auth }, signal: AbortSignal.timeout(10_000) });
} catch { /* */ }
await sleep(2000);

// ================= 23 腿汇总 =================
const legs = [];
const rec = (caseId, legId, ok, detail) => {
  legs.push({ caseId, legId, runId, producer: 'page-check', mode: 'ScopeUi', exit: ok ? 0 : 1,
              status: ok ? 'PASS' : 'FAIL', detail });
  log(`[${ok ? 'PASS' : 'FAIL'}] ${caseId}.${legId} — ${String(detail).slice(0, 150)}`);
};

// UI-01（vitest + build）
{
  const barFiles = (vitSummary && !vitSummary.error)
    ? [JSON.parse(fs.readFileSync(path.join(runDir, 'ui-vitest.json'), 'utf8'))][0].testResults
        .filter((t) => /InsightReadinessBar/.test(t.name || ''))
    : [];
  const barTests = barFiles.flatMap((t) => t.assertionResults || []);
  const barPassed = barTests.filter((t) => t.status === 'passed');
  const fullGreen = vit.status === 0 && vitSummary?.success && vitSummary.failed === 0;
  const barComplete = barFiles.length === 2 && barTests.length > 0 && barPassed.length === barTests.length;
  const titles = new Set(barTests.map((t) => t.title));
  const hasTest = (prefix) => [...titles].some((t) => t.startsWith(prefix));
  rec('AIC-UI-01', 'readiness-bar-renders',
      fullGreen && barComplete,
      `InsightReadinessBar 两文件 ${barPassed.length}/${barTests.length} 绿；全量 ${vitSummary?.passed}/${vitSummary?.total}`);
  rec('AIC-UI-01', 'verdict-four-states-bounded',
      hasTest('★ data-verdict 状态合同：pending / none / auto / error 四态分明') && barPassed.length === barTests.length,
      `四态分明用例在测且全绿（fourStateFixture pending/error/none/auto ${barPassed.length === barTests.length ? '全' : '未'}绿）`);
  const noInferTitles = ['★ 并列陈述：有值数与过期数各自独立，不得推断包含',
                         '★ 年龄格只陈述事实，不带任何过期归属推断',
                         '加载失败时说明'];
  rec('AIC-UI-01', 'no-inferred-copy',
      noInferTitles.every((p) => hasTest(p)) && barPassed.length === barTests.length,
      `反推断断言组（并列陈述/年龄不带归属/加载失败说明）在测且全绿`);
  rec('AIC-UI-01', 'two-counts-not-intersected',
      hasTest('★ 两数相等但集合可能不同：仍不得写「全部」（逐行反例的等价守卫）') && barPassed.length === barTests.length,
      '「两数相等但集合可能不同：仍不得写全部（逐行反例等价守卫）」在测且全绿');
  rec('AIC-UI-01', 'build-exit0', build.status === 0, `vite build exit=${build.status} BUILD_EXIT=${build.status === 0 ? 0 : 'X'}`);
}
// UI-02（insight-tabs 2 腿 + ui-deep 2 腿）
{
  rec('AIC-UI-02', 'real-backend-success-response',
      validTabEvidence(tabsRaw),
      `/insight 真页 url=${tabsRaw?.url} API 流=${tabsRaw?.apiTotal} 条`);
  rec('AIC-UI-02', 'tab-endpoint-response-dom-matrix',
      validTabEvidence(tabsRaw),
      `七 Tab ${tabsRaw?.results.filter((t) => t?.exists).length ?? 0}/7 存在+面板 DOM+专属 API 全 200`);
  for (const legId of ['real-scope-control-ab-a', 'snapshot-window-scope-aligned']) {
    const hit = deepResults.filter((r) => r.caseId === 'AIC-UI-02' && r.legId === legId);
    rec('AIC-UI-02', legId, hit.length > 0 && hit.every((r) => r.status === 'PASS'),
        hit.map((r) => r.detail).join(' | ') || '(缺结果)');
  }
}
// UI-03（4 腿）
for (const legId of ['fixture-tagged-four-states', 'error-not-downgraded-to-none', 'auto-without-cards']) {
  const hit = deepResults.filter((r) => r.caseId === 'AIC-UI-03' && (r.legId === legId || r.legId.startsWith(legId)));
  rec('AIC-UI-03', legId, hit.length > 0 && hit.every((r) => r.status === 'PASS'),
      hit.map((r) => r.detail).join(' | ') || '(缺结果)');
}
{
  const group = deepResults.filter(row => row.caseId === 'AIC-UI-03');
  const complete = missingRequired(group, ['AIC-UI-03']).length === 0;
  const rejected = missingRequired(group.slice(1), ['AIC-UI-03']).length > 0;
  rec('AIC-UI-03', 'required-not-run-nonzero', complete && rejected,
    '四态均已验证=' + complete + '，抽掉一项后拒绝=' + rejected);
}
// UI-04（5 腿）
for (const legId of ['real-refresh-control-global-refresh', 'late-arrival-six-events-requestid',
                     'no-backfill-of-old-b', 'abort-accounted-separately', 'required-not-run-nonzero']) {
  const hit = deepResults.filter((r) => r.caseId === 'AIC-UI-04' && r.legId === legId);
  rec('AIC-UI-04', legId, hit.length > 0 && hit.every((r) => r.status === 'PASS'),
      hit.map((r) => r.detail).join(' | ') || '(缺结果)');
}
// UI-05（5 腿；old-jar-me-401 由驱动 CookieJar 重放）
for (const legId of ['real-logout-post', 'relogin-clean-state', 'delayed-response-no-leak']) {
  const hit = deepResults.filter((r) => r.caseId === 'AIC-UI-05' && r.legId === legId);
  rec('AIC-UI-05', legId, hit.length > 0 && hit.every((r) => r.status === 'PASS'),
      hit.map((r) => r.detail).join(' | ') || '(缺结果)');
}
const oldSession = deepResults.filter(r => r.caseId === 'AIC-UI-05' && r.legId === 'old-cookiejar-replay-401');
rec('AIC-UI-05', 'old-jar-me-401', staleOk && oldSession.length === 1 && oldSession[0].status === 'PASS',
  staleDetail + '；' + (oldSession[0]?.detail || '浏览器旧会话未验证'));
{
  const hit = deepResults.filter((r) => r.caseId === 'AIC-UI-05' && r.legId === 'required-not-run-nonzero');
  rec('AIC-UI-05', 'required-not-run-nonzero', hit.length > 0 && hit.every((r) => r.status === 'PASS'),
      (hit.map((r) => r.detail).join(' | ') || '(缺结果)'));
}

const counts = legs.reduce((m, l) => (m[l.status] = (m[l.status] || 0) + 1, m), {});
fs.writeFileSync(path.join(runDir, 'replay-summary.json'), JSON.stringify({
  runId, generatedAt: new Date().toISOString(),
  vitestExit: vit.status,
  vitest: vitSummary, buildExit: build.status, tabsProbe: tabsRaw ? { apiTotal: tabsRaw.apiTotal, tabs: tabsRaw.results.length } : null,
  playwrightExit: deepStatus, staleCookie: { ok: staleOk, detail: staleDetail },
  legs, counts,
}, null, 2));
log('counts = ' + JSON.stringify(counts));
const fails = legs.filter((l) => l.status !== 'PASS');
const failed = legs.length !== 23 || missingRequired(deepResults).length > 0 || fails.length > 0 || deepStatus !== 0 || vit.status !== 0;
log(failed ? 'RESULT FAIL legs=' + fails.length + ' playwright=' + deepStatus : 'RESULT ALL PASS');
process.exit(failed ? 9 : 0);
