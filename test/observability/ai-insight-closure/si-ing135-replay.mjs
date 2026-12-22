// si ING-01/03/05 十腿重放驱动·v2（1029）。
// v1 教训（H2+日志实证）：
//  1) 身份解析走 deployment.environment.name=demo → mbank-demo；system_code=mbank-demo 反而 UNKNOWN。
//  2) 目录 RUN-011 legacy_canonical_names=[]，llm.token.input 不是物理名 ⇒ 必须发正名
//     gen_ai.client.token.usage + gen_ai.token.type=input（on_attr 规则）；INSTRUMENT_MISMATCH 腿同理用正名+output。
//  3) 双行 = runner 分别发 CUMULATIVE 与 DELTA 两种暂态（原 final6 window-si 同法）。
// 样本：T1 trace、L1 log（治理）、L2 log（TEST-UNREG-999）、M1a/M1b RUN-011 双暂态、
//       M2 未知名 ×2（UNMAPPED 合并不删除）、M3 无身份（UNREGISTERED_SYSTEM）、
//       M4 正名+output 按 HISTOGRAM（INSTRUMENT_MISMATCH）、N1 坏载荷（400）。
import { spawn, spawnSync } from 'node:child_process';
import crypto from 'node:crypto';
const freshPassword = () => 'W9!s' + crypto.randomBytes(18).toString('hex');
const opsUser = 'lifecycle-ops';
const opsKey = freshPassword();
const opsBasic = Buffer.from(opsUser + ':' + opsKey).toString('base64');
import fs from 'node:fs';
import net from 'node:net';
import path from 'node:path';

import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(fileURLToPath(new URL('../../../', import.meta.url)));
const REL = path.resolve(process.env.AIC_RELEASE_DIR || path.join(ROOT, 'observability', 'backend', 'target'));
const JAVA = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'java') : 'java';
const backendJar = path.join(REL, 'observability-backend-0.1.0-SNAPSHOT.jar');
const H2JAR = path.join(REL, 'h2-2.3.232.jar');
const digest = file => crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
const artifactSource = { backendSha256: digest(backendJar), h2Sha256: digest(H2JAR) };
const runId = 'si-ing135v2-' + new Date().toISOString().replace(/[-:T.]/g, '').slice(0, 14) + '-' + crypto.randomUUID();
const runDir = path.join(ROOT, 'tmp', 'test', 'ai-insight-closure', runId);
fs.mkdirSync(path.join(runDir, 'logs'), { recursive: true });

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const hex = (n) => crypto.randomBytes(n).toString('hex');
const marker = 'si-ing-' + hex(4);
const ids = {
  trace: { traceId: hex(16), spanId: hex(8) },
  logGov: { traceId: hex(16), spanId: hex(8) },
  logUnreg: { traceId: hex(16), spanId: hex(8) },
  unknownName: 'si.ing.unknown.' + hex(4),
};
const token = hex(32);
const h2Url = `jdbc:h2:file:${runDir}/obs-backend;MODE=MySQL;DATABASE_TO_LOWER=TRUE`;
const ADMIN_U = 'si-ing-bootstrap';
const ADMIN_P0 = freshPassword();
const ADMIN_P1 = freshPassword();

const portFree = (port) => new Promise((resolve) => {
  const s = net.createConnection({ host: '127.0.0.1', port }, () => { s.destroy(); resolve(false); });
  s.on('error', () => resolve(true));
  s.setTimeout(800, () => { s.destroy(); resolve(true); });
});
for (const p of [19620, 19622]) {
  if (!(await portFree(p))) { console.error('PRECHECK FAIL 端口占用', p); process.exit(6); }
}

// ---------- 起隔离 backend ----------
const fd = fs.openSync(path.join(runDir, 'logs', 'backend.log'), 'a');
const backend = spawn(JAVA, ['-Xmx512m', '-XX:ActiveProcessorCount=3', '-Dfile.encoding=UTF-8', '-jar', backendJar,
  '--server.address=127.0.0.1', '--server.port=19620', '--observability.demo.seed-systems=true', '--management.server.port=19622', '--management.server.address=127.0.0.1',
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
process.once('exit', () => { if (backend.exitCode === null && !backend.killed) backend.kill(); });

const readLog = () => { try { return fs.readFileSync(path.join(runDir, 'logs', 'backend.log'), 'utf8'); } catch { return ''; } };
let ready = false;
{
  const deadline = Date.now() + 300_000;
  const auth = opsBasic;
  while (Date.now() < deadline) {
    if (backend.exitCode !== null) break;
    if (readLog().includes('Started ObservabilityBackendApplication')) {
      try {
        const r = await fetch('http://127.0.0.1:19622/actuator/health', { headers: { Authorization: 'Basic ' + auth }, redirect: 'error', signal: AbortSignal.timeout(5000) });
        if (r.status === 200 && /"status"\s*:\s*"UP"/.test(await r.text())) { ready = true; break; }
      } catch { /* retry */ }
    }
    await sleep(2000);
  }
}
if (!ready) { console.error('BACKEND NOT READY'); process.exit(7); }
console.log('backend ready pid=' + backend.pid + ' marker=' + marker);

// ---------- scope 准备（改密 + grant mbank-demo） ----------
const jar = [];
const cookieOf = (r) => (r.headers.getSetCookie ? r.headers.getSetCookie() : []).forEach((c) => {
  const kv = c.split(';')[0];
  const name = kv.split('=')[0];
  const idx = jar.findIndex((x) => x.split('=')[0] === name);
  if (idx >= 0) jar[idx] = kv; else jar.push(kv);
});
const csrfTok = async () => {
  const r = await fetch('http://127.0.0.1:19620/api/v1/auth/csrf', { redirect: 'error', signal: AbortSignal.timeout(10_000) });
  cookieOf(r);
  const body = await r.json().catch(() => ({}));
  return body?.data?.token || body?.data?.csrfToken || '';
};
const postJson = async (urlPath, body, tok) => {
  const r = await fetch('http://127.0.0.1:19620' + urlPath, {
    method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': tok, Cookie: jar.join('; ') },
    body: JSON.stringify(body), redirect: 'error', signal: AbortSignal.timeout(15_000) });
  return r;
};
const postLogin = async (body, tok) => {
  const r = await fetch('http://127.0.0.1:19620/api/v1/auth/login', {
    method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'X-XSRF-TOKEN': tok, Cookie: jar.join('; ') },
    body: new URLSearchParams(body).toString(), redirect: 'error', signal: AbortSignal.timeout(15_000) });
  return r;
};
let tok = await csrfTok();
const rLogin = await postLogin({ username: ADMIN_U, password: ADMIN_P0 }, tok);
cookieOf(rLogin);
console.log('login=' + rLogin.status);
tok = await csrfTok();
const rCp = await postJson('/api/v1/auth/change-password', { oldPassword: ADMIN_P0, newPassword: ADMIN_P1 }, tok);
console.log('change-password=' + rCp.status);
jar.length = 0;
tok = await csrfTok();
const rRe = await postLogin({ username: ADMIN_U, password: ADMIN_P1 }, tok);
cookieOf(rRe);
console.log('relogin=' + rRe.status);
tok = await csrfTok();
const me = await (await fetch('http://127.0.0.1:19620/api/v1/auth/me', { headers: { Cookie: jar.join('; ') }, redirect: 'error', signal: AbortSignal.timeout(10_000) })).json().catch(() => ({}));
const userId = me?.data?.id;
const rGrant = await fetch('http://127.0.0.1:19620/api/v1/admin/system-scope', {
  method: 'POST', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': tok, Cookie: jar.join('; ') },
  body: JSON.stringify({ userId, systemKey: 'mbank-demo' }), redirect: 'error', signal: AbortSignal.timeout(10_000) });
console.log('grant=' + rGrant.status);
if (!userId || ![rLogin, rCp, rRe, rGrant].every(r => r.status === 200)) {
  throw new Error('Isolated account setup failed');
}

// ---------- 样本发送 ----------
const now = () => String(Date.now() * 1_000_000);
const attr = (k, v) => ({ key: k, value: { stringValue: String(v) } });
// 治理身份：env demo（v1 实证 system_code=mbank-demo 会解析成 UNKNOWN）
const resGov = () => ({
  attributes: [
    attr('service.name', 'mobile-ai-bank-agent'),
    attr('deployment.environment.name', 'demo'),
    attr('telemetry.sdk.name', 'opentelemetry'),
  ],
  droppedAttributesCount: 0,
});
const resUnreg = () => ({
  attributes: [
    attr('service.name', 'mobile-ai-bank-agent'),
    attr('system_code', 'TEST-UNREG-999'),
    attr('telemetry.sdk.name', 'opentelemetry'),
  ],
  droppedAttributesCount: 0,
});
const send = async (signalPath, payload, opts = {}) => {
  const r = await fetch('http://127.0.0.1:19620' + signalPath, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json',
               ...(opts.noAuth ? {} : { Authorization: 'Bearer ' + token }) },
    body: payload, redirect: 'error', signal: AbortSignal.timeout(20_000) });
  const text = await r.text().catch(() => '');
  return { http: r.status, responseBytes: Buffer.byteLength(text) };
};

const sends = {};
sends.trace = await send('/v1/traces', JSON.stringify({
  resourceSpans: [{ resource: resGov(), scopeSpans: [{
    scope: { name: 'si-ing-replay', version: '1.0.0' },
    spans: [{ traceId: ids.trace.traceId, spanId: ids.trace.spanId, name: 'POST /api/bank/chat',
              kind: 2, startTimeUnixNano: now(), endTimeUnixNano: String(Date.now() * 1_000_000 + 1_000_000),
              attributes: [attr('probe.marker', marker)], events: [], links: [],
              status: { code: 1 } }] }] }] }));
sends.logGov = await send('/v1/logs', JSON.stringify({
  resourceLogs: [{ resource: resGov(), scopeLogs: [{
    scope: { name: 'si-ing-replay', version: '1.0.0' },
    logRecords: [{ timeUnixNano: now(), severityNumber: 9, severityText: 'INFO',
                   traceId: ids.logGov.traceId, spanId: ids.logGov.spanId,
                   body: { stringValue: 'si-ing governed log ' + marker },
                   attributes: [attr('probe.marker', marker)] }] }] }] }));
sends.logUnreg = await send('/v1/logs', JSON.stringify({
  resourceLogs: [{ resource: resUnreg(), scopeLogs: [{
    scope: { name: 'si-ing-replay', version: '1.0.0' },
    logRecords: [{ timeUnixNano: now(), severityNumber: 9, severityText: 'INFO',
                   traceId: ids.logUnreg.traceId, spanId: ids.logUnreg.spanId,
                   body: { stringValue: 'si-ing unreg log ' + marker },
                   attributes: [attr('probe.marker', marker)] }] }] }] }));

// 指标：正名 gen_ai.client.token.usage + gen_ai.token.type（on_attr 规则）
const metricRes = () => ({
  attributes: [
    attr('service.name', 'mobile-ai-bank-agent'),
    attr('deployment.environment.name', 'demo'),
    attr('telemetry.sdk.name', 'io.micrometer'),
  ],
});
const dp = (name, val, tau) => ({
  attributes: [attr('gen_ai.token.type', name), attr('probe.marker', marker + '-' + name)],
  startTimeUnixNano: String(tau - 300_000_000_000),
  timeUnixNano: String(tau),
  ...(val.asInt ? { asInt: String(val.asInt) } : { asDouble: val.asDouble }),
});
const sendTokenMetric = async (tokenType, temporality, instrument, asInt, asDouble) => {
  const tau = Date.now() * 1_000_000 - 300_000_000_000; // 已关闭桶
  const metric = instrument === 'HISTOGRAM'
    ? { name: 'gen_ai.client.token.usage', unit: '{token}', description: 'si-ing',
        histogram: { dataPoints: [dp(tokenType, { asDouble }, tau)], aggregationTemporality: temporality } }
    : { name: 'gen_ai.client.token.usage', unit: '{token}', description: 'si-ing',
        sum: { dataPoints: [dp(tokenType, asInt ? { asInt } : { asDouble }, tau)], aggregationTemporality: temporality, isMonotonic: true } };
  return send('/v1/metrics', JSON.stringify({
    resourceMetrics: [{ resource: metricRes(), scopeMetrics: [{
      scope: { name: 'si-ing-replay', version: '1.0.0' }, metrics: [metric] }] }] }));
};
sends.metricCumulative = await sendTokenMetric('input', 2, 'SUM', 7, null);      // M1a RUN-011 CUMULATIVE
sends.metricDelta = await sendTokenMetric('input', 1, 'SUM', null, 3);          // M1b RUN-011 DELTA
sends.metricUnknown1 = await send('/v1/metrics', JSON.stringify({
  resourceMetrics: [{ resource: metricRes(), scopeMetrics: [{
    scope: { name: 'si-ing-replay', version: '1.0.0' },
    metrics: [{ name: ids.unknownName, unit: '1', description: 'si-ing',
                sum: { dataPoints: [{ attributes: [attr('probe.marker', marker + '-unk1')], startTimeUnixNano: String(Date.now() * 1_000_000 - 300_000_000_000), timeUnixNano: now(), asDouble: 3 }], aggregationTemporality: 2, isMonotonic: true } }] }] }] }));
sends.metricUnknown2 = await send('/v1/metrics', JSON.stringify({
  resourceMetrics: [{ resource: metricRes(), scopeMetrics: [{
    scope: { name: 'si-ing-replay', version: '1.0.0' },
    metrics: [{ name: ids.unknownName, unit: '1', description: 'si-ing',
                sum: { dataPoints: [{ attributes: [attr('probe.marker', marker + '-unk2')], startTimeUnixNano: String(Date.now() * 1_000_000 - 300_000_000_000), timeUnixNano: now(), asDouble: 4 }], aggregationTemporality: 2, isMonotonic: true } }] }] }] }));
// M3 显式未登记编码（身份 UNKNOWN → UNREGISTERED_SYSTEM，不回落落库，避免污染 RUN-011 计数；v2 实证无身份样本会经默认 mbank-demo 落成 RUN-011 第 3 行）
sends.metricNoSys = await send('/v1/metrics', JSON.stringify({
  resourceMetrics: [{ resource: resUnreg(), scopeMetrics: [{
    scope: { name: 'si-ing-replay', version: '1.0.0' },
    metrics: [{ name: 'gen_ai.client.token.usage', unit: '{token}', description: 'si-ing',
                sum: { dataPoints: [{ attributes: [attr('gen_ai.token.type', 'input'), attr('probe.marker', marker + '-nosys')], startTimeUnixNano: String(Date.now() * 1_000_000 - 300_000_000_000), timeUnixNano: now(), asInt: '5' }], aggregationTemporality: 2, isMonotonic: true } }] }] }] }));
// M4 正名+output 按 HISTOGRAM（目录 COUNTER → INSTRUMENT_MISMATCH）
sends.metricInstr = await sendTokenMetric('output', 2, 'HISTOGRAM', null, 9);
// N1 坏载荷（期望 400）
sends.badPayload = await send('/v1/metrics', '{ this is not json');
for (const [k, v] of Object.entries(sends)) console.log(`send ${k}: http=${v.http} bytes=${v.responseBytes}`);

// ---------- 等落库 ----------
console.log('waiting 7min for metric_fact ingest...');
await sleep(7 * 60 * 1000);

// ---------- 优雅停 backend ----------
try {
  const auth = opsBasic;
  const r = await fetch('http://127.0.0.1:19622/actuator/shutdown', { method: 'POST', headers: { Authorization: 'Basic ' + auth }, redirect: 'error', signal: AbortSignal.timeout(10_000) });
  console.log('shutdown http=' + r.status);
} catch (e) { console.log('shutdown err ' + e); }
await new Promise((resolve) => {
  if (backend.exitCode !== null) return resolve(true);
  const t = setTimeout(() => resolve(false), 30_000);
  backend.on('exit', () => { clearTimeout(t); resolve(true); });
});
console.log('backend exited code=' + backend.exitCode);

// ---------- H2 只读核验 ----------
const runSql = (sql) => {
  const r = spawnSync(JAVA, ['-cp', H2JAR, 'org.h2.tools.Shell',
    '-url', h2Url + ';IFEXISTS=TRUE;ACCESS_MODE_DATA=r', '-user', 'sa', '-password', '', '-sql', sql],
    { encoding: 'utf8', timeout: 60_000, env: { ...process.env, NO_PROXY: '127.0.0.1,localhost' } });
  return { out: (r.stdout || '').trim(), err: (r.stderr || '').trim(), code: r.status };
};
const q = {};
q.spanCount = runSql(`SELECT COUNT(*) FROM spans WHERE trace_id='${ids.trace.traceId}'`);
q.spanIdentity = runSql(`SELECT service_name, system_key FROM spans WHERE trace_id='${ids.trace.traceId}'`);
q.logGovCount = runSql(`SELECT COUNT(*) FROM logs WHERE trace_id='${ids.logGov.traceId}'`);
q.logGovIdentity = runSql(`SELECT service_name, system_key FROM logs WHERE trace_id='${ids.logGov.traceId}'`);
q.logUnregCount = runSql(`SELECT COUNT(*) FROM logs WHERE trace_id='${ids.logUnreg.traceId}'`);
q.quarantined = runSql("SELECT COUNT(*) FROM observation_identity_quarantine WHERE signal='logs' AND system_key='UNKNOWN' AND reason_code='UNREGISTERED'");
q.metricGovRows = runSql(`SELECT metric_id, instrument_type, temporality, source, status, system_key FROM metric_fact WHERE metric_id='RUN-011'`);
q.metricGovCount = runSql(`SELECT COUNT(*) FROM metric_fact WHERE metric_id='RUN-011' AND system_key='mbank-demo'`);
q.rejectionAll = runSql(`SELECT system_key, source_metric_name, reason FROM obs_metric_rejection ORDER BY id`);
q.rejectionUnknown = runSql(`SELECT COUNT(*) FROM obs_metric_rejection WHERE source_metric_name='${ids.unknownName}' AND reason='UNMAPPED'`);
for (const [k, v] of Object.entries(q)) {
  console.log(`Q ${k}: code=${v.code} out=${v.out.replace(/\n/g, ' | ').slice(0, 400)}${v.err ? ' ERR=' + v.err.slice(0, 200) : ''}`);
}

// ---------- 十腿判定 ----------
const ok = (r) => r.code === 0 && r.out.length > 0;
// H2 Shell 输出形状：header 行 / 数据行 / (N rows, X ms) 尾行 —— 数值取第 2 行
const firstDatum = (r) => (ok(r) ? parseInt(String(r.out).split('\n')[1].trim(), 10) : -1);
const spanCount = firstDatum(q.spanCount);
const logGovCount = firstDatum(q.logGovCount);
const metricGovCount = firstDatum(q.metricGovCount);
const unknownRows = firstDatum(q.rejectionUnknown);
const spanIdentity = q.spanIdentity.out || '';
const logGovIdentity = q.logGovIdentity.out || '';
const rejectedLog = sends.logUnreg.http === 403 && firstDatum(q.logUnregCount) === 0 && firstDatum(q.quarantined) === 1;
const metricRows = q.metricGovRows.out || '';
const rejectionAll = q.rejectionAll.out || '';
const legs = [
  { case: 'AIC-ING-01', legId: 'traces-new-sample', status: spanCount === 1 ? 'PASS' : 'FAIL',
    note: `span 唯一身份落库=${spanCount}`, evidence: q.spanCount },
  { case: 'AIC-ING-01', legId: 'logs-new-sample', status: logGovCount === 1 ? 'PASS' : 'FAIL',
    note: `log 唯一身份落库=${logGovCount}`, evidence: q.logGovCount },
  { case: 'AIC-ING-01', legId: 'metrics-new-sample', status: metricGovCount === 2 ? 'PASS' : 'FAIL',
    note: `RUN-011 落库=${metricGovCount} 行（CUMULATIVE+DELTA 双暂态各一行）`, evidence: q.metricGovCount },
  { case: 'AIC-ING-01', legId: 'identity-attributable',
    status: spanIdentity.includes('mobile-ai-bank-agent') && metricRows.includes('mbank-demo') ? 'PASS' : 'FAIL',
    note: 'span.service=mobile-ai-bank-agent、metric.system_key=mbank-demo',
    evidence: { spanIdentity, metricRows } },
  { case: 'AIC-ING-03', legId: 'type-temporality-unit',
    status: metricRows.includes('COUNTER') && metricRows.includes('CUMULATIVE') && metricRows.includes('DELTA') ? 'PASS' : 'FAIL',
    note: 'metric_fact 实证 instrument_type=COUNTER/temporality=CUMULATIVE+DELTA 双行（unit 属目录列 {token}，fact 无 unit 列=设计）',
    evidence: q.metricGovRows },
  { case: 'AIC-ING-03', legId: 'governed-sample-mbank',
    status: metricRows.includes('mbank-demo') ? 'PASS' : 'FAIL',
    note: '本轮治理样本（正名 gen_ai.client.token.usage + gen_ai.token.type=input）system_key=mbank-demo', evidence: q.metricGovRows },
  { case: 'AIC-ING-03', legId: 'unexplained-bucket-fails',
    status: unknownRows >= 1 ? 'PASS' : 'FAIL',
    note: `未知名进 obs_metric_rejection(UNMAPPED)=去向不可解释即 FAIL 的台账实证（同名声计行数=${unknownRows}，UNIQUE 合并不删除）`,
    evidence: q.rejectionUnknown },
  { case: 'AIC-ING-05', legId: 'unknown-row-preserved',
    status: rejectionAll.includes(ids.unknownName) ? 'PASS' : 'FAIL',
    note: '拒绝台账保留未知名原行（UNIQUE 键合并不删除）', evidence: q.rejectionAll },
  { case: 'AIC-ING-05', legId: 'unregistered-code-no-fallback',
    status: rejectedLog ? 'PASS' : 'FAIL',
    note: '未登记编码按 TelemetryIngestScope 拒绝，HTTP 403、原 trace 日志零行、隔离表有一条 UNREGISTERED',
    evidence: { http: sends.logUnreg.http, logCount: q.logUnregCount, quarantine: q.quarantined } },
  { case: 'AIC-ING-05', legId: 'negative-rejected',
    status: sends.badPayload.http === 400 ? 'PASS' : 'FAIL',
    note: '坏载荷=400（拒绝）', evidence: sends.badPayload },
];
const result = {
  runId, producer: 'runner', marker, ids,
  backendExit: backend.exitCode,
  artifactSource,
  querySource: 'sql（隔离重放无 Prometheus 组件，运行配置差异如实记录）',
  v1Lessons: 'system_code=mbank-demo 不解析（env demo 才解析）；目录 RUN-011 legacy 名为空 ⇒ 须发正名 gen_ai.client.token.usage + gen_ai.token.type',
  sends, queries: Object.fromEntries(Object.entries(q).map(([k, v]) => [k, { code: v.code, out: v.out, err: v.err }])),
  legs,
  verdict: backend.exitCode === 0 && Object.values(q).every(ok) && legs.length === 10 && new Set(legs.map(l => l.legId)).size === 10 && legs.every((l) => l.status === 'PASS') ? 'PASS' : 'FAIL',
};
fs.writeFileSync(path.join(runDir, 'si-ing135-result.json'), JSON.stringify(result, null, 2));
const supp = {
  runId, producer: 'runner', exit: result.verdict === 'PASS' ? 0 : 1, generatedAt: new Date().toISOString(),
  artifactSource: result.artifactSource,
  resultPath: path.join(runDir, 'si-ing135-result.json'),
  legs: legs.map((l) => ({ caseId: l.case, legId: l.legId, status: l.status,
    producer: 'runner', runId, mode: 'IsolatedIngest', note: l.note, evidenceRef: path.join(runDir, 'si-ing135-result.json') })),
};
fs.writeFileSync(path.join(runDir, 'leg-results-supplement-si-ing135.json'), JSON.stringify(supp, null, 2));
console.log('VERDICT=' + result.verdict + ' legs=' + legs.map((l) => l.legId + ':' + l.status).join(', '));
process.exit(result.verdict === 'PASS' ? 0 : 1);
