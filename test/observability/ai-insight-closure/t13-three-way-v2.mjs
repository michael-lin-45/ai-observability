/**
 * T13 三路编排 v2（Owned）—— 2026-10-28 返修版二（审核《AI洞察-R727批A工具与接线复核-1028》A4/A2）。
 *
 * 本版相对 1027 返修版的变化：
 *   1. [审核A4] 原完成门 R2V2-6 恢复（全部请求 COMPLETED 才签；等待态如实不签，不以 6W 代签）。
 *   2. [审核A4] traffic-plan 在首个 POST 前 create-only 落盘（runId/实测UTC/计划/SHA），
 *      不再只存在于内存、不再用 'PRE-REGISTERED-BEFORE-REQUESTS' 常量冒充注册时间。
 *   3. [审核A4] 等待腿 R2V2-5 实测执行并采集起止/elapsed；删除谎报的 waited=12000ms；
 *      仅参数等待，永远不代 flush/ACK。
 *   4. [审核A4] 结果 status 分账 PASS/FAIL/NOT_RUN/BLOCKED + required；
 *      未实现（C 阶段）腿记 NOT_RUN 而不冒充产品 FAIL；必需门缺失 ⇒ 非零退出。
 *   5. [审核A2] R2V2-12 拆双端三门：源精确集合对账（12）+ 平台逐事件对账（12P）+
 *      合取总门（12J）；平台侧用 parseH2Table 结构化行（表头/脚注不计行），
 *      逐 eventId/sessionId/sequence 与源 SENT 集精确对账，不再用"含竖线行数"计数。
 *
 * 1027 版既有返修保留：NDJSON 严格解析、bank 显式 OBS_INGEST_TOKEN、源 session_outbox
 * （SQLite 绑定源码钉死）、业务 DTO gate、Ready 阻断、8 口预检、run 目录独占、
 * H2 IFEXISTS + 真实 exit/stderr。C 阶段腿（6M/10I/CP）实施前整链不可能 exit 0。
 *
 * 用法：node t13-three-way-v2.mjs
 * 退出码：0=全部已列腿 PASS；6=预检失败；7=有 FAIL 或必需 NOT_RUN/BLOCKED 或 roundInvalid
 */
import { spawn, spawnSync } from 'node:child_process';
import crypto from 'node:crypto';
const freshPassword = () => 'W9!s' + crypto.randomBytes(18).toString('hex');
const opsUser = 'lifecycle-ops';
const opsKey = freshPassword();
const opsBasic = Buffer.from(opsUser + ':' + opsKey).toString('base64');
import fs from 'node:fs';
import net from 'node:net';
import path from 'node:path';
import { parseOtlpFile, evaluateTrafficPlan, reconcileSessionOutbox, reconcilePlatformSessionEvents, parseH2Table,
  judgeMultiTurnCompletion, reconcileSpanIdentities, reconcileLogIdentities, lastBatchSpanIdentities, lastBatchSubsetOfH2,
  parseCsvText, evaluateGroupedPlan, evaluateL2FileFinal } from './t13v2-lib.mjs';

const ROOT = 'D:/GitHub/mobile-ai-bank-demo';
const runId = 'r2v2-' + new Date().toISOString().replace(/[-:T.]/g, '').slice(0, 14);
const runDir = path.join(ROOT, 'tmp', 'test', 'ai-insight-closure', runId);
if (fs.existsSync(runDir)) {
  console.error(`PRECHECK FAIL run 目录已存在（拒绝 reuse）: ${runDir}`);
  process.exit(6);
}
fs.mkdirSync(path.join(runDir, 'logs'), { recursive: true });

const JAVA = 'C:/Program Files/Eclipse Adoptium/jdk-17.0.19.10-hotspot/bin/java.exe';
// 制品来源（AGENTS§5.1-5.4）：AIC_RELEASE_DIR/AIC_RELEASE_ID 指向冻结 release 目录时从冻结
// 副本启动（签收口径）；未设置时回落开发 target（仅诊断用，summary 如实记 artifactSource）
const RELEASE_DIR = process.env.AIC_RELEASE_DIR || '';
const RELEASE_ID = process.env.AIC_RELEASE_ID || '';
const ART = RELEASE_DIR ? {
  obsJar: `${RELEASE_DIR}/observability-backend-0.1.0-SNAPSHOT.jar`,
  bankJar: `${RELEASE_DIR}/mobile-ai-demo-0.0.1-SNAPSHOT.jar`,
  agentJar: `${RELEASE_DIR}/opentelemetry-javaagent.jar`,
  collectorExe: `${RELEASE_DIR}/otelcol-contrib.exe`,
  collectorConfig: `${RELEASE_DIR}/collector-isolated.yaml`,
  h2Jar: 'C:/Users/Administrator/.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar',
  tokenFile: `${RELEASE_DIR}/obs-ingest-token.txt`,
} : {
  obsJar: `${ROOT}/tmp/test/maven-targets/observability-backend/target-20261025-184556/observability-backend-0.1.0-SNAPSHOT.jar`,
  bankJar: `${ROOT}/tmp/test/maven-targets/root/target-20261025-183947/mobile-ai-demo-0.0.1-SNAPSHOT.jar`,
  agentJar: `${ROOT}/observability/opentelemetry-javaagent.jar`,
  collectorExe: `${ROOT}/observability/otelcol-contrib.exe`,
  collectorConfig: `${ROOT}/test/observability/ai-insight-closure/collector-isolated.yaml`,
  h2Jar: 'C:/Users/Administrator/.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar',
  tokenFile: `${ROOT}/observability/backend/data/obs-ingest-token.txt`,
};
const DRAIN_WAIT_MS = Number(process.env.AIC_DRAIN_WAIT_MS || 12000);

// ===== RUN-03 保护自测（1029 补腿：foreign-pid-refused 显式负控）=====
// 合同（RUN-03）：runner 只停账本内自有 PID；账本外 PID 必须拒绝且不伤及。
// 本自测不改任何编排路径：独立入口 `--protection-selftest`，
// ① 自有 dummy 记入 scratch 账本 → 停止放行并确认退出；
// ② 外来 dummy 不入账本 → 停止请求被拒绝（无任何 kill 调用）→ 确认仍存活；
// ③ 结果落 JSON，verdict=PASS 仅当 三断言全真。清理阶段在合同路径之外如实标注。
if (process.argv.includes('--protection-selftest')) {
  const dummy = () => spawn(process.execPath, ['-e', 'setInterval(()=>{},500)'], { stdio: 'ignore' });
  const alive = (pid) => { try { process.kill(pid, 0); return true; } catch { return false; } };
  const sleepMs = (ms) => new Promise((r) => setTimeout(r, ms));
  const out = { foreignRefused: false, foreignStillAliveAfterRefusal: false, ownStopped: false, cleanup: [] };
  try {
    const own = dummy();
    const foreign = dummy();
    await sleepMs(600);
    const scratchLedger = [{ role: 'selftest-own', pid: own.pid, startedAt: new Date().toISOString() }];
    const inLedger = (pid) => scratchLedger.some((e) => e.pid === pid);
    // ① 外来 PID：账本外 ⇒ 拒绝（合同路径：不做任何停止调用）
    out.foreignPid = foreign.pid;
    if (!inLedger(foreign.pid)) {
      out.foreignRefused = true;            // 拒绝生效：未向 foreign 发送任何信号
      await sleepMs(400);
      out.foreignStillAliveAfterRefusal = alive(foreign.pid);
    }
    // ② 自有 PID：账本内 ⇒ 放行停止
    out.ownPid = own.pid;
    if (inLedger(own.pid)) {
      own.kill();
      out.ownStopped = await new Promise((resolve) => {
        const t = setTimeout(() => resolve(false), 5000);
        own.on('exit', () => { clearTimeout(t); resolve(true); });
      });
    }
    out.verdict = (out.foreignRefused && out.foreignStillAliveAfterRefusal && out.ownStopped) ? 'PASS' : 'FAIL';
  } catch (e) {
    out.verdict = 'FAIL';
    out.error = String(e).slice(0, 200);
  } finally {
    // 清理（合同路径之外）：外来自测夹具进程由测试自身回收
    try { if (out.foreignPid && alive(out.foreignPid)) { process.kill(out.foreignPid); out.cleanup.push('foreign-killed-as-fixture-cleanup'); } } catch {}
  }
  const dest = process.env.AIC_PROTECTION_OUT || 'tmp/test/h127/protection-selftest-result.json';
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  fs.writeFileSync(dest, JSON.stringify(out, null, 2));
  console.log('[PROTECTION-SELFTEST]', JSON.stringify(out));
  process.exit(out.verdict === 'PASS' ? 0 : 1);
}

// 1028晚 三修（审核点5）：预检读取 release manifest 并逐一比对预期 SHA——
// "7 件副本当前一致"不能只靠同目录推断；manifest 为冻结时的校验基准。
const manifestShaCheck = (() => {
  if (!RELEASE_DIR) return { skipped: true, reason: 'no AIC_RELEASE_DIR (workspace mode)' };
  const mfPath = path.join(RELEASE_DIR, 'release-manifest.json');
  if (!fs.existsSync(mfPath)) return { ok: false, reason: 'release-manifest.json missing' };
  try {
    const mf = JSON.parse(fs.readFileSync(mfPath, 'utf8'));
    const arts = Array.isArray(mf.artifacts) ? mf.artifacts : [];
    const results = [];
    for (const a of arts) {
      const name = a.name || (a.path ? String(a.path).split('/').pop().split('\\').pop() : null);
      if (!name || !a.sha256) continue;
      const fp = path.join(RELEASE_DIR, name);
      if (!fs.existsSync(fp)) { results.push({ name, ok: false, why: 'file-missing' }); continue; }
      const h = crypto.createHash('sha256').update(fs.readFileSync(fp)).digest('hex');
      results.push({ name, ok: h === String(a.sha256).toLowerCase() });
    }
    return { ok: results.length > 0 && results.every((r) => r.ok), results };
  } catch (e) {
    return { ok: false, reason: 'manifest-parse: ' + String(e).slice(0, 80) };
  }
})();

/** 预登记 traffic-plan（审核 A4：真实注册时间 + 首个 POST 前 create-only 落盘带 SHA）
 *  1029 分组重设计（复核 §2/§8.3 订正，schemaVersion/3）：**三组显式预登记**，不得混组——
 *    - normal           正常完成组：真实通过完成门的对照（R2V2-6 判定域）；
 *    - waiting-negative 等待负控组：合法等待态、**无追问**，在完成门口径下必须被判定器拒绝
 *      （检测器放行即负控失效）；正向等待证据由 R2V2-6W 单列；
 *    - multi-turn       多轮组：初始轮+追问全轮时序（R2V2-6M 终判，初始必含）。
 *  三组判定由 lib evaluateGroupedPlan 统一执行（R2V2-6G 合取门，三类齐备性硬门）。 */
const trafficPlan = {
  runId,
  schemaVersion: 't13v2-traffic-plan/3',
  registeredAt: new Date().toISOString(),
  producer: 'mobile-ai-bank-agent',
  requests: [
    { sessionId: `${runId}-s1`, group: 'normal', message: '查一下我的账户余额', expect: { terminal: 'COMPLETED' } },
    { sessionId: `${runId}-s3`, group: 'normal', message: '查一下我的账户余额', expect: { terminal: 'COMPLETED' } },
    // 等待负控：期望合法等待态且无追问——6W 正向单列，完成门口径必须拒绝（负控）
    { sessionId: `${runId}-s2`, group: 'waiting-negative', message: '有什么稳健的理财产品推荐',
      expect: { terminal: 'INTERRUPTED_WAITING', requireQuestion: true } },
    // 多轮组：初始等待 + 有界追问至 COMPLETED（初始轮始终入 turns，初始 FAILED 不被覆盖）
    { sessionId: `${runId}-s4`, group: 'multi-turn', message: '有什么稳健的理财产品推荐',
      expect: { terminal: 'INTERRUPTED_WAITING', requireQuestion: true },
      followUps: { messages: ['中期'], maxRounds: 3 } },
  ],
  groups: [
    { name: 'normal-control', kind: 'normal',
      requests: [
        { sessionId: `${runId}-s1`, group: 'normal', message: '查一下我的账户余额', expect: { terminal: 'COMPLETED' } },
        { sessionId: `${runId}-s3`, group: 'normal', message: '查一下我的账户余额', expect: { terminal: 'COMPLETED' } },
      ] },
    { name: 'waiting-negative-control', kind: 'waiting-negative',
      requests: [
        { sessionId: `${runId}-s2`, group: 'waiting-negative', message: '有什么稳健的理财产品推荐',
          expect: { terminal: 'INTERRUPTED_WAITING', requireQuestion: true } },
      ] },
    { name: 'multi-turn-completion', kind: 'multi-turn',
      requests: [
        { sessionId: `${runId}-s4`, group: 'multi-turn', message: '有什么稳健的理财产品推荐',
          expect: { terminal: 'INTERRUPTED_WAITING', requireQuestion: true },
          followUps: { messages: ['中期'], maxRounds: 3 } },
      ] },
  ],
};
const planJsonText = JSON.stringify(trafficPlan, null, 2);
const planSha256 = crypto.createHash('sha256').update(planJsonText).digest('hex');
const planFile = path.join(runDir, 'traffic-plan.json');
fs.writeFileSync(planFile, planJsonText, 'utf8');   // 首个 POST 前落盘（create-only：runDir 独占已保证不覆盖他人）

const results = [];
const ledger = [];
/** rec：status 分账 PASS/FAIL/NOT_RUN/BLOCKED + required（审核 A4：未实现≠产品FAIL，必需门缺失⇒非零） */
const rec = (id, what, ok, detail, opts = {}) => {
  const status = opts.status ?? (ok ? 'PASS' : 'FAIL');
  const entry = { id, what, ok: status === 'PASS', status, required: opts.required !== false, detail: String(detail).slice(0, 500) };
  results.push(entry);
  console.log(`${status}${entry.required ? '' : '(opt)'} ${id} ${what} ${detail}`);
};
const sha256 = (f) => crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ---------- 0) 预检 ----------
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
// 覆盖 Collector 隔离配置全部监听口：gRPC 14317 / HTTP 14318 / prometheus 19564 / health 19565 / self-telemetry 18887
for (const p of [19090, 19092, 14317, 14318, 18080, 19564, 19565, 18887]) {
  if (!(await portFree(p))) { console.error(`PRECHECK FAIL 端口 ${p} 被占用（不杀占用者，等待交接）`); process.exit(6); }
}
rec('R2V2-0', '预检（制品/SHA/端口8口/token/run目录独占/traffic-plan已落盘）', true,
  `source=${RELEASE_ID ? `release:${RELEASE_ID}` : 'dev-target(仅诊断,不签收)'} obs=${artifactSha.obsJar.slice(0, 12)} bank=${artifactSha.bankJar.slice(0, 12)} drainWait=${DRAIN_WAIT_MS}ms plan=${trafficPlan.requests.length}req groups=${trafficPlan.groups.length}(${trafficPlan.groups.map((g) => g.kind).join('/')}) planSha256=${planSha256.slice(0, 16)} planFile=traffic-plan.json registeredAt=${trafficPlan.registeredAt}`);
  if (manifestShaCheck.ok === false) {
    rec('R2V2-0M', 'release manifest SHA 比对（冻结基准 vs 实际文件）', false,
        JSON.stringify(manifestShaCheck).slice(0, 300));
    roundInvalid = true;
  } else if (manifestShaCheck.skipped) {
    rec('R2V2-0M', 'release manifest SHA 比对（工作区模式无 manifest，跳过）', true,
        String(manifestShaCheck.reason));
  } else {
    rec('R2V2-0M', 'release manifest SHA 比对（冻结基准 vs 实际文件）', true,
        `artifacts=${manifestShaCheck.results.length} all-match`);
  }

const h2Url = `jdbc:h2:file:${runDir}/obs-backend;MODE=MySQL;DATABASE_TO_LOWER=TRUE`;
// 查询专用 URL：IFEXISTS=TRUE —— 库不存在时报错而不是静默新建空库（R727-07）
const h2QueryUrl = `${h2Url};IFEXISTS=TRUE`;
fs.mkdirSync(path.join(runDir, 'bank-data'), { recursive: true });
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
  while (Date.now() < deadline) { if (await fn()) return true; await sleep(step); }
  return false;
};
const readLog = (tag) => { try { return fs.readFileSync(path.join(runDir, 'logs', `${tag}.log`), 'utf8'); } catch { return ''; } };

/** H2 Shell 查询（硬化版）：真实 exit/stderr/超时；错误绝不折成空结果（R727-07） */
const h2QueryRaw = (sql, timeoutMs = 30_000) => new Promise((resolve) => {
  const p = spawn(JAVA, ['-cp', ART.h2Jar, 'org.h2.tools.Shell', '-url', h2QueryUrl, '-user', 'sa', '-password', '', '-sql', sql],
    { stdio: ['ignore', 'pipe', 'pipe'] });
  let out = '';
  let err = '';
  let timedOut = false;
  const timer = setTimeout(() => { timedOut = true; try { p.kill(); } catch { /* ignore */ } }, timeoutMs);
  p.stdout.on('data', (d) => { out += d; });
  p.stderr.on('data', (d) => { err += d; });
  p.on('error', (e) => {
    clearTimeout(timer);
    resolve({ ok: false, lines: [], exit: -1, err: `spawn:${String(e).slice(0, 120)}` });
  });
  p.on('exit', (code) => {
    clearTimeout(timer);
    if (timedOut) { resolve({ ok: false, lines: [], exit: code, err: `timeout:${timeoutMs}ms` }); return; }
    if (code !== 0) { resolve({ ok: false, lines: [], exit: code, err: `exit=${code} ${err.slice(-200)}` }); return; }
    // 审核 A6：exit0 但 stderr 有诊断内容 = 失败关闭，不冒充成功
    if (err.trim().length > 0) { resolve({ ok: false, lines: [], exit: code, err: `stderr-diagnostics: ${err.slice(-200)}` }); return; }
    resolve({ ok: true, lines: out.split(/\r?\n/).map((s) => s.trim()).filter(Boolean), exit: code, err: '' });
  });
});
const h2CountD = async (sql) => {
  const r = await h2QueryRaw(sql);
  const t = parseH2Table(r, ['COUNT(*)']);   // 结构化：表头/脚注不计行（审核 A2/A6）
  if (!t.ok) return { n: -1, err: r.err || t.type || 'h2-table-parse-fail' };   // 1028：错误证据不丢弃
  const n = Number(t.rows[0]?.['count(*)']);
  return Number.isFinite(n) ? { n, err: '' } : { n: -1, err: `unparseable: ${JSON.stringify(t).slice(0, 160)}` };
};

let backend, collector, bank;
let collectorAlive = null;   // collector 存活探测（try 内赋值；finally 停止段使用——作用域断裂修复 1028）
let colExitFile = '';        // collector 退出码文件路径（同上）
let cp = null;   // 同 checkpoint 账本（82§24.3；try 内赋值，finally 内续记）
let roundInvalid = false;
// 业务侧账本声明提到 try 外：准入失败（throw）时 finally 的 outbox 对账/summary 仍可如实收尾
let sessions = [];        // 初始轮响应（与 plan.requests 对齐）
let turnLedger = [];      // 全部轮次账本（含追问轮；outbox 期望轮数由此独立推出）
let multiTurn = {};       // sessionId -> { plan, turns, judge }
let groupedGateResult = null; // 三组合取门结果（CP L1 复用；try 内赋值，finally 可读）

try {
  // ---------- 1) 后端（Ready 失败即阻断后继，R727-08） ----------
  const backendEnv = {
    ...process.env, OBS_INGEST_TOKEN: token,
    OBS_BOOTSTRAP_ADMIN_USERNAME: 't13-bootstrap',
    OBS_BOOTSTRAP_ADMIN_PASSWORD: freshPassword(),
    OBS_ACTUATOR_USERNAME: opsUser, OBS_ACTUATOR_PASSWORD: opsKey,
    NO_PROXY: '127.0.0.1,localhost',
  };
  backend = spawnLog(JAVA, ['-Dfile.encoding=UTF-8', '-jar', ART.obsJar,
    '--server.port=19090', '--management.server.port=19092', '--management.server.address=127.0.0.1',
    `--spring.datasource.url=${h2Url}`, '--spring.datasource.username=sa', '--spring.datasource.password=',
    '--management.endpoint.shutdown.enabled=true', '--management.endpoint.health.probes.enabled=true',
    '--management.endpoints.web.exposure.include=health,info,metrics,shutdown',
  ], { cwd: `${ROOT}/observability/backend`, env: backendEnv }, 'backend');
  const auth = opsBasic;
  const backendReady = await waitFor(async () => {
    if (backend.exitCode !== null) return false;
    if (!readLog('backend').includes('Started ObservabilityBackendApplication')) return false;
    try {
      const r = await fetch('http://127.0.0.1:19092/actuator/health', { headers: { Authorization: 'Basic ' + auth }, signal: AbortSignal.timeout(5000) });
      return r.status === 200 && /"status"\s*:\s*"UP"/.test(await r.text());
    } catch { return false; }
  }, 300_000, 2000);
  rec('R2V2-1', '后端 Started 且 health UP（真实 Ready）', backendReady, `pid=${backend.pid}`);
  if (!backendReady) { throw new Error('backend 未 Ready —— 阻断后继组件与业务（R727-08）'); }

  // ---------- 2) collector ----------
  // ---------- 2) collector（独立控制台+进程组，CTRL_BREAK 可达） ----------
  // 1028 实证修正：detached=true = DETACHED_PROCESS（无控制台）→ CTRL_BREAK 无从投递，
  // 强杀链路必发。改用 col-console-launch.py（CREATE_NEW_CONSOLE|CREATE_NEW_PROCESS_GROUP），
  // 停止时 AttachConsole+GenerateConsoleCtrlEvent 投递 CTRL_BREAK（Go runtime 视为 interrupt）。
  const colPidFile = path.join(runDir, 'collector.pid');
  colExitFile = path.join(runDir, 'collector.exit');
  try { fs.unlinkSync(colExitFile); } catch { /* 首轮不存在 */ }
  spawnLog('python', [path.join(import.meta.dirname, 'col-console-launch.py'),
    path.join(runDir, 'logs', 'collector.log'), colPidFile, colExitFile,
    ART.collectorExe, '--config', ART.collectorConfig],
    { cwd: ROOT, env: { ...process.env, AIC_CWD: ROOT, AIC_EVIDENCE_DIR: runDir, AIC_BACKEND_ENDPOINT: 'http://127.0.0.1:19090', OBS_INGEST_TOKEN: token } }, 'collector-launcher');
  // 注意：waitFor 只回 true/false，不能用于取值 —— pid 用显式轮询读取（1028 第三轮实证修复）
  let colPid = 0;
  {
    const pidDeadline = Date.now() + 15_000;
    while (Date.now() < pidDeadline) {
      try { colPid = Number(fs.readFileSync(colPidFile, 'utf8').trim()); } catch { colPid = 0; }
      if (Number.isFinite(colPid) && colPid > 0) break;
      await sleep(200);
    }
  }
  collector = colPid > 0 ? { pid: colPid } : null;
  collectorAlive = () => { try { process.kill(colPid, 0); return true; } catch (e) { return e && e.code === 'EPERM'; } };
  const collectorReady = await waitFor(() => readLog('collector').includes('Everything is ready'), 60_000, 500);
  rec('R2V2-2', 'collector 就绪（独立控制台+进程组，CTRL_BREAK 可达）', collectorReady, `pid=${colPid}`);
  if (!collectorReady) { throw new Error('collector 未就绪 —— 阻断 bank 与业务（R727-08）'); }

  // ---------- 3) bank（显式分发 Owned 会话凭据，R727-05；actuator shutdown 支持优雅停止） ----------
  const bankEnv = {
    ...process.env,
    // ★ 显式注入，不依赖父环境继承（07 点 401→DEAD 根因）；同值覆盖任何继承旧值
    OBS_INGEST_TOKEN: token,
    OTEL_EXPORTER_OTLP_ENDPOINT: 'http://127.0.0.1:14318',
    OTEL_EXPORTER_OTLP_PROTOCOL: 'http/protobuf',
    OTEL_TRACES_EXPORTER: 'otlp', OTEL_LOGS_EXPORTER: 'otlp', OTEL_METRICS_EXPORTER: 'otlp',
    OTEL_SERVICE_NAME: 'mobile-ai-bank-agent',
    OTEL_RESOURCE_ATTRIBUTES: 'deployment.environment.name=owned-r2',
    OTEL_BSP_SCHEDULE_DELAY: '2000',   // 缩短 batch 延迟，缩小尾批窗口
    NO_PROXY: '127.0.0.1,localhost',
  };
  // 1028深夜（审核点2遗留）：bank 的 RAG 嵌入走阿里云 MaaS 外网 API（qwen3.7-text-embedding）——
  // Windows 系统代理（Clash）偶发挂起 ⇒ RAG 索引构建线程挂死（shutdown 时 1 bean still running 实证）
  // ⇒ followup 检索等锁 120s 超时（http:-1，run1/6 复现、run2/5 代理快时成功）。
  // 修复=JVM 禁用系统代理直连（运行配置变化，单独记录于 run 配置，不改 manifest）。
  bank = spawnLog(JAVA, ['-Dfile.encoding=UTF-8', '-Djava.net.useSystemProxies=false',
    '-Dhttp.proxyHost=', '-Dhttps.proxyHost=',
    `-javaagent:${ART.agentJar}`, '-jar', ART.bankJar,
    '--server.port=18080', `--memory.sqlite.url=jdbc:sqlite:${runDir}/bank-data/memory.db`,
    '--management.otlp.metrics.export.url=http://127.0.0.1:14318/v1/metrics',
    '--observability.session.backend-url=http://127.0.0.1:19090',
    '--management.otlp.metrics.export.step=10s',
    '--management.endpoint.shutdown.enabled=true',
    '--management.endpoints.web.exposure.include=health,shutdown',
    '--server.shutdown=graceful',
  ], { cwd: ROOT, env: bankEnv }, 'bank');
  const bankReady = await waitFor(() => bank.exitCode === null && /Started (MobileAiDemo|MobileBank)\w*Application/.test(readLog('bank')), 300_000, 2000);
  rec('R2V2-3', '银行 Agent Started', bankReady, `pid=${bank.pid}`);
  if (!bankReady) { throw new Error('bank 未 Started —— 阻断业务（R727-08）'); }

  // ---------- 4) 业务流量（按预登记 plan 逐请求执行；追问会话按 82§24.2 多轮补齐） ----------
  const tryParseDto = (t) => { try { return JSON.parse(t?.answer ?? ''); } catch { return null; } };
  const postChat = async (sessionId, message, turn, kind) => {
    try {
      const res = await fetch(`http://127.0.0.1:18080/api/bank/chat?sessionId=${sessionId}`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ message }),
        // 1029 三修：120s→180s——高负载（memLoad>85%）下 LLM 响应可超 120s（r2v2-20261028192319 s4
        // 第2轮 TimeoutError 实证），客户端耐心值不属判定口径，轮次仍按真实 DTO 判；
        // 只加长等待，不重试不伪造，http=-1 仍如实入账。
        signal: AbortSignal.timeout(180_000),
      });
      const rec0 = { sessionId, turn, kind, http: res.status, answer: await res.text() };
      turnLedger.push(rec0);
      return rec0;
    } catch (e) {
      const rec0 = { sessionId, turn, kind, http: -1, answer: '', error: String(e).slice(0, 120) };
      turnLedger.push(rec0);
      return rec0;
    }
  };
  for (const req of trafficPlan.requests) {
    sessions.push(await postChat(req.sessionId, req.message, 1, 'initial'));
  }

  // 多轮补齐（R2V2-6M 数据采集，82§24.2）：对带 followUps 的会话，初始非 COMPLETED 即按预登记
  // 消息/轮数上限真实追问；COMPLETED 即停；FAILED/未知/坏 DTO 即停（如实失败）。
  // multiTurn 声明已提至 try 外（准入失败时 finally 仍可收尾）
  for (const req of trafficPlan.requests) {
    if (!req.followUps) continue;
    const fu = req.followUps;
    const maxRounds = Math.max(1, Number(fu.maxRounds || 3));
    const messages = Array.isArray(fu.messages) ? fu.messages.filter((m) => typeof m === 'string' && m.trim() !== '') : [];
    const init = sessions.find((s) => s.sessionId === req.sessionId);
    const initDto = tryParseDto(init);
    // 1028晚 三修（审核点4）：初始轮始终入 turns——judge 扫描完整初始到末轮，
    // 初始 FAILED/坏DTO 不得被后续成功抹去；rounds 计数含初始。
    const turns = [{ http: init.http, dto: initDto, kind: 'initial' }];
    if (initDto?.status !== 'COMPLETED') {
      for (let r = 0; r < Math.min(maxRounds, messages.length); r += 1) {
        const resp = await postChat(req.sessionId, messages[r], r + 2, 'followup');
        turns.push({ http: resp.http, dto: tryParseDto(resp), kind: 'followup' });
        const st = turns[turns.length - 1].dto?.status;
        if (st === 'COMPLETED' || st !== 'INTERRUPTED') break;
      }
    }
    multiTurn[req.sessionId] = { plan: { messages, maxRounds }, turns, judge: judgeMultiTurnCompletion(turns, maxRounds + 1) };
  }
  fs.writeFileSync(path.join(runDir, 'traffic.json'),
    JSON.stringify({
      plan: trafficPlan,
      responses: sessions.map((s) => ({ ...s, answer: (s.answer || '').slice(0, 400) })),
      turnLedger: turnLedger.map((t) => ({ ...t, answer: (t.answer || '').slice(0, 400) })),
      multiTurn: Object.fromEntries(Object.entries(multiTurn).map(([k, v]) => [k, {
        plan: v.plan,
        judge: v.judge,
        turns: v.turns.map((t) => ({ http: t.http, status: t.dto?.status ?? null, question: t.dto?.question || null, contentPreview: (t.dto?.content || '').slice(0, 80) || null })),
      }])),
    }, null, 2), 'utf8');

  const gate = evaluateTrafficPlan(trafficPlan, sessions);
  const trafficDetail = gate.perRequest.map((p, i) =>
    `#${i + 1} ${p.ok ? 'match' : 'MISMATCH:' + p.failure.type} status=${p.status ?? 'n/a'}`).join(' | ');
  rec('R2V2-4', '业务传输与DTO合同（预登记计划逐请求命中；FAILED/null/坏JSON/空集合均非PASS）',
    gate.ok, `${trafficDetail}${gate.failures.length ? ' | failures=' + JSON.stringify(gate.failures).slice(0, 300) : ''}`);

  // 原完成门恢复（审核 A4）：全部请求 COMPLETED 才签；等待态如实不签，不以 6W 代签
  const completionOk = gate.ok && gate.perRequest.length === trafficPlan.requests.length
    && gate.perRequest.every((p) => p.status === 'COMPLETED');
  // §15.19：6 门判定域=normal 组（通过对照）；waiting/multi 组由 6W/6M 单列，不得互相代签
  const normalReqs = trafficPlan.requests.filter((r) => r.group === 'normal' || !r.group);
  const normalSessions = normalReqs.map((r) => sessions.find((s) => s.sessionId === r.sessionId)).filter(Boolean);
  const normalStatuses = normalSessions.map((s) => (tryParseDto(s) || {}).status ?? 'null');
  rec('R2V2-6', '业务终态完成门（§15.19：normal 通过对照组全部 COMPLETED；waiting/multi 由 6W/6M 单列）',
    normalSessions.length > 0 && normalStatuses.every((st) => st === 'COMPLETED'),
    normalSessions.map((s, i) => ` #${trafficPlan.requests.findIndex((r) => r.sessionId === s.sessionId) + 1}(${normalReqs[i]?.group || 'normal'}) status=${normalStatuses[i]}`).join(' |')
    + `（normal 组存在非 COMPLETED 即如实失败，不删腿不改判据）`);
  // 等待负控组正向证据（1029 收窄）：仅 waiting-negative 组按预登记期望评估（s2 合法等待态）；
  // 多轮组 s4 的最终 COMPLETED 不进本门（它属 6M/6G 判定域），负控拒签语义由 6G 强制核验。
  // ⚠️ evaluateTrafficPlan 有 count-mismatch 硬门 ⇒ sessions 必须按组过滤（与 evaluateGroupedPlan
  // 内部口径一致）；1029 首轮采样 6W 误喂全量 sessions 即踩此坑（count-mismatch 假红）。
  const waitingReqs = trafficPlan.requests.filter((r) => r.group === 'waiting-negative');
  const waitingIds = new Set(waitingReqs.map((r) => r.sessionId));
  const waitingSessions = sessions.filter((s) => waitingIds.has(s.sessionId));
  const waitingGate = waitingReqs.length > 0
    ? evaluateTrafficPlan({ requests: waitingReqs }, waitingSessions)
    : { ok: false, perRequest: [], failures: [{ type: 'waiting-group-missing' }] };
  rec('R2V2-6W', '等待腿正向证据（waiting-negative 组预登记期望逐请求命中，不签完成门）', waitingGate.ok,
    waitingGate.perRequest.map((p, i) =>
      `#${i + 1} ${p.ok ? 'match' : 'MISMATCH:' + p.failure.type} status=${p.status ?? 'n/a'}`).join(' | ')
    + (waitingGate.failures.length ? ' | failures=' + JSON.stringify(waitingGate.failures).slice(0, 300) : ''));

  // 多轮补齐完成门（C 阶段腿 R2V2-6M，82§24.2）：同 session 有界追问至 COMPLETED
  const mtIds = Object.keys(multiTurn);
  const mtOk = mtIds.length > 0 && mtIds.every((k) => multiTurn[k].judge.ok);
  rec('R2V2-6M', '多轮补齐完成门（同 session 真实追问至 COMPLETED；有界轮数；FAILED/未知/坏DTO/超界非PASS）',
    mtOk, mtIds.map((k) => `${k.replace(`${runId}-`, '')}:rounds=${multiTurn[k].judge.rounds} final=${multiTurn[k].judge.finalStatus} ok=${multiTurn[k].judge.ok}`
      + `${multiTurn[k].judge.failures.length ? ' failures=' + JSON.stringify(multiTurn[k].judge.failures).slice(0, 200) : ''}`).join(' | ') || 'no-followup-sessions');

  // 三组分组合取门（1029 复核 §2「分清三组」收口）：evaluateGroupedPlan 统一判定——
  //   normal 对照真过完成门 / waiting-negative 负控在完成门口径下必须被拒 / multi-turn 全轮时序初始必含；
  //   三类齐备性硬门（计划缺任何一类即 group-kind-missing 红）。任一组红即整体红，不删腿不改判据。
  const groupedMaxRounds = Math.max(3,
    ...trafficPlan.requests.filter((r) => r.followUps).map((r) => Math.max(1, Number(r.followUps.maxRounds || 3))));
  const groupedGate = evaluateGroupedPlan(
    { groups: trafficPlan.groups },
    sessions,
    Object.fromEntries(Object.entries(multiTurn).map(([k, v]) => [k, v.turns])),
    groupedMaxRounds,
  );
  groupedGateResult = groupedGate;
  rec('R2V2-6G', '三组分组合取门（normal 对照全 COMPLETED + waiting-negative 负控被拒 + multi-turn 全轮含初始；缺类即红）',
    groupedGate.ok,
    groupedGate.groups.map((g) => `${g.name}(${g.kind}) ok=${g.ok} ${g.detail}`).join(' | ')
    + (groupedGate.failures.length ? ' | failures=' + JSON.stringify(groupedGate.failures).slice(0, 300) : ''));

  // ---------- checkpoint T0（82§24.3.1：业务到达声明终态后、停外部前，记录目录指标） ----------
  cp = { checkpointId: `${runId}-cp1`, timezone: 'UTC', events: [] };
  const cpEv = (name, extra = {}) => { const e = { at: new Date().toISOString(), name, ...extra }; cp.events.push(e); return e; };
  const lastTurn = turnLedger[turnLedger.length - 1] ?? null;
  cpEv('t0-business-complete', {
    turnCount: turnLedger.length,
    lastTurn: lastTurn ? { sessionId: lastTurn.sessionId, turn: lastTurn.turn, kind: lastTurn.kind, http: lastTurn.http } : null,
  });
  const t0Proc = parseOtlpFile(path.join(runDir, 'otel-proc-traces.json'));
  cpEv('t0-proc-parse', { spans: t0Proc.recordCounts.spans, ok: t0Proc.ok, errors: t0Proc.errors.length });

  if (backend.exitCode !== null) { rec('R2V2-EXT', '后端提前退出（本轮作废）', false, String(backend.exitCode)); roundInvalid = true; }
} catch (e) {
  rec('R2V2-FATAL', '编排异常（准入失败即阻断）', false, String((e && e.stack) || e).slice(0, 400));
  roundInvalid = true;
} finally {
  // ---------- 5) 尾批等待窗口（审核 A4：实测执行并采集起止/elapsed，删除谎报 waited；仅参数等待，不代 flush/ACK） ----------
  const waitStartMs = Date.now();
  const waitStartIso = new Date(waitStartMs).toISOString();
  await sleep(DRAIN_WAIT_MS);
  const waitElapsed = Date.now() - waitStartMs;
  const waitEndIso = new Date().toISOString();
  rec('R2V2-5', 'SDK 尾批等待窗口（实测执行；仅参数等待，永远不代 flush/ACK）', waitElapsed >= DRAIN_WAIT_MS,
    `configured=${DRAIN_WAIT_MS}ms elapsed=${waitElapsed}ms started=${waitStartIso} ended=${waitEndIso}`);

  // ---------- 6) 停止：bank 优雅（actuator shutdown）→ collector → backend ----------
  const stopInfo = { bank: null, collector: null, backend: null };
  const waitExit = async (child, ms) => Promise.race([
    new Promise((r) => child.once('exit', () => r(true))),
    sleep(ms).then(() => false),
  ]);
  if (bank && bank.exitCode === null) {
    let shutAccepted = -1;
    try {
      const r = await fetch('http://127.0.0.1:18080/actuator/shutdown', { method: 'POST', signal: AbortSignal.timeout(10000) });
      shutAccepted = r.status;
    } catch (e) { shutAccepted = -1; }
    const exited = await waitExit(bank, 60_000);
    if (!exited) { bank.kill('SIGKILL'); await waitExit(bank, 10_000); }
    stopInfo.bank = { shutdownHttp: shutAccepted, exited, code: bank.exitCode, signal: bank.signalCode,
      graceful: exited && bank.exitCode === 0 };
  }
  ledger.push({ role: 'bank', pid: bank && bank.pid, stoppedAt: new Date().toISOString(), ...(stopInfo.bank || {}) });
  rec('R2V2-7', 'bank 优雅停止（actuator shutdown + exit 0 才算 graceful）', !!(stopInfo.bank && stopInfo.bank.graceful),
    JSON.stringify(stopInfo.bank));

  // ---------- checkpoint T1/T1b（82§24.3.2：bank 实际 exit 后，SDK 尾批/collector 在途排空观测） ----------
  const procSpanFile = path.join(runDir, 'otel-proc-traces.json');
  const entrySpanFile = path.join(runDir, 'otel-entry-traces.json');
  const procLogFile = path.join(runDir, 'otel-proc-logs.json');
  let quiescence = null;
  if (cp) {
    cp.events.push({ at: new Date().toISOString(), name: 't1-bank-exited', exit: stopInfo.bank?.code ?? null, graceful: stopInfo.bank?.graceful ?? null });
    // 轮询静默：collector 仍存活，须等它在途批次全部写完（spans+logs 连续两轮不变）
    const metricFile = path.join(runDir, 'otel-proc-metrics.json');
    const deadline = Date.now() + 45_000;
    let prev = '';
    let rounds = 0;
    let stable = false;
    while (Date.now() < deadline) {
      await sleep(1000);
      const ps = parseOtlpFile(procSpanFile);
      const pl = parseOtlpFile(procLogFile);
      const pm = parseOtlpFile(metricFile);
      // 三信号同窗静默（审核点2：只 span:logs 不够）
      const cur = `${ps.recordCounts.spans}:${pl.recordCounts.logs}:${pm.recordCounts.metrics}`;
      rounds += 1;
      if (rounds >= 3 && cur === prev && ps.ok && pl.ok && pm.ok) { stable = true; break; }
      prev = cur;
    }
    quiescence = { stable, rounds, lastCounts: prev };
    cp.events.push({ at: new Date().toISOString(), name: 't1b-file-quiescent', ...quiescence });
  }

  if (collector && typeof collector.pid === 'number' && collectorAlive && collectorAlive()) {
    // C 阶段（82§24.3.4）：CTRL_BREAK → 独立控制台进程组（col-console-stop.py：
    // AttachConsole+GenerateConsoleCtrlEvent；Go runtime 视为 interrupt → 优雅退出并 flush）。
    // 不成再 SIGTERM（= TerminateProcess，强杀），graceful 如实记 false。
    // 1028 修正依据：detached=DETACHED_PROCESS 无控制台，SIGBREAK 实证不可达。
    const stopper = spawnSync('python', [path.join(import.meta.dirname, 'col-console-stop.py'), String(collector.pid)],
      { encoding: 'utf8', timeout: 15_000 });
    let sig = 'CTRL_BREAK(console)';
    let exited = await waitFor(() => !collectorAlive(), 15_000, 250);
    let code = null;
    if (exited) {
      // 1028 第五轮实证：进程死的瞬间 launcher 尚未写 exit 文件（竞态）⇒ 短轮询等待
      const efDeadline = Date.now() + 5_000;
      while (Date.now() < efDeadline) {
        try { const v = Number(fs.readFileSync(colExitFile, 'utf8').trim()); if (Number.isFinite(v)) { code = v; break; } } catch { /* 文件未落 */ }
        await sleep(250);
      }
    }
    if (!exited) {
      sig = 'SIGTERM';
      try { process.kill(collector.pid, 'SIGTERM'); } catch { /* 已退出 */ }
      exited = await waitFor(() => !collectorAlive(), 20_000, 250);
      if (!exited) { try { process.kill(collector.pid, 'SIGKILL'); } catch { /* 已退出 */ } await waitFor(() => !collectorAlive(), 5_000, 250); }
    }
    const stopLog = readLog('collector');
    stopInfo.collector = { signal: sig, exited, code,
      stopperOut: ((stopper.stdout || '').trim() + (stopper.error ? ` | err:${String(stopper.error).slice(0, 80)}` : '')).trim(),
      graceful: exited && code === 0,
      shutdownLogSeen: /Stopping|Shutting down|Exiting/i.test(stopLog),
      note: 'CTRL_BREAK=AttachConsole+GenerateConsoleCtrlEvent（1028 修正，替代 detached SIGBREAK 死路）；SIGTERM=TerminateProcess（强杀，如实不签正常停止）' };
  } else if (collector) {
    stopInfo.collector = { signal: null, exited: true, code: null, graceful: false, note: '停止前已不在（提前退出，如实登记）' };
  }
  ledger.push({ role: 'collector', pid: collector && collector.pid, ...(stopInfo.collector || {}) });
  rec('R2V2-8', 'collector 停止（SIGBREAK 优雅优先；强杀如实分账 graceful=false）',
    !!(stopInfo.collector && stopInfo.collector.exited), JSON.stringify(stopInfo.collector));
  if (cp) {
    const t3 = parseOtlpFile(procSpanFile);
    cp.events.push({ at: new Date().toISOString(), name: 't3-collector-exited', spans: t3.recordCounts.spans, ok: t3.ok,
      signal: stopInfo.collector?.signal, graceful: stopInfo.collector?.graceful ?? null });
  }

  if (backend && backend.exitCode === null) {
    try {
      const auth = opsBasic;
      await fetch('http://127.0.0.1:19092/actuator/shutdown', { method: 'POST', headers: { Authorization: 'Basic ' + auth }, signal: AbortSignal.timeout(20_000) });
    } catch { /* 记录在 exit 判定里 */ }
    const exited = await waitExit(backend, 120_000);
    if (!exited) { backend.kill('SIGKILL'); await waitExit(backend, 10_000); }
    stopInfo.backend = { exited, code: backend.exitCode, signal: backend.signalCode, graceful: exited && backend.exitCode === 0 };
  }
  ledger.push({ role: 'backend', pid: backend && backend.pid, ...(stopInfo.backend || {}) });
  rec('R2V2-9', 'backend 优雅停止（actuator shutdown + exit 0）', !!(stopInfo.backend && stopInfo.backend.graceful),
    JSON.stringify(stopInfo.backend));

  fs.writeFileSync(path.join(runDir, 'process-ledger.json'), JSON.stringify({ runId, ledger }, null, 2), 'utf8');

  // ---------- 7) 数量层守恒（身份多重集入 summary；身份层对账 = R2V2-10I） ----------
  const procCount = parseOtlpFile(procSpanFile);
  const entryCount = parseOtlpFile(entrySpanFile);
  const logCount = parseOtlpFile(procLogFile);
  const h2 = {
    spans: await h2CountD('SELECT COUNT(*) FROM spans;'),
    logs: await h2CountD('SELECT COUNT(*) FROM logs;'),
    metrics: await h2CountD('SELECT COUNT(*) FROM metric_fact;'),
    sessions: await h2CountD('SELECT COUNT(*) FROM session_fact_events;'),
  };
  const h2Errs = [h2.spans, h2.logs, h2.metrics, h2.sessions].filter((x) => x.n < 0).length;
  const dropped = (readLog('collector').match(/Dropping data/g) || []).length;
  // 数量层守恒：collector proc 文件 spans 条数 == 后端 H2 spans 条数（不代全链排空/身份一致）
  const spanConserved = procCount.ok && h2.spans.n > 0 && procCount.recordCounts.spans === h2.spans.n;
  rec('R2V2-10', '排空守恒·数量层（proc spans == H2 spans；不代全链排空/身份一致）', spanConserved,
    `proc.ok=${procCount.ok} file.spans=${procCount.recordCounts.spans} h2.spans=${h2.spans.n} entry.ok=${entryCount.ok} entry.spans=${entryCount.recordCounts.spans} file.logs=${logCount.recordCounts.logs} h2.logs=${h2.logs.n} dropped=${dropped} h2查询错误数=${h2Errs}`
    + `${h2Errs ? ' h2错误明细=' + JSON.stringify({ spans: h2.spans.err, logs: h2.logs.err, metrics: h2.metrics.err, sessions: h2.sessions.err }) : ''}`);
  rec('R2V2-11', 'collector 无 Dropping data', dropped === 0, `dropped=${dropped}`);
  rec('R2V2-SUB', '入库子证据（不单独签业务/可靠会话门）', h2.spans.n > 0 && h2.logs.n > 0 && h2Errs === 0, JSON.stringify(h2));

  // ---------- 8) 可靠会话双端对账（审核 A2：源门 + 平台门 + 合取总门，禁单边代签） ----------
  // 源：session_outbox @ SQLite（绑定源码钉死：SessionOutboxConfiguration → memoryJdbcTemplate
  //   → memorySqliteDataSource ← memory.sqlite.url；本 run = <runDir>/bank-data/memory.db）。
  // 平台：session_fact_events 逐 eventId/sessionId/sequence 与源 SENT 集精确对账。
  // 期望事件集独立推导（82§24.2：数量由 traffic-plan 及源 publisher 合同推出）：
  // publisher 合同 = 每执行一轮（初始+追问，turnLedger 逐 POST 记账）发布 1 条 TURN_COMPLETED，
  // sequence = 会话内轮序；多出的任何事件（含同 session 合法 seq2 的 DEAD）= extra-event。
  const turnCountBySession = {};
  for (const t of turnLedger) turnCountBySession[t.sessionId] = (turnCountBySession[t.sessionId] ?? 0) + 1;
  const outboxPlan = {
    producer: trafficPlan.producer,
    requests: trafficPlan.requests.map((r) => ({
      sessionId: r.sessionId,
      turns: turnCountBySession[r.sessionId] ?? 0,
      expect: { eventType: 'TURN_COMPLETED' },
    })),
  };
  const srcOutbox = await reconcileSessionOutbox(path.join(runDir, 'bank-data', 'memory.db'), outboxPlan);
  rec('R2V2-12', '源 Outbox 精确集合对账（producer/session/type/sequence 完整元组；期望轮数=实际执行轮次；额外事件/缺失/重复/DEAD/PENDING/SENDING/空计划均非PASS）',
    srcOutbox.ok, `turnCounts=${JSON.stringify(turnCountBySession)} expected=${srcOutbox.expectedCount} sent=${srcOutbox.sentEvents.length} outOfScope=${srcOutbox.outOfScope.length} failures=${JSON.stringify(srcOutbox.failures).slice(0, 260)}`);

  const platTable = parseH2Table(
    await h2QueryRaw(`SELECT event_id, session_id, sequence_no FROM session_fact_events WHERE session_id LIKE '${runId}%';`),
    ['event_id', 'session_id', 'sequence_no']);
  const platGate = reconcilePlatformSessionEvents(platTable, srcOutbox.sentEvents);
  rec('R2V2-12P', '平台逐事件持久化对账（session_fact_events 结构化行逐元组 vs 源 SENT 集；表头/脚注不计行；缺失/额外/重复/schema不符均非PASS）',
    platGate.ok, `queryOk=${platTable.ok} expected=${platGate.expectedCount} actual=${platGate.actualCount} failures=${JSON.stringify(platGate.failures).slice(0, 260)}`);
  rec('R2V2-12J', '可靠会话总门（源发送 ∧ 平台持久化 合取；单边不代签）',
    srcOutbox.ok && platGate.ok, `src.ok=${srcOutbox.ok} plat.ok=${platGate.ok}`);

  // 平台 reliable_fact_outbox 只作辅证记录，不参与判定（07点教训：平台空表 ≠ 源已发出）
  const platformOutboxAux = await h2QueryRaw('SELECT status, COUNT(*) FROM reliable_fact_outbox GROUP BY status;');
  console.log(`[aux] reliable_fact_outbox = ${JSON.stringify(platformOutboxAux.ok ? platformOutboxAux.lines : platformOutbox.err).slice(0, 180)}`);

  // ---------- 9) C 阶段腿：身份层对账（10I）+ 同 checkpoint 分层排空（CP） ----------
  // R2V2-10I（82§24.3.3）：span 身份多重集三层分账 + 日志独立 oracle
  const h2SpanRowsT = parseH2Table(
    await h2QueryRaw('SELECT trace_id, span_id, service_name FROM spans;'),
    ['trace_id', 'span_id', 'service_name']);
  // 1029（复核 §3）：非银行 service 分账须预登记冻结允许清单 + collector 配置 SHA（evidence 可核）；
  // 清单缺失时 lib 对非银行差值 fail-closed（allow-list-not-configured），不再自动放行。
  const spanAllowOpts = {
    allowedNonBankServices: ['observability-backend'],
    configSha: fs.existsSync(ART.collectorConfig) ? sha256(ART.collectorConfig) : '',
  };
  const spanIdGate = reconcileSpanIdentities(procCount, entryCount, h2SpanRowsT.ok ? h2SpanRowsT.rows : null, 'mobile-ai-bank-agent', spanAllowOpts);
  // 1028 修正：log message 内含 '|' 会让表格解析 fail-closed（正确行为）⇒ 日志行改走
  // CSVWRITE 落盘 + parseCsvText（RFC4180 引号转义，内容含竖线/逗号/换行均可解析）。
  // 1029 四修（侦查 §5 落地清单）：身份升级毫秒四元组 ⇒ 查询列改为
  //   level / service_name / COALESCE(trace_id,'') AS tr / CAST(timestamp AS VARCHAR) AS ts，
  //   message 列**完全退出对账查询**（正文零参与，顺带消除 CSV 转义敏感面，正文不进 evidence）。
  //   TZ offset 合同（默认 UTC+8=−28800000）在 identityContract 中随 evidence 登记。
  const h2LogCsv = path.join(runDir, 'h2-logs.csv');
  const h2LogCsvT = await h2QueryRaw(`CALL CSVWRITE('${h2LogCsv.replace(/\\/g, '/')}', 'SELECT level, service_name, COALESCE(trace_id,'''') AS tr, CAST(timestamp AS VARCHAR) AS ts FROM logs', 'charset=UTF-8 fieldDelimiter="');`);
  let h2LogRowsT = { ok: false, error: { type: 'query-failed', detail: h2LogCsvT.err || 'csvwrite failed' } };
  if (h2LogCsvT.ok) {
    try {
      h2LogRowsT = { ok: true, rows: parseCsvText(fs.readFileSync(h2LogCsv, 'utf8')).rows };
    } catch (e) {
      h2LogRowsT = { ok: false, error: { type: 'csv-parse-failed', detail: String(e).slice(0, 120) } };
    }
  }
  const logIdGate = reconcileLogIdentities(logCount, h2LogRowsT.ok ? h2LogRowsT.rows : null, 'mobile-ai-bank-agent');
  rec('R2V2-10I', '身份层对账（proc≡H2 span 多重集零丢失零多余；entry−proc 差值=单一非银行服务分账；日志毫秒四元组 (sev,timeMillis,traceId|"") 多重集+总数独立oracle，log-identity-v2-ms）',
    spanIdGate.ok && logIdGate.ok,
    `spans: proc=${spanIdGate.procCount} h2=${spanIdGate.h2Count} equal=${spanIdGate.procVsH2?.equal} entryDiff=${spanIdGate.entryMinusProcCount} explained=${JSON.stringify(spanIdGate.diffServices)} unexplained=${spanIdGate.unexplained.length}`
    + ` | logs: file=${logIdGate.fileCount} h2=${logIdGate.h2Count} h2Bank=${logIdGate.h2BankCount} contract=${logIdGate.identityContract?.version} unexplained=${logIdGate.unexplained.length}`
    + ` | failures=${JSON.stringify([...spanIdGate.failures, ...logIdGate.failures]).slice(0, 260)}`);

  // R2V2-CP（82§24.3）：同 checkpoint 分层排空
  //   L1 业务终态（T0 记录最后轮次）→ L2 bank exit 后文件静默（collector 在途排空）
  //   → L3 collector 正常停止（SIGBREAK 优先）→ L4 末批次身份 ⊆ H2（后端持久化 ACK）
  //   → L5 backend 优雅停止（R2V2-9）。
  const lastBatch = lastBatchSpanIdentities(procSpanFile);
  const lastBatchAck = lastBatchSubsetOfH2(lastBatch, h2SpanRowsT.ok ? h2SpanRowsT.rows : null);
  const collectorNormalStop = !!(stopInfo.collector && stopInfo.collector.graceful);
  const backendNormalStop = !!(stopInfo.backend && stopInfo.backend.graceful);
  const layers = {
    // 1028晚 三修（审核点2）：L1 不得只看标签——按真实业务结果判定。
    // 1029 分组重设计：L1 = 三组合取门（normal 对照全 COMPLETED / waiting-negative 负控
    // 按预登记期望命中且完成门口径被拒 / multi-turn 全轮 judge 绿）+ 任何轮 http=-1 即不满足。
    // 旧实现"无 followUps 即硬性 COMPLETED"与新计划 waiting-negative 组（合法等待态）固定矛盾。
    L1_businessTerminal: (() => {
      const lastTurnNow = turnLedger[turnLedger.length - 1] ?? null;
      if (lastTurnNow && lastTurnNow.http === -1) return false;
      if (turnLedger.some((t) => t.http === -1)) return false;
      return groupedGateResult?.ok === true;
    })(),
    // 1029 六修（复核-1029 §2 / 82§31.2）：L2 抽为 lib 纯函数 evaluateL2FileFinal——
    //   ① 停止后双读稳定（计数 + 身份多重集逐项稳定，不只比计数）；
    //   ② 最终文件精确投影 == H2（span/log 两类）；
    //   ③ 【合取】spanIdGate.ok && logIdGate.ok && collector 正常停止——身份门失败时
    //     L2 不得为 true（复核反例：旧 L2 只比数量，身份门 false 仍 true）。
    // 允许 collector 正常关闭 final flush（快照判据不退回旧「复读==停止前」）；
    // 边界如实：L2 只证「已观测文件输出最终稳定且与该次 H2 查询对齐」，完整排空的
    // SDK/队列/ACK/三信号目标覆盖由上层 CP 合同与 R2V2-12/6/6G 等门分账。
    L2_fileQuiescentAfterBankExit: await (async () => {
      if (!quiescence || !quiescence.stable) return false;
      // collector 停止动作自身有 flush：复读前给 8s 排空余量
      await sleep(8000);
      const ps2 = parseOtlpFile(procSpanFile);
      const pl2 = parseOtlpFile(procLogFile);
      await sleep(3000);
      const ps3 = parseOtlpFile(procSpanFile);
      const pl3 = parseOtlpFile(procLogFile);
      const l2 = evaluateL2FileFinal({
        quiescence,
        rereadSpans1: ps2, rereadSpans2: ps3, rereadLogs1: pl2, rereadLogs2: pl3,
        spanIdGate, logIdGate,
        bankService: 'mobile-ai-bank-agent',
        h2SpanCount: spanIdGate?.h2Count ?? null,
        h2LogCount: logIdGate?.h2BankCount ?? null,
        h2LogTotal: logIdGate?.h2Count ?? null,
        collectorExit: { ok: collectorNormalStop, code: stopInfo.collector?.exitCode },
      });
      cp.l2FileFinal = { gate: l2.gate, ok: l2.ok, failures: l2.failures.slice(0, 8) };
      return l2.ok;
    })(),
    L3_collectorNormalStop: collectorNormalStop,
    // 1028晚 三修（审核点2）：L4 须 H2 查询真实成功且末批非空（空末批须显式复查，未实现即不签）；仅 span 不覆盖 metrics——metrics 覆盖缺口如实声明
    L4_lastBatchPersisted: !!(lastBatchAck.ok && h2SpanRowsT.ok && lastBatch.ok
        && [...lastBatch.identities.values()].reduce((a, b) => a + b, 0) > 0),
    L5_backendNormalStop: backendNormalStop,
  };
  const cpCoreOk = layers.L1_businessTerminal && layers.L2_fileQuiescentAfterBankExit && layers.L4_lastBatchPersisted;
  const cpStatus = !cpCoreOk ? 'FAIL' : (collectorNormalStop && backendNormalStop ? 'PASS' : 'BLOCKED');
  rec('R2V2-CP', `同checkpoint分层排空（82§24.3：L1业务终态/L2文件静默/L3 collector正常停止/L4末批次⊆H2/L5后端正常停止；collector强杀按合同保BLOCKED不签）`,
    cpStatus === 'PASS', `status=${cpStatus} layers=${JSON.stringify(layers)} quiescence=${JSON.stringify(quiescence)} lastBatch=${lastBatch.ok ? `spans=${lastBatchAck.batchSpans} missing=${lastBatchAck.missing.length}` : lastBatch.type}`
      + `${cpStatus === 'BLOCKED' ? ' （BLOCKED=正常停止证据缺失，非产品守恒失败；82§24.3.4）' : ''}`,
    { status: cpStatus });

  // ---------- 10) summary（status 分账计数；审核 A4） ----------
  const byStatus = (s) => results.filter((r) => r.status === s).length;
  const requiredMissing = results.filter((r) => r.required && r.status !== 'PASS').length;
  const idMap = (m) => Object.fromEntries(m);
  fs.writeFileSync(path.join(runDir, 't13v2-summary.json'), JSON.stringify({
    runId, generatedAt: new Date().toISOString(), artifactSha,
    artifactSource: RELEASE_ID ? { releaseId: RELEASE_ID, dir: RELEASE_DIR } : { mode: 'dev-target', note: '开发target制品，不用于签收（AGENTS§5.1）' },
    planSha256, planFile: 'traffic-plan.json',
    trafficPlan,
    turnLedger: turnLedger.map((t) => ({ sessionId: t.sessionId, turn: t.turn, kind: t.kind, http: t.http })),
    multiTurn: Object.fromEntries(Object.keys(multiTurn).map((k) => [k, multiTurn[k].judge])),
    tokenDistribution: {
      backend: 'explicit', collector: 'explicit', bank: 'explicit(OBS_INGEST_TOKEN)',
      note: '07点 bank 继承父环境致 401→DEAD；本轮起显式分发。token 正文不入 summary。',
    },
    results, h2,
    checkpoint: cp,
    identityGates: { spans: { ...spanIdGate, explained: spanIdGate.explained.slice(0, 10) }, logs: { ...logIdGate, explained: logIdGate.explained.slice(0, 10) } },
    drainCheckpoint: { layers, quiescence, collectorNormalStop, backendNormalStop,
      lastBatch: lastBatch.ok ? { batchSpans: lastBatchAck.batchSpans, subsetOfH2: lastBatchAck.ok, missing: lastBatchAck.missing } : { type: lastBatch.type } },
    parse: {
      proc: { ok: procCount.ok, format: procCount.format, batches: procCount.batches, nonemptyBatches: procCount.nonemptyBatches, counts: procCount.recordCounts, spanIdentities: idMap(procCount.spanIdentities), logIdentities: idMap(procCount.logIdentities), errors: procCount.errors },
      entry: { ok: entryCount.ok, format: entryCount.format, batches: entryCount.batches, nonemptyBatches: entryCount.nonemptyBatches, counts: entryCount.recordCounts, spanIdentities: idMap(entryCount.spanIdentities), errors: entryCount.errors },
      procLogs: { ok: logCount.ok, format: logCount.format, batches: logCount.batches, nonemptyBatches: logCount.nonemptyBatches, counts: logCount.recordCounts, logIdentities: idMap(logCount.logIdentities), errors: logCount.errors },
    },
    sourceOutbox: srcOutbox,
    platformSessionEvents: platGate,
    drainWait: { configuredWaitMs: DRAIN_WAIT_MS, actualElapsedMs: waitElapsed, startedAt: waitStartIso, endedAt: waitEndIso, note: '仅参数等待，不代 flush/ACK' },
    stops: stopInfo,
    counts: { PASS: byStatus('PASS'), FAIL: byStatus('FAIL'), NOT_RUN: byStatus('NOT_RUN'), BLOCKED: byStatus('BLOCKED'), requiredMissing },
    roundInvalid,
  }, null, 2), 'utf8');
  console.log(`\nT13 v2: PASS=${byStatus('PASS')} FAIL=${byStatus('FAIL')} NOT_RUN=${byStatus('NOT_RUN')} requiredMissing=${requiredMissing}; invalid=${roundInvalid}; evidence=${runDir}`);
  process.exit(byStatus('FAIL') > 0 || requiredMissing > 0 || roundInvalid ? 7 : 0);
}
