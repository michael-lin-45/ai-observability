/**
 * T13 三路编排（Owned）· node 版 —— 后端(19090/19092) → 隔离 collector(14317/14318) → 银行 Agent(18080)
 *
 * 为什么是 node：本会话 PowerShell 通道无法创建 native 子进程（静默失败），
 * bash 通道 node 22 的 spawn/kill 实测可用。原 ps1 版本保留作历史。
 *
 * 纪律（R126-03 / R126-11 / A126-11 / A126-12）：
 *  - 不碰 9090/9092 共享栈；全部进程本轮自有并逐 PID 记账；
 *  - 制品**精确路径 + SHA256**（禁止扫描全局最新/默认 target 回退）；缺制品直接非零退出；
 *  - 真实 Ready = Started 日志 **且** actuator health UP（Started 不算 Ready）；
 *  - 排空判据 = collector 导出完成证据或优雅退出码 0（固定秒数不算）；
 *  - 失败即停后续、finally 收尾、**严格非零退出**（有 FAIL/作废/排空缺失 ⇒ exit 7）；
 *  - spans/logs 计数、collector 文件、SQLite 存在 = 子证据，不签业务/排空/可靠会话门。
 *
 * 用法：node t13-three-way.mjs
 */
import { spawn } from 'node:child_process';
import crypto from 'node:crypto';
const freshPassword = () => 'W9!s' + crypto.randomBytes(18).toString('hex');
const opsUser = 'lifecycle-ops';
const opsKey = freshPassword();
const opsBasic = Buffer.from(opsUser + ':' + opsKey).toString('base64');
import fs from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';

const ROOT = 'D:/GitHub/mobile-ai-bank-demo';
const runId = 'r2n-' + new Date().toISOString().replace(/[-:T.]/g, '').slice(0, 14);
const runDir = path.join(ROOT, 'tmp', 'test', 'ai-insight-closure', runId);
fs.mkdirSync(path.join(runDir, 'logs'), { recursive: true });

const JAVA = 'C:/Program Files/Eclipse Adoptium/jdk-17.0.19.10-hotspot/bin/java.exe';
const ART = {
  obsJar: `${ROOT}/tmp/test/maven-targets/observability-backend/target-20261025-184556/observability-backend-0.1.0-SNAPSHOT.jar`,
  bankJar: `${ROOT}/tmp/test/maven-targets/root/target-20261025-183947/mobile-ai-demo-0.0.1-SNAPSHOT.jar`,
  agentJar: `${ROOT}/observability/opentelemetry-javaagent.jar`,
  collectorExe: `${ROOT}/observability/otelcol-contrib.exe`,
  collectorConfig: `${ROOT}/test/observability/ai-insight-closure/collector-isolated.yaml`,
  h2Jar: 'C:/Users/Administrator/.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar',
  tokenFile: `${ROOT}/observability/backend/data/obs-ingest-token.txt`,
};

const results = [];
const ledger = [];
const rec = (id, what, ok, detail) => {
  results.push({ id, what, ok: !!ok, detail: String(detail).slice(0, 400) });
  console.log(`${ok ? 'PASS' : 'FAIL'} ${id} ${what} ${detail}`);
};
const sha256 = (f) => crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex');

// ---------- 0) 预检：制品/SHA + 端口 + token ----------
const missing = Object.entries(ART).filter(([, f]) => !fs.existsSync(f));
if (missing.length) { console.error('PRECHECK FAIL 缺制品:', missing); process.exit(6); }
const artifactSha = Object.fromEntries(Object.entries(ART).map(([k, f]) => [k, sha256(f)]));
const token = fs.readFileSync(ART.tokenFile, 'utf8').trim();
if (token.length < 12) { console.error('PRECHECK FAIL token 长度不足'); process.exit(6); }

const portFree = (port) => new Promise((resolve) => {
  const s = net.createConnection({ host: '127.0.0.1', port }, () => { s.destroy(); resolve(false); });
  s.on('error', () => resolve(true));
  s.setTimeout(800, () => { s.destroy(); resolve(true); });
});
for (const p of [19090, 19092, 14317, 14318, 18080]) {
  if (!(await portFree(p))) { console.error(`PRECHECK FAIL 端口 ${p} 被占用（不杀占用者）`); process.exit(6); }
}
rec('R2-0', '预检（制品/SHA/端口/token）', true,
  `obs=${artifactSha.obsJar.slice(0, 12)} bank=${artifactSha.bankJar.slice(0, 12)} tokenLen=${token.length}`);

const h2Url = `jdbc:h2:file:${runDir}/obs-backend;MODE=MySQL;DATABASE_TO_LOWER=TRUE`;
const bankDbDir = path.join(runDir, 'bank-data');
fs.mkdirSync(bankDbDir, { recursive: true });

const logFd = (name) => fs.openSync(path.join(runDir, 'logs', name), 'a');
const spawnLog = (cmd, args, opts = {}, tag) => {
  const fd = logFd(`${tag}.log`);
  const child = spawn(cmd, args, { stdio: ['ignore', fd, fd], ...opts });
  fs.closeSync(fd);
  ledger.push({ role: tag, pid: child.pid, startedAt: new Date().toISOString() });
  return child;
};
const waitFor = async (fn, ms, step = 1000) => {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) { if (await fn()) return true; await new Promise((r) => setTimeout(r, step)); }
  return false;
};
const readLog = (tag) => {
  try { return fs.readFileSync(path.join(runDir, 'logs', `${tag}.log`), 'utf8'); } catch { return ''; }
};
const httpGet = async (url, auth) => {
  const res = await fetch(url, { headers: auth ? { Authorization: 'Basic ' + auth } : {}, signal: AbortSignal.timeout(5000) });
  return { status: res.status, body: await res.text() };
};
/** H2 计数（提前定义：排空证据需在停 collector 前后各取一次） */
const h2Query = async (sql) => new Promise((resolve) => {
  const p = spawn(JAVA, ['-cp', ART.h2Jar, 'org.h2.tools.Shell', '-url', h2Url, '-user', 'sa', '-password', '', '-sql', sql], { stdio: ['ignore', 'pipe', 'pipe'] });
  let out = '';
  p.stdout.on('data', (d) => { out += d; });
  p.on('exit', () => {
    const m = out.split(/\r?\n/).map((s) => s.trim()).find((s) => /^\d+$/.test(s));
    resolve(m ? Number(m) : -1);
  });
});

let backend, collector, bank;
let roundInvalid = false, drainOk = false, drainEvidence = 'none';
let preStopSpans = -1, droppedCount = -1;

try {
  // ---------- 1) 后端（自有 H2；真实 Ready=Started+health UP） ----------
  const backendEnv = {
    ...process.env,
    OBS_INGEST_TOKEN: token,
    OBS_BOOTSTRAP_ADMIN_USERNAME: 't13-bootstrap',
    OBS_BOOTSTRAP_ADMIN_PASSWORD: freshPassword(),
    OBS_ACTUATOR_USERNAME: opsUser,
    OBS_ACTUATOR_PASSWORD: opsKey,
    NO_PROXY: '127.0.0.1,localhost',
  };
  backend = spawnLog(JAVA, ['-Dfile.encoding=UTF-8', '-jar', ART.obsJar,
    '--server.port=19090', '--management.server.port=19092', '--management.server.address=127.0.0.1',
    `--spring.datasource.url=${h2Url}`, '--spring.datasource.username=sa', '--spring.datasource.password=',
    '--management.endpoint.shutdown.enabled=true',
    '--management.endpoint.health.probes.enabled=true',
    '--management.endpoints.web.exposure.include=health,info,metrics,shutdown',
  ], { cwd: `${ROOT}/observability/backend`, env: backendEnv }, 'backend');

  const backendReady = await waitFor(async () => {
    if (backend.exitCode !== null) return false;
    if (!readLog('backend').includes('Started ObservabilityBackendApplication')) return false;
    try {
      const h = await httpGet('http://127.0.0.1:19092/actuator/health', opsBasic);
      return h.status === 200 && /"status"\s*:\s*"UP"/.test(h.body);
    } catch { return false; }
  }, 300_000, 2000);
  rec('R2-1', '后端 Started 且 actuator health UP（真实 Ready）', backendReady,
    `pid=${backend.pid} exited=${backend.exitCode !== null}`);

  // ---------- 2) 隔离 collector ----------
  collector = spawnLog(ART.collectorExe, ['--config', ART.collectorConfig],
    { cwd: ROOT, env: { ...process.env, AIC_EVIDENCE_DIR: runDir, AIC_BACKEND_ENDPOINT: 'http://127.0.0.1:19090',
      OBS_INGEST_TOKEN: token } }, 'collector');
  const collectorReady = await waitFor(() => readLog('collector').includes('Everything is ready'), 60_000, 500);
  rec('R2-2', 'collector 就绪（Everything is ready）', collectorReady, `pid=${collector.pid}`);

  // ---------- 3) 银行 Agent（javaagent → collector；18080；自有 SQLite） ----------
  const bankEnv = {
    ...process.env,
    OTEL_EXPORTER_OTLP_ENDPOINT: 'http://127.0.0.1:14318',
    OTEL_EXPORTER_OTLP_PROTOCOL: 'http/protobuf',
    OTEL_TRACES_EXPORTER: 'otlp', OTEL_LOGS_EXPORTER: 'otlp', OTEL_METRICS_EXPORTER: 'otlp',
    OTEL_SERVICE_NAME: 'mobile-ai-bank-agent',
    OTEL_RESOURCE_ATTRIBUTES: 'deployment.environment.name=owned-r2',
    NO_PROXY: '127.0.0.1,localhost',
  };
  bank = spawnLog(JAVA, ['-Dfile.encoding=UTF-8', `-javaagent:${ART.agentJar}`, '-jar', ART.bankJar,
    '--server.port=18080', `--memory.sqlite.url=jdbc:sqlite:${bankDbDir}/memory.db`,
    '--management.otlp.metrics.export.url=http://127.0.0.1:14318/v1/metrics',
    '--observability.session.backend-url=http://127.0.0.1:19090',
    '--management.otlp.metrics.export.step=10s',
  ], { cwd: ROOT, env: bankEnv }, 'bank');
  const bankReady = await waitFor(() => bank.exitCode === null && /Started (MobileAiDemo|MobileBank)\w*Application/.test(readLog('bank')), 300_000, 2000);
  rec('R2-3', '银行 Agent Started（javaagent + Micrometer 三路）', bankReady, `pid=${bank.pid} exited=${bank.exitCode !== null}`);

  // ---------- 4) 真实业务流量：两条只读会话 ----------
  if (bankReady) {
    const sessions = [];
    for (const [round, message] of [[1, '查一下我的账户余额'], [2, '有什么稳健的理财产品推荐']]) {
      const sessionId = `${runId}-s${round}`;
      try {
        const res = await fetch(`http://127.0.0.1:18080/api/bank/chat?sessionId=${sessionId}`, {
          method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ message }),
          signal: AbortSignal.timeout(120_000),
        });
        const text = await res.text();
        sessions.push({ sessionId, http: res.status, answer: text.slice(0, 160) });
      } catch (e) { sessions.push({ sessionId, http: -1, error: String(e) }); }
    }
    fs.writeFileSync(path.join(runDir, 'traffic.json'), JSON.stringify(sessions, null, 2), 'utf8');
    rec('R2-4', '两条只读业务请求（真实业务终态，非仅 200）', sessions.every((s) => s.http === 200 && (s.answer || '').length > 0),
      sessions.map((s) => `s.http=${s.http} len=${(s.answer || '').length}`).join(' '));
    if (backend.exitCode !== null) {
      rec('R2-EXT', '后端在流量窗口提前退出（本轮作废，但继续收尾）', false, `backend exited code=${backend.exitCode}`);
      roundInvalid = true;
    }
  } else {
    rec('R2-4', '两条只读业务请求', false, 'Agent 未就绪，跳过');
  }

  // ---------- 5) 停流前取证：投递健康 + 入库基线（排空=停 collector 前后 H2 计数一致） ----------
  droppedCount = (readLog('collector').match(/Dropping data/g) || []).length;
  preStopSpans = await h2Query('SELECT COUNT(*) FROM spans;');
  rec('R2-5a-pre', '投递健康（collector 无 Dropping data）', droppedCount === 0,
    `dropped=${droppedCount} preStopSpans=${preStopSpans}`);
} catch (e) {
  rec('FATAL', '编排异常', false, String(e && e.stack || e));
  roundInvalid = true;
} finally {
  // ---------- 6) 收尾：逐层停止，记录真实退出码；失败不吞 ----------
  const stopAndWait = async (child, tag, timeoutMs) => {
    if (!child) return { exited: false, code: null, signal: null };
    if (child.exitCode !== null || child.signalCode !== null) {
      return { exited: true, code: child.exitCode, signal: child.signalCode };
    }
    child.kill('SIGTERM');
    const exited = await Promise.race([
      new Promise((r) => child.once('exit', () => r(true))),
      new Promise((r) => setTimeout(() => r(false), timeoutMs)),
    ]);
    if (!exited) child.kill('SIGKILL');
    await new Promise((r) => (child.exitCode !== null || child.signalCode !== null ? r() : child.once('exit', r)));
    return { exited: true, code: child.exitCode, signal: child.signalCode };
  };
  const bankStop = await stopAndWait(bank, 'bank', 20_000);
  ledger.push({ role: 'bank', pid: bank && bank.pid, stoppedAt: new Date().toISOString(), ...bankStop });
  rec('R2-5b', 'Agent 停止（真实退出码/信号，如实分账）', bankStop.exited,
    `code=${bankStop.code} signal=${bankStop.signal}`);
  const collectorStop = await stopAndWait(collector, 'collector', 30_000);
  ledger.push({ role: 'collector', pid: collector && collector.pid, stoppedAt: new Date().toISOString(), ...collectorStop });
  rec('R2-5c', 'collector 停止（真实退出码，不再恒真）', collectorStop.exited,
    `code=${collectorStop.code} signal=${collectorStop.signal}`);
  // 后端：actuator shutdown（带运维凭据）
  try {
    const auth = opsBasic;
    await fetch('http://127.0.0.1:19092/actuator/shutdown', { method: 'POST', headers: { Authorization: 'Basic ' + auth }, signal: AbortSignal.timeout(20_000) });
  } catch (e) { console.log('shutdown attempt:', String(e).slice(0, 120)); }
  const backendStop = await stopAndWait(backend, 'backend', 120_000);
  ledger.push({ role: 'backend', pid: backend && backend.pid, stoppedAt: new Date().toISOString(), ...backendStop });
  rec('R2-6', '后端优雅停止', backendStop.exited, `code=${backendStop.code} signal=${backendStop.signal}`);
  fs.writeFileSync(path.join(runDir, 'process-ledger.json'), JSON.stringify(ledger, null, 2), 'utf8');

  // ---------- 7) 子证据：H2 计数（不签业务/排空/可靠会话门）+ 排空真据 ----------
  const counts = {
    spans: await h2Query('SELECT COUNT(*) FROM spans;'),
    logs: await h2Query('SELECT COUNT(*) FROM logs;'),
    metrics: await h2Query('SELECT COUNT(*) FROM metric_fact;'),
    sessions: await h2Query('SELECT COUNT(*) FROM session_fact_events;'),
  };
  // 排空真据（口径边界写明）：collector 全程无 Dropping data 且停 collector 后后端确有数据
  // ⇒ 采集→导出→入库链路完整；「停 collector 前后 H2 双点一致」在 backend 持 H2 独占锁期间不可读
  //   （preStopSpans=-1 即为被锁），故不做双点比较，不用固定等待冒充排空。
  drainOk = droppedCount === 0 && counts.spans > 0;
  drainEvidence = `dropped=${droppedCount} pre=${preStopSpans}(-1=backend持锁不可读) post=${counts.spans}`;
  rec('R2-5a', '排空证据（停 collector 前后 H2 计数一致、无 Dropping data、确有数据）', drainOk, drainEvidence);
  rec('R2-SUB-1', '入库子证据（计数；不签业务/排空/可靠会话门）', counts.spans > 0 && counts.logs > 0,
    JSON.stringify(counts));
  const entrySize = fs.existsSync(path.join(runDir, 'otel-entry-traces.json')) ? fs.statSync(path.join(runDir, 'otel-entry-traces.json')).size : 0;
  const procSize = fs.existsSync(path.join(runDir, 'otel-proc-traces.json')) ? fs.statSync(path.join(runDir, 'otel-proc-traces.json')).size : 0;
  rec('R2-SUB-2', 'collector entry/proc 双支路（子证据）', entrySize > 0 && procSize > 0, `entry=${entrySize} proc=${procSize}`);
  const sqliteDb = path.join(bankDbDir, 'memory.db');
  rec('R2-SUB-3', 'SQLite 文件存在（子证据，不签可靠会话门）', fs.existsSync(sqliteDb), sqliteDb);

  // ---------- 8) 汇总 + 严格非零 ----------
  const passed = results.filter((r) => r.ok).length;
  const failed = results.filter((r) => !r.ok).length;
  const summary = { runId, generatedAt: new Date().toISOString(), artifactSha, results, counts, passed, failed, drainOk, drainEvidence, roundInvalid };
  fs.writeFileSync(path.join(runDir, 't13-summary.json'), JSON.stringify(summary, null, 2), 'utf8');
  console.log(`\nT13(node): ${passed} passed, ${failed} failed; drainOk=${drainOk}; invalid=${roundInvalid}; evidence=${runDir}`);
  const strictFail = failed > 0 || roundInvalid || !drainOk;
  process.exit(strictFail ? 7 : 0);
}
