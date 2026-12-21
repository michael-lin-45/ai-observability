/**
 * t13v2-lib.selftest.mjs —— helper 库离线自测 v2（R727 批A返修 2026-10-28，82§27.1）。
 *
 * 运行器合同（审核 A0 全部落实）：
 *  - 用例异步串行 await，完成/拒绝/超时均落准确 status；同步先记 PASS 已废除。
 *  - unhandledRejection / 用例超时 / 必需用例失败或 NOT_RUN ⇒ 整体非零退出。
 *  - 计数从最终结果派生；夹具在 finally 清理；夹具落仓库 tmp/test（非 os.tmpdir）。
 *  - 缺夹具（如 07 点历史库）= NOT_RUN 且 required=false —— 必需正反控制全部用
 *    合成夹具，不依赖历史库是否存在。
 * SQL 夹具（审核 A0/07b/06b）：有效无表库 / 非法SQL / 坏字节库 / 缺路径 失败原因各自唯一；
 * 零字节库是 SQLite 合法空库（SELECT 1 成功）——作正控，不再冒充坏库反例。
 *
 * 退出码：0=全过；1=有 FAIL 或必需 NOT_RUN/BLOCKED 或未处理 Promise 拒绝。
 */
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import {
  parseOtlpFile, evaluateTrafficPlan, querySqliteViaPython,
  reconcileSessionOutbox, reconcilePlatformSessionEvents, parseH2Table,
  diffMultiset, judgeMultiTurnCompletion, reconcileSpanIdentities,
  reconcileLogIdentities, lastBatchSpanIdentities, lastBatchSubsetOfH2,
  parseCsvText, evaluateGroupedPlan, h2TsToMillis, evaluateL2FileFinal,
} from './t13v2-lib.mjs';

// C 阶段用例统一经 lib 命名空间调用（与上方具名导入同源）
const lib = {
  parseOtlpFile, evaluateTrafficPlan, querySqliteViaPython,
  reconcileSessionOutbox, reconcilePlatformSessionEvents, parseH2Table,
  diffMultiset, judgeMultiTurnCompletion, reconcileSpanIdentities,
  reconcileLogIdentities, lastBatchSpanIdentities, lastBatchSubsetOfH2,
  parseCsvText, evaluateGroupedPlan, h2TsToMillis,
};

const ROOT = path.resolve(import.meta.dirname, '..', '..', '..');   // test/observability/ai-insight-closure → 仓库根
const FIX_ROOT = path.join(ROOT, 'tmp', 'test', 't13v2-lib-selftest');
const fixDir = path.join(FIX_ROOT, `${Date.now()}-${process.pid}`);
fs.mkdirSync(fixDir, { recursive: true });

// ---------- 运行器（异步串行 await，审核 A0） ----------
const cases = [];
const caseRun = (name, fn, opts = {}) => cases.push({ name, fn, required: opts.required !== false });
const unhandled = [];
process.on('unhandledRejection', (r) => unhandled.push(String((r && r.stack) || r).slice(0, 300)));
const withTimeout = (p, ms) => new Promise((resolve, reject) => {
  const t = setTimeout(() => reject(new Error(`case-timeout:${ms}ms`)), ms);
  p.then((v) => { clearTimeout(t); resolve(v); }, (e) => { clearTimeout(t); reject(e); });
});
const NOT_RUN = (reason) => { const e = new Error(`NOT_RUN: ${reason}`); e.isNotRun = true; throw e; };

// ---------- 夹具构建（真实迁移 schema，失败原因唯一，82§27.1） ----------
const PY_BUILDER = `
import json,sqlite3,sys,os
db, spec_path = sys.argv[1], sys.argv[2]
spec = json.load(open(spec_path, encoding='utf-8'))
if os.path.exists(db): os.remove(db)
con = sqlite3.connect(db)
cur = con.cursor()
if spec.get('extraTable'): cur.execute('CREATE TABLE other(x)')
if spec.get('withOutboxTable'):
    cur.execute('''CREATE TABLE session_outbox (
 id INTEGER PRIMARY KEY AUTOINCREMENT, producer TEXT NOT NULL, event_id TEXT NOT NULL,
 session_id TEXT NOT NULL, sequence_no INTEGER NOT NULL, schema_version TEXT NOT NULL,
 event_type TEXT NOT NULL, payload_json TEXT NOT NULL, status TEXT NOT NULL,
 attempt_count INTEGER NOT NULL DEFAULT 0, next_attempt_at TEXT NOT NULL,
 locked_by TEXT, locked_at TEXT, last_error_code TEXT, last_error_summary TEXT,
 created_at TEXT NOT NULL, sent_at TEXT,
 CONSTRAINT uk_outbox_producer_event UNIQUE (producer, event_id),
 CONSTRAINT uk_outbox_session_sequence UNIQUE (producer, session_id, sequence_no))''')
    for e in spec.get('events', []):
        cur.execute('INSERT INTO session_outbox (producer,event_id,session_id,sequence_no,schema_version,event_type,payload_json,status,attempt_count,next_attempt_at,created_at,sent_at,last_error_code,last_error_summary) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
          (e.get('producer','mobile-ai-bank-agent'), e['eventId'], e['sessionId'], e.get('sequence',1),
           e.get('schemaVersion','1.0'), e.get('eventType','TURN_COMPLETED'), e.get('payload','{}'),
           e['status'], e.get('attempts',1), '2026-10-28T00:00:00Z', '2026-10-28T00:00:00Z',
           ('2026-10-28T00:00:01Z' if e['status']=='SENT' else None), e.get('errCode'), e.get('errSummary')))
con.commit(); con.close()
print('OK')`;
const buildDb = (name, spec) => {
  const db = path.join(fixDir, name);
  const specPath = db + '.spec.json';
  fs.writeFileSync(specPath, JSON.stringify(spec), 'utf8');
  const r = spawnSync('python', ['-c', PY_BUILDER, db, specPath], { encoding: 'utf8' });
  if (r.status !== 0 || !r.stdout.includes('OK')) {
    throw new Error(`fixture ${name} build failed: ${(r.stderr || r.stdout || '').slice(0, 200)}`);
  }
  return db;
};
const write = (name, text, enc) => {
  const f = path.join(fixDir, name);
  fs.writeFileSync(f, text, enc ? { encoding: enc } : undefined);
  return f;
};
const ev = (eventId, sessionId, status, sequence = 1, extra = {}) =>
  ({ eventId, sessionId, status, sequence, ...extra });
const plan2 = (runId) => ({
  runId, producer: 'mobile-ai-bank-agent',
  requests: [
    { sessionId: `${runId}-s1`, message: 'm1', expect: { terminal: 'COMPLETED' } },
    { sessionId: `${runId}-s2`, message: 'm2', expect: { terminal: 'COMPLETED' } },
  ],
});

// ---------- R727-01：格式正向 ----------
caseRun('01a 单对象 JSON 正常计数', () => {
  const f = write('single.json', JSON.stringify({ resourceSpans: [{ scopeSpans: [{ spans: [{ traceId: 'a'.repeat(32), spanId: 'b'.repeat(16) }, { traceId: 'a'.repeat(32), spanId: 'c'.repeat(16) }] }] }] }));
  const r = parseOtlpFile(f);
  if (r.ok !== true) throw new Error(JSON.stringify(r.errors));
  if (r.format !== 'single-json') throw new Error('format=' + r.format);
  if (r.recordCounts.spans !== 2) throw new Error('spans=' + r.recordCounts.spans);
});
caseRun('01b NDJSON 多批计数与身份多重集', () => {
  const b1 = JSON.stringify({ resourceSpans: [{ scopeSpans: [{ spans: [{ traceId: 'a'.repeat(32), spanId: 'b'.repeat(16) }] }] }] });
  const b2 = JSON.stringify({ resourceSpans: [{ scopeSpans: [{ spans: [{ traceId: 'a'.repeat(32), spanId: 'b'.repeat(16) }, { traceId: 'd'.repeat(32), spanId: 'e'.repeat(16) }] }] }] });
  const r = parseOtlpFile(write('multi.ndjson', b1 + '\n' + b2 + '\n'));
  if (r.ok !== true) throw new Error(JSON.stringify(r.errors));
  if (r.format !== 'ndjson' || r.recordCounts.spans !== 3 || r.batches !== 2 || r.nonemptyBatches !== 2) {
    throw new Error(JSON.stringify({ c: r.recordCounts, b: r.batches }));
  }
  if (r.spanIdentities.get(`${'a'.repeat(32)}|${'b'.repeat(16)}`) !== 2) throw new Error('同身份必须计 2（多重集）');
});
caseRun('01c snake_case 双向支持', () => {
  const f = write('snake.ndjson', JSON.stringify({ resource_logs: [{ scope_logs: [{ log_records: [{ trace_id: 'a'.repeat(32), span_id: 'b'.repeat(16), time_unix_nano: '42', body: { stringValue: 'x' } }] }] }] }) + '\n');
  const r = parseOtlpFile(f);
  if (r.ok !== true) throw new Error(JSON.stringify(r.errors));
  if (r.recordCounts.logs !== 1 || r.logIdentities.size !== 1) throw new Error(JSON.stringify(r.recordCounts));
});
caseRun('01d 末行无换行仍可解析', () => {
  const f = write('nonewline.ndjson', JSON.stringify({ resourceSpans: [{ scopeSpans: [{ spans: [{ traceId: 'a'.repeat(32), spanId: 'b'.repeat(16) }] }] }] }));
  const r = parseOtlpFile(f);
  if (r.ok !== true || r.recordCounts.spans !== 1) throw new Error(JSON.stringify(r.errors));
});

// ---------- R727-02：解析错误失败关闭（+ 审核 A3 坏结构负例） ----------
caseRun('02a 缺文件明确失败（不回 0）', () => {
  const r = parseOtlpFile(path.join(fixDir, 'no-such-file.json'));
  if (r.ok !== false || r.errors[0].type !== 'missing-file') throw new Error(JSON.stringify(r.errors));
});
caseRun('02b 空文件明确失败', () => {
  const r = parseOtlpFile(write('empty.json', ''));
  if (r.ok !== false || r.errors[0].type !== 'empty-file') throw new Error(JSON.stringify(r.errors));
});
caseRun('02h 纯空白文件 = empty-file（不等同合法空批次，审核 A3）', () => {
  const r = parseOtlpFile(write('blank.json', '   \n\t \n'));
  if (r.ok !== false || r.errors[0].type !== 'empty-file') throw new Error(JSON.stringify(r.errors));
});
caseRun('02c 坏 UTF-8 明确失败', () => {
  const r = parseOtlpFile(write('bad.bin', Buffer.from([0x7b, 0x7d, 0xff, 0xfe])));
  if (r.ok !== false || r.errors[0].type !== 'bad-utf8') throw new Error(JSON.stringify(r.errors));
});
caseRun('02d 第二行截断明确失败并带行号', () => {
  const good = JSON.stringify({ resourceSpans: [{ scopeSpans: [{ spans: [{ traceId: 'a'.repeat(32), spanId: 'b'.repeat(16) }] }] }] });
  const r = parseOtlpFile(write('trunc.ndjson', good + '\n' + '{"resourceSpans":[{"scopeSpans":[{"spans":[{"traceId":"' + 'd'.repeat(32) + '"'));
  if (r.ok !== false || r.errors[0].type !== 'bad-json' || r.errors[0].line !== 2) throw new Error(JSON.stringify(r.errors));
  if (r.recordCounts.spans !== 1) throw new Error('第一行仍计数，但整体 ok=false');
});
caseRun('02e scalar/array/错误层级明确失败', () => {
  for (const [text, why] of [['42\n', 'scalar'], ['[1,2]\n', 'array'], [JSON.stringify({ foo: 1 }) + '\n', 'no-resource-layer']]) {
    const r = parseOtlpFile(write(`e-${why}.ndjson`, text));
    if (r.ok !== false || r.errors[0].type !== 'structure-error') throw new Error(`${why}: ${JSON.stringify(r.errors)}`);
  }
});
caseRun('02f 合法空批次可解析但不冒充流量', () => {
  const r = parseOtlpFile(write('emptybatch.ndjson', JSON.stringify({ resourceSpans: [{ scopeSpans: [{ spans: [] }] }] }) + '\n'));
  if (r.ok !== true || r.recordCounts.spans !== 0 || r.nonemptyBatches !== 0) throw new Error(JSON.stringify(r.recordCounts));
});
caseRun('02g span 缺 ID 结构失败', () => {
  const r = parseOtlpFile(write('nospanid.ndjson', JSON.stringify({ resourceSpans: [{ scopeSpans: [{ spans: [{ name: 'x' }] }] }] }) + '\n'));
  if (r.ok !== false || r.errors[0].type !== 'structure-error') throw new Error(JSON.stringify(r.errors));
});
caseRun('02i resourceSpans 含 null = 结构错误（不得静默 0，审核 A3）', () => {
  const r = parseOtlpFile(write('nullres.ndjson', JSON.stringify({ resourceSpans: [null] }) + '\n'));
  if (r.ok !== false || !r.errors.some((e) => e.detail?.includes('null/non-object'))) throw new Error(JSON.stringify(r.errors));
  if (r.recordCounts.spans !== 0) throw new Error('null 资源不得计数');
});
caseRun('02j scopeSpans 为对象 = 结构错误（不得抛 TypeError，审核 A3）', () => {
  const r = parseOtlpFile(write('objscope.ndjson', JSON.stringify({ resourceSpans: [{ scopeSpans: { spans: [] } }] }) + '\n'));
  if (r.ok !== false || !r.errors.some((e) => e.detail?.includes('scopeSpans not array'))) throw new Error(JSON.stringify(r.errors));
});
caseRun('02k 空 traceId/spanId 必须拒绝（正向身份不可归因，审核 A3）', () => {
  const r = parseOtlpFile(write('emptyid.ndjson', JSON.stringify({ resourceSpans: [{ scopeSpans: [{ spans: [{ traceId: '', spanId: '' }] }] }] }) + '\n'));
  if (r.ok !== false || !r.errors.some((e) => e.detail?.includes('identity invalid'))) throw new Error(JSON.stringify(r.errors));
});
caseRun('02l 全零 traceId 必须拒绝', () => {
  const r = parseOtlpFile(write('zeroid.ndjson', JSON.stringify({ resourceSpans: [{ scopeSpans: [{ spans: [{ traceId: '0'.repeat(32), spanId: 'f'.repeat(16) }] }] }] }) + '\n'));
  if (r.ok !== false || !r.errors.some((e) => e.detail?.includes('identity invalid'))) throw new Error(JSON.stringify(r.errors));
});
caseRun('02m logRecords null/空对象不计有效日志（审核 A3）', () => {
  const f = write('badlog.ndjson', JSON.stringify({ resourceLogs: [{ scopeLogs: [{ logRecords: [null, {}, { timeUnixNano: '42', body: { stringValue: 'ok' } }] }] }] }) + '\n');
  const r = parseOtlpFile(f);
  if (r.ok !== false) throw new Error('坏记录必须整体 ok=false');
  if (r.recordCounts.logs !== 1) throw new Error('只有 1 条有效日志，got=' + r.recordCounts.logs);
});
caseRun('02n 同 body/time 不同 resource = 两个身份（不得混同系统，审核 A3）', () => {
  const mk = (svc) => JSON.stringify({ resourceLogs: [{ resource: { attributes: [{ key: 'service.name', value: { stringValue: svc } }] }, scopeLogs: [{ logRecords: [{ timeUnixNano: '42', body: { stringValue: 'same' } }] }] }] }) + '\n';
  const r = parseOtlpFile(write('twores.ndjson', mk('svc-a') + mk('svc-b')));
  if (r.ok !== true) throw new Error(JSON.stringify(r.errors));
  if (r.recordCounts.logs !== 2 || r.logIdentities.size !== 2) throw new Error(`logs=${r.recordCounts.logs} identities=${r.logIdentities.size}`);
});
caseRun('02o 07点真实证据回放：proc 91 / entry 92 / logs 301（required=false）', () => {
  const D = path.join(ROOT, 'tmp', 'test', 'ai-insight-closure', 'r2v2-20261026230353');
  const files = ['otel-proc-traces.json', 'otel-entry-traces.json', 'otel-proc-logs.json'].map((f) => path.join(D, f));
  if (!fs.existsSync(files[0])) NOT_RUN('07点证据目录不存在');
  const counts = files.map((f) => parseOtlpFile(f));
  if (counts.some((r) => !r.ok)) throw new Error('07点回放必须 ok: ' + JSON.stringify(counts.map((c) => c.errors)));
  const expect = [91, 92, 301];
  const got = [counts[0].recordCounts.spans, counts[1].recordCounts.spans, counts[2].recordCounts.logs];
  if (JSON.stringify(got) !== JSON.stringify(expect)) throw new Error(`expect ${expect} got ${got}`);
}, { required: false });

// ---------- R727-03/04：业务 gate ----------
const resp = (status, extra = {}) => ({ http: 200, answer: JSON.stringify({ status, ...extra }) });
const planOk = () => ({ requests: [
  { sessionId: 's1', message: 'm1', expect: { terminal: 'COMPLETED' } },
  { sessionId: 's2', message: 'm2', expect: { terminal: 'COMPLETED' } },
] });
caseRun('03a 双 COMPLETED 通过', () => {
  const rs = [
    { sessionId: 's1', ...resp('COMPLETED', { content: 'ok' }) },
    { sessionId: 's2', ...resp('COMPLETED', { content: 'ok' }) },
  ];
  if (evaluateTrafficPlan(planOk(), rs).ok !== true) throw new Error('应绿');
});
caseRun('03b FAILED 不能因"没有INTERRUPTED"通过', () => {
  const r = evaluateTrafficPlan({ requests: [planOk().requests[0]] }, [{ sessionId: 's1', ...resp('FAILED', { content: 'x' }) }]);
  if (r.ok !== false || r.failures[0].type !== 'terminal-mismatch') throw new Error(JSON.stringify(r.failures));
});
caseRun('03c null/缺失状态非 PASS', () => {
  const p = { requests: [planOk().requests[0]] };
  const r1 = evaluateTrafficPlan(p, [{ sessionId: 's1', ...resp(null, { content: 'x' }) }]);
  const r2 = evaluateTrafficPlan(p, [{ sessionId: 's1', http: 200, answer: JSON.stringify({ content: 'x' }) }]);
  if (r1.ok !== false || r1.failures[0].type !== 'status-missing-or-null') throw new Error(JSON.stringify(r1.failures));
  if (r2.ok !== false) throw new Error('缺状态必须红');
});
caseRun('03d 坏 JSON / HTTP500 / 计数不足非 PASS', () => {
  const p = { requests: [planOk().requests[0]] };
  if (evaluateTrafficPlan(p, [{ sessionId: 's1', http: 200, answer: 'not-json' }]).failures[0].type !== 'bad-json') throw new Error('bad-json');
  if (evaluateTrafficPlan(p, [{ sessionId: 's1', http: 500, answer: resp('COMPLETED', { content: 'x' }).answer }]).failures[0].type !== 'http-not-200') throw new Error('http');
  if (evaluateTrafficPlan(planOk(), [{ sessionId: 's1', ...resp('COMPLETED', { content: 'x' }) }]).ok !== false) throw new Error('1/2 不通过');
});
caseRun('03e COMPLETED 无 content 非 PASS', () => {
  const r = evaluateTrafficPlan({ requests: [planOk().requests[0]] }, [{ sessionId: 's1', ...resp('COMPLETED') }]);
  if (r.ok !== false || r.failures[0].type !== 'content-missing') throw new Error(JSON.stringify(r.failures));
});
caseRun('03f 计划重复 sessionId 非 PASS（审核 A4 计划合同）', () => {
  const p = { requests: [
    { sessionId: 's1', message: 'm1', expect: { terminal: 'COMPLETED' } },
    { sessionId: 's1', message: 'm2', expect: { terminal: 'COMPLETED' } },
  ] };
  const rs = [
    { sessionId: 's1', ...resp('COMPLETED', { content: 'ok' }) },
    { sessionId: 's1', ...resp('COMPLETED', { content: 'ok' }) },
  ];
  const r = evaluateTrafficPlan(p, rs);
  if (r.ok !== false || !r.failures.some((f) => f.type === 'duplicate-session-id')) throw new Error(JSON.stringify(r.failures));
});
caseRun('03g 计划空 message / 未知 expect 非 PASS', () => {
  const r1 = evaluateTrafficPlan({ requests: [{ sessionId: 's1', message: '  ', expect: { terminal: 'COMPLETED' } }] }, []);
  if (!r1.failures.some((f) => f.type === 'empty-message')) throw new Error(JSON.stringify(r1.failures));
  const r2 = evaluateTrafficPlan({ requests: [{ sessionId: 's1', message: 'm', expect: { terminal: 'WHATEVER' } }] }, []);
  if (!r2.failures.some((f) => f.type === 'unknown-expect')) throw new Error(JSON.stringify(r2.failures));
});
caseRun('04a 真实追问等待态合法但不签完成门', () => {
  const p = { requests: [
    { sessionId: 's1', message: '查余额', expect: { terminal: 'COMPLETED' } },
    { sessionId: 's2', message: '推荐理财', expect: { terminal: 'INTERRUPTED_WAITING', requireQuestion: true } },
  ] };
  const rs = [
    { sessionId: 's1', ...resp('COMPLETED', { content: 'ok' }) },
    { sessionId: 's2', ...resp('INTERRUPTED', { question: '请问您的投资期限大概是多久？(短期/中期/长期)' }) },
  ];
  const r = evaluateTrafficPlan(p, rs);
  if (r.ok !== true) throw new Error(JSON.stringify(r.failures));
  if (r.perRequest.every((x) => x.status === 'COMPLETED')) throw new Error('完成门不得签（有等待态）');
});
caseRun('04b 等待态缺 question 非 PASS', () => {
  const p = { requests: [{ sessionId: 's2', message: '推荐理财', expect: { terminal: 'INTERRUPTED_WAITING', requireQuestion: true } }] };
  const r = evaluateTrafficPlan(p, [{ sessionId: 's2', ...resp('INTERRUPTED') }]);
  if (r.ok !== false || r.failures[0].type !== 'question-missing') throw new Error(JSON.stringify(r.failures));
});

// ---------- R727-07：SQL 工具错误关闭（合成夹具，失败原因唯一） ----------
caseRun('07a 不存在的库明确失败', async () => {
  const r = await querySqliteViaPython(path.join(fixDir, 'no-such.db'), 'SELECT 1');
  if (r.ok !== false || r.error.type !== 'missing-db') throw new Error(JSON.stringify(r.error));
});
caseRun('07b 合法库 + 非法 SQL = sql-error（诊断可识别，不折空 rows）', async () => {
  const db = buildDb('sqlerr-ok-table.db', { withOutboxTable: true, extraTable: true, events: [] });
  const r = await querySqliteViaPython(db, 'SELECT * FROM no_such_table_xyz');
  if (r.ok !== false) throw new Error('非法 SQL 必须 fail: ' + JSON.stringify(r));
  if (r.error.type !== 'sql-error') throw new Error('error.type=' + r.error.type);
  if (!String(r.error.detail).includes('no such table')) throw new Error('诊断不含 no such table: ' + r.error.detail);
});
caseRun('07c 坏字节库 = sql-error file is not a database（唯一原因）', async () => {
  const f = write('badbytes.db', 'this is definitely not a sqlite database file, just plain text bytes.');
  const r = await querySqliteViaPython(f, 'SELECT 1');
  if (r.ok !== false) throw new Error('坏字节库必须 fail: ' + JSON.stringify(r));
  if (r.error.type !== 'sql-error') throw new Error('error.type=' + r.error.type);
  if (!/not a database/i.test(String(r.error.detail))) throw new Error('诊断不符: ' + r.error.detail);
});
caseRun('07d 零字节库 = SQLite 合法空库，SELECT 1 成功（正控，审核 A0）', async () => {
  const f = write('zerobyte.db', '');
  const r = await querySqliteViaPython(f, 'SELECT 1');
  if (r.ok !== true) throw new Error('零字节库是合法空库，SELECT 1 应成功: ' + JSON.stringify(r.error ?? r));
  if (JSON.stringify(r.rows) !== '[[1]]') throw new Error('rows=' + JSON.stringify(r.rows));
});
caseRun('07e 故障注入：spawn-error / timeout / nonzero-exit / unparsable-stdout（fake adapter，1029 补齐不再 optional）', async () => {
  const { EventEmitter } = await import('node:events');
  const mkChild = () => {
    const c = new EventEmitter();
    c.stdout = new EventEmitter();
    c.stderr = new EventEmitter();
    c.kill = () => { if (c.onKill) c.onKill(); return true; };
    return c;
  };
  const fakeDb = write('fake-for-07e.db', 'x');  // 存在即可（fake adapter 不真读）
  // 1) spawn-error
  {
    const child = mkChild();
    setTimeout(() => child.emit('error', new Error('EACCES-fake')), 5);
    const r = await querySqliteViaPython(fakeDb, 'SELECT 1', 5000, { spawnImpl: () => child });
    if (r.ok !== false || r.error?.type !== 'spawn-error') throw new Error(JSON.stringify(r.error ?? r));
  }
  // 2) timeout：永不退出，timer 触发 kill 后 fake 才 exit
  {
    const child = mkChild();
    child.onKill = () => child.emit('exit', 1, null);
    const r = await querySqliteViaPython(fakeDb, 'SELECT 1', 60, { spawnImpl: () => child });
    if (r.ok !== false || r.error?.type !== 'timeout') throw new Error(JSON.stringify(r.error ?? r));
  }
  // 3) nonzero-exit
  {
    const child = mkChild();
    child.stderr.on('data', (d) => {});
    setTimeout(() => { child.stderr.emit('data', 'boom'); child.emit('exit', 2, null); }, 5);
    const r = await querySqliteViaPython(fakeDb, 'SELECT 1', 5000, { spawnImpl: () => child });
    if (r.ok !== false || r.error?.type !== 'nonzero-exit' || r.exit !== 2) throw new Error(JSON.stringify(r.error ?? r));
  }
  // 4) unparsable-stdout（exit 0 但输出非 JSON）
  {
    const child = mkChild();
    setTimeout(() => { child.stdout.emit('data', 'not-json-garbage'); child.emit('exit', 0, null); }, 5);
    const r = await querySqliteViaPython(fakeDb, 'SELECT 1', 5000, { spawnImpl: () => child });
    if (r.ok !== false || r.error?.type !== 'unparsable-stdout') throw new Error(JSON.stringify(r.error ?? r));
  }
  // 5) 真实超时注入：真库 + timeoutMs=1
  const f = write('slow07e.db', '');
  const r5 = await querySqliteViaPython(f, 'SELECT 1', 1);
  if (r5.ok !== false || r5.error?.type !== 'timeout') throw new Error('真实超时应命中 timeout: ' + JSON.stringify(r5.error ?? r5));
}, { required: true });

// ---------- R727-06：源 Outbox 精确集合对账（合成夹具，审核 A2 全部负例） ----------
caseRun('06a 双 SENT 精确匹配 → ok（正控）', async () => {
  const rid = 'run06a';
  const db = buildDb('ok2sent.db', { withOutboxTable: true, events: [
    ev('e-a1', `${rid}-s1`, 'SENT'), ev('e-a2', `${rid}-s2`, 'SENT'),
  ] });
  const r = await reconcileSessionOutbox(db, plan2(rid));
  if (r.ok !== true) throw new Error(JSON.stringify(r.failures));
  if (r.sentEvents.length !== 2) throw new Error('sentEvents=' + r.sentEvents.length);
});
caseRun('06b 有效库但无 session_outbox 表 = table-missing（真夹具，审核 A0/06b）', async () => {
  const db = buildDb('notable-valid.db', { withOutboxTable: false, extraTable: true, events: [] });
  const r = await reconcileSessionOutbox(db, plan2('run06b'));
  if (r.ok !== false) throw new Error('无表必须红');
  if (!r.failures.some((f) => f.type === 'table-missing')) throw new Error(JSON.stringify(r.failures));
  if (r.failures.some((f) => f.type === 'query-failed')) throw new Error('失败原因必须唯一=table-missing');
});
caseRun('06c 双 SENT + 同 run 额外 DEAD(seq2) = extra-event 非 PASS（审核 A2 核心）', async () => {
  const rid = 'run06c';
  const db = buildDb('extra-dead.db', { withOutboxTable: true, events: [
    ev('e-c1', `${rid}-s1`, 'SENT'), ev('e-c2', `${rid}-s2`, 'SENT'),
    ev('e-c3', `${rid}-s2`, 'DEAD', 2, { errCode: '401' }),
  ] });
  const r = await reconcileSessionOutbox(db, plan2(rid));
  if (r.ok !== false) throw new Error('额外 DEAD 必须红: ' + JSON.stringify(r.failures));
  if (!r.failures.some((f) => f.type === 'extra-event' && f.status === 'DEAD')) throw new Error(JSON.stringify(r.failures));
});
caseRun('06d 空计划 + 有效空表 = empty-plan 非 PASS（审核 A2）', async () => {
  const db = buildDb('empty-table.db', { withOutboxTable: true, events: [] });
  const r = await reconcileSessionOutbox(db, { runId: 'run06d', requests: [] });
  if (r.ok !== false) throw new Error('空计划不许绿');
  if (!r.failures.some((f) => f.type === 'empty-plan')) throw new Error(JSON.stringify(r.failures));
});
caseRun('06e 期望 2 事件但表 0 行 = expected-nonempty-but-zero', async () => {
  const db = buildDb('zero-rows.db', { withOutboxTable: true, events: [] });
  const r = await reconcileSessionOutbox(db, plan2('run06e'));
  if (r.ok !== false || !r.failures.some((f) => f.type === 'expected-nonempty-but-zero')) throw new Error(JSON.stringify(r.failures));
});
caseRun('06f 重复 eventId（跨 producer）= duplicate-event-id 非 PASS', async () => {
  const rid = 'run06f';
  const db = buildDb('dupid.db', { withOutboxTable: true, events: [
    ev('e-f1', `${rid}-s1`, 'SENT'), ev('e-f1', `${rid}-s2`, 'SENT', 1, { producer: 'other-producer' }),
  ] });
  const r = await reconcileSessionOutbox(db, plan2(rid));
  if (r.ok !== false) throw new Error('重复 eventId 必须红');
  if (!r.failures.some((f) => f.type === 'duplicate-event-id')) throw new Error(JSON.stringify(r.failures));
});
caseRun('06g 多轮 sequence 1..2：全 SENT 绿；seq2 DEAD 红（不固定 seq1）', async () => {
  const rid = 'run06g';
  const plan = { runId: rid, producer: 'mobile-ai-bank-agent', requests: [
    { sessionId: `${rid}-s1`, message: 'm1', expect: { terminal: 'COMPLETED' }, turns: 2 },
  ] };
  const dbOk = buildDb('multi-ok.db', { withOutboxTable: true, events: [
    ev('e-g1', `${rid}-s1`, 'SENT', 1), ev('e-g2', `${rid}-s1`, 'SENT', 2),
  ] });
  const r1 = await reconcileSessionOutbox(dbOk, plan);
  if (r1.ok !== true) throw new Error('多轮全 SENT 应绿: ' + JSON.stringify(r1.failures));
  const dbBad = buildDb('multi-dead.db', { withOutboxTable: true, events: [
    ev('e-g1', `${rid}-s1`, 'SENT', 1), ev('e-g2', `${rid}-s1`, 'DEAD', 2, { errCode: 'X' }),
  ] });
  const r2 = await reconcileSessionOutbox(dbBad, plan);
  if (r2.ok !== false || !r2.failures.some((f) => f.type === 'event-not-sent' && f.status === 'DEAD')) {
    throw new Error(JSON.stringify(r2.failures));
  }
});
caseRun('06h 07点真实库回放：2 事件全 DEAD → 非 PASS（required=false）', async () => {
  const DB07 = path.join(ROOT, 'tmp', 'test', 'ai-insight-closure', 'r2v2-20261026230353', 'bank-data', 'memory.db');
  if (!fs.existsSync(DB07)) NOT_RUN('07点库不存在（历史受控回放，非必需控制）');
  const r = await reconcileSessionOutbox(DB07, plan2('r2v2-20261026230353'));
  if (r.ok !== false) throw new Error('07点全 DEAD 必须红');
  if (!r.failures.some((f) => f.type === 'event-not-sent' && f.status === 'DEAD')) throw new Error(JSON.stringify(r.failures));
}, { required: false });

// ---------- R2V2-12P：H2 表解析 + 平台逐事件对账（审核 A2/A3） ----------
const H2_SAMPLE = [
  '(Update count: 0, 50 ms)',
  'event_id | session_id | sequence_no',
  'aaa | runX-s1 | 1',
  'bbb | runX-s2 | 1',
  '(2 rows, 12 ms)',
];
caseRun('12a H2 表解析：表头/脚注不计行，结构化 2 行', () => {
  const t = parseH2Table({ ok: true, lines: H2_SAMPLE }, ['event_id', 'session_id', 'sequence_no']);
  if (t.ok !== true) throw new Error(JSON.stringify(t.error));
  if (t.rows.length !== 2) throw new Error('rows=' + t.rows.length);
  if (t.rows[0].event_id !== 'aaa' || Number(t.rows[1].sequence_no) !== 1) throw new Error(JSON.stringify(t.rows));
});
caseRun('12b 表头 + 1 条错误事件 = 1 行（不得冒充期望 2，审核 A2）', () => {
  const t = parseH2Table({ ok: true, lines: [H2_SAMPLE[1], 'zzz | runX-s1 | 1', '(1 rows, 1 ms)'] }, ['event_id', 'session_id', 'sequence_no']);
  if (t.ok !== true || t.rows.length !== 1) throw new Error(JSON.stringify(t));
});
caseRun('12c 表头 schema 不符 = schema-error', () => {
  const t = parseH2Table({ ok: true, lines: ['a | b', 'x | y'] }, ['event_id', 'session_id', 'sequence_no']);
  if (t.ok !== false || t.error.type !== 'schema-error') throw new Error(JSON.stringify(t));
});
caseRun('12c-1 单列输出（H2 无竖线）：COUNT(*) 正常解析（1028 实测格式）', () => {
  const t = parseH2Table({ ok: true, lines: ['COUNT(*)', '135', '(1 row, 37 ms)'] }, ['COUNT(*)']);
  if (t.ok !== true) throw new Error(JSON.stringify(t.error));
  if (t.rows.length !== 1 || t.rows[0]['count(*)'] !== '135') throw new Error(JSON.stringify(t.rows));
});
caseRun('12c-2 单列多行：3 个值全保留、脚注剔除', () => {
  const t = parseH2Table({ ok: true, lines: ['SESSION_ID', 's1', 's2', 's3', '(3 rows, 9 ms)'] }, ['session_id']);
  if (t.ok !== true) throw new Error(JSON.stringify(t.error));
  if (t.rows.length !== 3 || t.rows[2].session_id !== 's3') throw new Error(JSON.stringify(t.rows));
});
caseRun('12c-3 单列表头不符 = schema-error（fail closed）', () => {
  const t = parseH2Table({ ok: true, lines: ['COUNT(1)', '5', '(1 row, 1 ms)'] }, ['COUNT(*)']);
  if (t.ok !== false || t.error.type !== 'schema-error') throw new Error(JSON.stringify(t));
});
caseRun('12c-4 空输出（仅脚注）= schema-error', () => {
  const t = parseH2Table({ ok: true, lines: ['(0 rows, 4 ms)'] }, ['COUNT(*)']);
  if (t.ok !== false || t.error.type !== 'schema-error') throw new Error(JSON.stringify(t));
});
caseRun('12d 平台逐事件对账：与源 SENT 集精确合取 → ok', () => {
  const sent = [
    { eventId: 'aaa', sessionId: 'runX-s1', sequence: 1 },
    { eventId: 'bbb', sessionId: 'runX-s2', sequence: 1 },
  ];
  const t = parseH2Table({ ok: true, lines: H2_SAMPLE }, ['event_id', 'session_id', 'sequence_no']);
  const r = reconcilePlatformSessionEvents(t, sent);
  if (r.ok !== true) throw new Error(JSON.stringify(r.failures));
});
caseRun('12e 平台缺一条 = platform-missing 非 PASS', () => {
  const sent = [
    { eventId: 'aaa', sessionId: 'runX-s1', sequence: 1 },
    { eventId: 'bbb', sessionId: 'runX-s2', sequence: 1 },
    { eventId: 'ccc', sessionId: 'runX-s2', sequence: 2 },
  ];
  const t = parseH2Table({ ok: true, lines: H2_SAMPLE }, ['event_id', 'session_id', 'sequence_no']);
  const r = reconcilePlatformSessionEvents(t, sent);
  if (r.ok !== false || !r.failures.some((f) => f.type === 'platform-missing')) throw new Error(JSON.stringify(r.failures));
});
caseRun('12f 平台多一条 = extra-event 非 PASS（一行错误事件冒充不过）', () => {
  const sent = [{ eventId: 'aaa', sessionId: 'runX-s1', sequence: 1 }];
  const t = parseH2Table({ ok: true, lines: [H2_SAMPLE[1], 'aaa | runX-s1 | 1', 'zzz | runX-s1 | 9'] }, ['event_id', 'session_id', 'sequence_no']);
  const r = reconcilePlatformSessionEvents(t, sent);
  if (r.ok !== false || !r.failures.some((f) => f.type === 'extra-event')) throw new Error(JSON.stringify(r.failures));
});
caseRun('12g 期望非空但平台 0 行 = expected-nonempty-but-zero', () => {
  const sent = [{ eventId: 'aaa', sessionId: 'runX-s1', sequence: 1 }];
  const t = parseH2Table({ ok: true, lines: [H2_SAMPLE[1], '(0 rows, 1 ms)'] }, ['event_id', 'session_id', 'sequence_no']);
  const r = reconcilePlatformSessionEvents(t, sent);
  if (r.ok !== false || !r.failures.some((f) => f.type === 'expected-nonempty-but-zero')) throw new Error(JSON.stringify(r.failures));
});
caseRun('12h 平台重复 eventId = duplicate-event-id 非 PASS', () => {
  const sent = [{ eventId: 'aaa', sessionId: 'runX-s1', sequence: 1 }];
  const t = parseH2Table({ ok: true, lines: [H2_SAMPLE[1], 'aaa | runX-s1 | 1', 'aaa | runX-s2 | 1'] }, ['event_id', 'session_id', 'sequence_no']);
  const r = reconcilePlatformSessionEvents(t, sent);
  if (r.ok !== false || !r.failures.some((f) => f.type === 'duplicate-event-id')) throw new Error(JSON.stringify(r.failures));
});


// ============================================================================
// C 阶段合同自测（2026-10-28）：diffMultiset / 6M 判定 / 身份层对账 / 末批次
// ============================================================================

const mkParse = (spanPairs, svcMap = {}, namesMap = {}) => ({
  ok: true, recordCounts: { spans: spanPairs.reduce((a, [, n]) => a + n, 0), logs: 0 },
  spanIdentities: new Map(spanPairs), spanServices: new Map(Object.entries(svcMap)),
  spanNames: new Map(Object.entries(namesMap)),
  logIdentities: new Map(), logRecords: [], errors: [],
});
// 1029 毫秒身份（log-identity-v2-ms）夹具扩展：key = `sev|msg|nano|trc`（nano/trc 可省略）。
// 时间夹具统一走 msOf/nanoOf/tsStr 三件套，保证 file 侧纳秒与 H2 侧本地时间字符串同源。
const TZ_OFF = -28800000; // UTC+8（侦查 §2 合同参数，与 lib 默认一致）
const msOf = (utcMs) => utcMs;
const nanoOf = (utcMs) => String(BigInt(utcMs) * 1000000n);
const tsStr = (utcMs, withFrac = true) => {
  const d = new Date(utcMs - TZ_OFF);
  const iso = d.toISOString().replace("T", " ").replace("Z", "");
  return withFrac ? iso : iso.slice(0, 19);
};
const T0 = Date.UTC(2026, 9, 28, 8, 0, 0); // 本地 2026-10-28 16:00:00 (UTC+8)
const mkLogParse = (pairs) => ({
  ok: true, recordCounts: { spans: 0, logs: pairs.reduce((a, [, n]) => a + n, 0) },
  spanIdentities: new Map(), spanServices: new Map(), logIdentities: new Map(),
  logRecords: pairs.flatMap(([k, n]) => {
    const parts = k.split("|");
    const [sev, msg, nano = nanoOf(T0), trc = ""] = parts;
    return Array.from({ length: n }, () => ({ sev, msg, time: nano, trc, svc: "mobile-ai-bank-agent" }));
  }),
  errors: [],
});

caseRun("C1 diffMultiset 基础：交集/A多/B多/相等", () => {
  const a = new Map([["x", 2], ["y", 1]]);
  const b = new Map([["x", 1], ["z", 1]]);
  const d = lib.diffMultiset(a, b);
  if (d.equal !== false) throw new Error("should not equal");
  // A 比 B 多：x 差 1、y 缺于 B ⇒ onlyA=[x1,y1]；B 比 A 多：z ⇒ onlyB=[z1]
  if (JSON.stringify(d.onlyA) !== JSON.stringify([["x", 1], ["y", 1]]) || JSON.stringify(d.onlyB) !== JSON.stringify([["z", 1]])) throw new Error(JSON.stringify(d));
  if (!lib.diffMultiset(new Map(), new Map()).equal) throw new Error("empty should equal");
});

caseRun("C2 6M 判定：追问至 COMPLETED 绿", () => {
  const j = lib.judgeMultiTurnCompletion([
    { http: 200, dto: { status: "INTERRUPTED", question: "期限?" } },
    { http: 200, dto: { status: "COMPLETED", content: "推荐..." } },
  ], 3);
  if (!j.ok || j.finalStatus !== "COMPLETED" || j.rounds !== 2) throw new Error(JSON.stringify(j));
});

caseRun("C3 6M 判定：FAILED 未知终态红", () => {
  const j = lib.judgeMultiTurnCompletion([{ http: 200, dto: { status: "FAILED" } }], 3);
  if (j.ok !== false || !j.failures.some((f) => f.type === "unknown-terminal")) throw new Error(JSON.stringify(j));
});

caseRun("C4 6M 判定：COMPLETED 缺 content 红", () => {
  const j = lib.judgeMultiTurnCompletion([{ http: 200, dto: { status: "COMPLETED" } }], 3);
  if (j.ok !== false || !j.failures.some((f) => f.type === "content-missing")) throw new Error(JSON.stringify(j));
});

caseRun("C5 6M 判定：空轮次/超界/坏DTO 红", () => {
  if (lib.judgeMultiTurnCompletion([], 3).ok !== false) throw new Error("empty should fail");
  if (!lib.judgeMultiTurnCompletion([{ http: 200, dto: { status: "INTERRUPTED", question: "q" } }, { http: 200, dto: { status: "INTERRUPTED", question: "q" } }], 1)
    .failures.some((f) => f.type === "rounds-exceeded")) throw new Error("rounds-exceeded missing");
  if (!lib.judgeMultiTurnCompletion([{ http: 200, dto: null }], 3).failures.some((f) => f.type === "bad-dto")) throw new Error("bad-dto missing");
});

caseRun("C6 10I span：proc≡H2 且 entry 差值=允许清单内单一后端服务 绿（1029 复核：须预登记清单）", () => {
  const id1 = "1".repeat(32) + "|" + "2".repeat(16);
  const idBackend = "3".repeat(32) + "|" + "4".repeat(16);
  const proc2 = mkParse([[id1, 2]]);
  const entry2 = mkParse([[id1, 2], [idBackend, 1]], { [idBackend]: "observability-backend" });
  const h2 = [{ trace_id: "1".repeat(32), span_id: "2".repeat(16) }, { trace_id: "1".repeat(32), span_id: "2".repeat(16) }];
  const opts = { allowedNonBankServices: ["observability-backend"], configSha: "sha-test-0001" };
  const r = lib.reconcileSpanIdentities(proc2, entry2, h2, "mobile-ai-bank-agent", opts);
  if (r.ok !== true || r.entryMinusProcCount !== 1 || r.explained.length !== 1) throw new Error(JSON.stringify(r));
  // 审核反例：同一数据不带允许清单 → 不得自动放行（allow-list-not-configured + unexplained）
  const r0 = lib.reconcileSpanIdentities(proc2, entry2, h2, "mobile-ai-bank-agent");
  if (r0.ok !== false || !r0.failures.some((f) => f.type === "allow-list-not-configured")) throw new Error(JSON.stringify(r0.failures));
});

caseRun("C6b 10I span：proc−entry 方向差值（entry 空、proc=H2 单合法 span）红（1029 复核：双向）", () => {
  const id1 = "1".repeat(32) + "|" + "2".repeat(16);
  const proc1 = mkParse([[id1, 1]]);
  const entryEmpty = mkParse([]);
  const h2 = [{ trace_id: "1".repeat(32), span_id: "2".repeat(16) }];
  const r = lib.reconcileSpanIdentities(proc1, entryEmpty, h2, "mobile-ai-bank-agent", { allowedNonBankServices: ["observability-backend"] });
  if (r.ok !== false) throw new Error(JSON.stringify(r));
  if (r.procMinusEntryCount !== 1 || !r.unexplained.some((u) => u.dir === "proc-minus-entry")) throw new Error(JSON.stringify({ unexplained: r.unexplained, failures: r.failures }));
});

caseRun("C6c 10I span：entry−proc 银行 span 命中 drop_noise（health/actuator）= 分账绿", () => {
  const id1 = "1".repeat(32) + "|" + "2".repeat(16);
  const idNoise = "b".repeat(32) + "|" + "c".repeat(16);
  const proc2 = mkParse([[id1, 2]]);
  const entry2 = mkParse([[id1, 2], [idNoise, 1]], { [idNoise]: "mobile-ai-bank-agent" }, { [idNoise]: "POST /actuator/shutdown" });
  const h2 = [{ trace_id: "1".repeat(32), span_id: "2".repeat(16) }, { trace_id: "1".repeat(32), span_id: "2".repeat(16) }];
  const r = lib.reconcileSpanIdentities(proc2, entry2, h2, "mobile-ai-bank-agent");
  if (r.ok !== true || r.explained.length !== 1 || r.explained[0].attributedTo === undefined) throw new Error(JSON.stringify(r));
});

caseRun("C7 10I span：H2 缺 span 红", () => {
  const id1 = "1".repeat(32) + "|" + "2".repeat(16);
  const id2 = "5".repeat(32) + "|" + "6".repeat(16);
  const proc = mkParse([[id1, 1], [id2, 1]]);
  const entry = mkParse([[id1, 1], [id2, 1]]);
  const h2 = [{ trace_id: "1".repeat(32), span_id: "2".repeat(16) }];
  const r = lib.reconcileSpanIdentities(proc, entry, h2, "mobile-ai-bank-agent");
  if (r.ok !== false || !r.failures.some((f) => f.type === "span-missing-in-h2")) throw new Error(JSON.stringify(r.failures));
});

caseRun("C8 10I span：entry 差值空服务/清单外服务 红（1029 复核：清单缺省即红）", () => {
  const id1 = "1".repeat(32) + "|" + "2".repeat(16);
  const idX = "7".repeat(32) + "|" + "8".repeat(16);
  const idY = "9".repeat(32) + "|" + "a".repeat(16);
  const proc = mkParse([[id1, 1]]);
  const entryBad = mkParse([[id1, 1], [idX, 1]]);
  const entryMix = mkParse([[id1, 1], [idX, 1], [idY, 1]], { [idX]: "svc-a", [idY]: "svc-b" });
  const h2 = [{ trace_id: "1".repeat(32), span_id: "2".repeat(16) }];
  // 空服务：unexplained 红
  const r1 = lib.reconcileSpanIdentities(proc, entryBad, h2, "mobile-ai-bank-agent");
  if (r1.ok !== false || !r1.failures.some((f) => f.type === "entry-diff-unexplained")) throw new Error(JSON.stringify(r1.failures));
  // 两个清单外服务：逐条 unexplained 红（不再有「单一非空即放行」）
  const r2 = lib.reconcileSpanIdentities(proc, entryMix, h2, "mobile-ai-bank-agent");
  if (r2.ok !== false || !r2.failures.some((f) => f.type === "entry-diff-unexplained")
    || r2.unexplained.length !== 2 || r2.unexplained.some((u) => u.reason === undefined)) throw new Error(JSON.stringify({ unexplained: r2.unexplained }));
});

caseRun("C9 10I 日志：毫秒四元组多重集（message 不参与，log-identity-v2-ms）绿", () => {
  const f = mkLogParse([["INFO|你好", 2], ["WARN|注意", 1]]);
  const h2 = [
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "WARN", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
  ];
  const r = lib.reconcileLogIdentities(f, h2, "mobile-ai-bank-agent");
  if (r.ok !== true) throw new Error(JSON.stringify(r.failures));
  if (r.identityContract?.version !== "log-identity-v2-ms") throw new Error("contract missing");
});

caseRun("C10 10I 日志：H2 多出银行身份红 / 总数不等红", () => {
  const f = mkLogParse([["INFO|a", 1]]);
  const h2 = [
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0 + 1) },
  ];
  const r = lib.reconcileLogIdentities(f, h2, "mobile-ai-bank-agent");
  if (r.ok !== false || !r.failures.some((x) => x.type === "log-extra-unexplained") || !r.failures.some((x) => x.type === "log-count-mismatch")) throw new Error(JSON.stringify(r.failures));
});

caseRun("C11 10I 日志：H2 多出后端自身身份=按 service 分账绿（1028 修正）", () => {
  const f = mkLogParse([["INFO|a", 1]]);
  const h2 = [
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "INFO", service_name: "observability-backend", ts: tsStr(T0 + 5) },
  ];
  const r = lib.reconcileLogIdentities(f, h2, "mobile-ai-bank-agent");
  if (r.ok !== true || r.explained.length !== 1) throw new Error(JSON.stringify({ ok: r.ok, failures: r.failures, explained: r.explained }));
});

caseRun("C15 parseCsvText：RFC4180 引号内竖线/逗号/双写引号", () => {
  const t = 'level,message,service_name\r\nINFO,"含|竖线,含逗号","含""引号"\r\nWARN,plain,x\r\n';
  const r = lib.parseCsvText(t);
  if (r.ok !== true || r.rows.length !== 2) throw new Error(JSON.stringify(r));
  if (r.rows[0].message !== "含|竖线,含逗号") throw new Error(JSON.stringify(r.rows[0]));
  if (r.rows[0].service_name !== '含"引号') throw new Error(JSON.stringify(r.rows[0]));
  if (r.rows[1].message !== "plain") throw new Error(JSON.stringify(r.rows[1]));
});

caseRun("C16 parseCsvText：引号内换行成单行 / 空文本", () => {
  const t = 'a,b\r\n"x\ny",2\r\n';
  const r = lib.parseCsvText(t);
  if (r.rows.length !== 1 || r.rows[0].a !== "x\ny" || r.rows[0].b !== "2") throw new Error(JSON.stringify(r));
  const e = lib.parseCsvText("");
  if (e.ok !== true || e.rows.length !== 0) throw new Error(JSON.stringify(e));
});

caseRun("C17 10I 日志：severity 归一 WARNING↔WARN（OTLP vs logback 拼写）绿", () => {
  const f = mkLogParse([["WARNING|elided1", 4], ["WARN|elided2", 2]]);
  const h2 = [
    { level: "WARN", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "WARN", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "WARN", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "WARN", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "WARN", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "WARN", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
  ];
  const r = lib.reconcileLogIdentities(f, h2, "mobile-ai-bank-agent");
  if (r.ok !== true) throw new Error(JSON.stringify({ ok: r.ok, failures: r.failures }));
});

// ---- 1029 毫秒身份（log-identity-v2-ms）新增用例（侦查 §2/§5 落地清单） ----

caseRun("C20 10I 日志：同级替换（同 sev 同条数换时间）毫秒身份必检出 红", () => {
  // 审核反例：同级丢一条换一条、level 分布不变——旧 severity 分布比对可漏过，
  // 毫秒身份下时间不同必然检出（侦查 §2 对照结论）。
  const f = mkLogParse([["INFO|a", 1], ["INFO|b", 1]].map(([k], i) => [`INFO|x|${nanoOf(T0 + i)}`, 1]));
  const h2 = [
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0 + 3) }, // T0+1 被替换为 T0+3
  ];
  const r = lib.reconcileLogIdentities(f, h2, "mobile-ai-bank-agent");
  if (r.ok !== false) throw new Error(JSON.stringify({ ok: r.ok }));
  if (!r.failures.some((x) => x.type === "log-missing-in-h2")) throw new Error(JSON.stringify(r.failures));
  if (!r.failures.some((x) => x.type === "log-extra-unexplained")) throw new Error(JSON.stringify(r.failures));
  if (r.failures.some((x) => x.type === "log-count-mismatch")) throw new Error("count equal, mismatch should not fire");
});

caseRun("C20b 10I 日志：file 侧 svc 分账双向负控（错 service 不得冒充/顶替 bank，复核-1029 §3）", () => {
  // 正向：file 记录 svc=other-system，H2 银行域有 1 行 → other 记录不进银行域键，
  // 银行域 fMap 空对 H2 1 行 ⇒ 红（旧实现把 file 记录当 bank 记录比时间键，可误绿）
  // 入参必须是 parse 对象（reconcileLogIdentities 读 recordCounts.logs），不得传裸数组
  const p1 = mkLogParse([["INFO|a", 1]]);
  const p1Other = { ...p1, logRecords: p1.logRecords.map((x) => ({ ...x, svc: "other-system" })) };
  const r1 = lib.reconcileLogIdentities(
    p1Other,
    [{ level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) }],
    "mobile-ai-bank-agent");
  if (r1.ok !== false) throw new Error(JSON.stringify({ ok: r1.ok }));
  if (!r1.failures.some((x) => x.type === "log-extra-unexplained")) throw new Error(JSON.stringify(r1.failures));
  if (!r1.failures.some((x) => x.type === "log-count-mismatch")) throw new Error(JSON.stringify(r1.failures));
  if (!(r1.fileOtherServices ?? []).some((x) => x.service === "other-system" && x.count === 1)) {
    throw new Error("fileOtherServices missing: " + JSON.stringify(r1.fileOtherServices));
  }
  // 反向：file 冒 bankService、H2 该行为 other-system → 银行域少 1 行 ⇒ 红
  const r2 = lib.reconcileLogIdentities(
    mkLogParse([["INFO|a", 1]]),
    [{ level: "INFO", service_name: "other-system", ts: tsStr(T0) }],
    "mobile-ai-bank-agent");
  if (r2.ok !== false) throw new Error(JSON.stringify({ ok: r2.ok }));
  if (!r2.failures.some((x) => x.type === "log-missing-in-h2")) throw new Error(JSON.stringify(r2.failures));
  // 缺 service 字段 ⇒ fail-closed（82§31.3：service 是身份字段）
  const p3 = mkLogParse([["INFO|a", 1]]);
  const p3NoSvc = { ...p3, logRecords: p3.logRecords.map((x) => ({ ...x, svc: null })) };
  const r3 = lib.reconcileLogIdentities(
    p3NoSvc,
    [{ level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) }],
    "mobile-ai-bank-agent");
  if (r3.ok !== false) throw new Error(JSON.stringify({ ok: r3.ok }));
  if (!r3.failures.some((x) => x.type === "log-file-record-missing-service")) throw new Error(JSON.stringify(r3.failures));
});

caseRun("C21 10I 日志：H2 .000 毫秒省略格式（无小数=000）解析绿（侦查 §1 坑）", () => {
  // 与 tsStr 同源：tsStr(5000)=本地 '2026-10-28 16:00:05.000'（T0=UTC 08:00:00 基准）
  if (lib.h2TsToMillis(tsStr(5000, false)) !== 5000) throw new Error("no-frac parse wrong");
  if (lib.h2TsToMillis(tsStr(5123)) !== 5123) throw new Error("frac parse wrong");
  if (lib.h2TsToMillis(tsStr(5000).replace(" ", "T")) !== 5000) throw new Error("T-sep parse wrong");
  if (lib.h2TsToMillis("garbage") !== null) throw new Error("bad ts must be null");
  const f = mkLogParse([["INFO|a", 1]]); // nano = T0 的纳秒（T0 毫秒部分=000）
  const h2 = [{ level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0, false) }]; // 无小数
  const r = lib.reconcileLogIdentities(f, h2, "mobile-ai-bank-agent");
  if (r.ok !== true) throw new Error(JSON.stringify(r.failures));
});

caseRun("H01 L2 等计数不能抵消 span 或日志身份失败", () => {
  const bank = "mobile-ai-bank-agent";
  const trace = "1".repeat(32);
  const span = "2".repeat(16);
  const spans = mkParse([[trace + "|" + span, 1]]);
  const logs = mkLogParse([["INFO|x|" + nanoOf(T0) + "|" + trace, 1]]);
  const judge = (spanId, logTrace) => evaluateL2FileFinal({
    bankService: bank, quiescence: { stable: true }, collectorExit: { ok: true, code: 0 },
    rereadSpans1: spans, rereadSpans2: spans, rereadLogs1: logs, rereadLogs2: logs,
    h2SpanCount: 1, h2LogCount: 1, h2LogTotal: 1,
    spanIdGate: reconcileSpanIdentities(spans, spans, [{ trace_id: trace, span_id: spanId }], bank,
      { allowedNonBankServices: ["observability-backend"] }),
    logIdGate: reconcileLogIdentities(logs, [{ level: "INFO", service_name: bank, ts: tsStr(T0), tr: logTrace }], bank),
  });
  const positive = judge(span, trace);
  if (!positive.ok) throw new Error(JSON.stringify(positive.failures));
  for (const [result, kind] of [[judge("3".repeat(16), trace), "span"], [judge(span, "4".repeat(32)), "log"]]) {
    if (result.ok || !result.failures.some(f => f.type === "L2-" + kind + "-identity-gate-not-ok")) {
      throw new Error(JSON.stringify(result));
    }
  }
});

caseRun("C22 10I 日志：同键重复（同 sev 同毫秒同 trace）多重集计数保留 绿", () => {
  const trc = "1".repeat(32);
  const f = mkLogParse([["INFO|x|" + nanoOf(T0) + "|" + trc, 2]]);
  const h2 = [
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0), tr: trc },
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0), tr: trc },
  ];
  const r = lib.reconcileLogIdentities(f, h2, "mobile-ai-bank-agent");
  if (r.ok !== true) throw new Error(JSON.stringify(r.failures));
  // 1029 六修（复核-1029 §3 / 82§31.3）：碰撞须如实计数——同桶 n>1 ⇒ collisionCount≥1
  // 且 uniqueIdentity=false；不得签「逐日志零替换」唯一身份门
  if (r.collisionCount !== 1 || r.uniqueIdentity !== false) {
    throw new Error("collision declaration missing: " + JSON.stringify({ collisionCount: r.collisionCount, uniqueIdentity: r.uniqueIdentity }));
  }
  // 带缺失 trace 的同键重复（'' 占位合法，两侧一致）
  const f2 = mkLogParse([["INFO|y|" + nanoOf(T0), 2]]);
  const h2b = [
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
    { level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) },
  ];
  const r2 = lib.reconcileLogIdentities(f2, h2b, "mobile-ai-bank-agent");
  if (r2.ok !== true) throw new Error(JSON.stringify(r2.failures));
});

caseRun("C23 10I 日志：TZ offset 参数化（错 offset 红 / 默认 UTC+8 绿）", () => {
  const f = mkLogParse([["INFO|a", 1]]);
  const h2 = [{ level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) }];
  const okR = lib.reconcileLogIdentities(f, h2, "mobile-ai-bank-agent");
  if (okR.ok !== true) throw new Error(JSON.stringify(okR.failures));
  if (okR.identityContract?.h2TsOffsetMs !== -28800000) throw new Error("offset not in contract");
  const badR = lib.reconcileLogIdentities(f, h2, "mobile-ai-bank-agent", { h2TsOffsetMs: 0 }); // 错按 UTC 解析
  if (badR.ok !== false || !badR.failures.some((x) => x.type === "log-missing-in-h2")) {
    throw new Error(JSON.stringify(badR.failures));
  }
});

caseRun("C24 10I 日志：H2 缺 ts / 畸形 ts / file 不可解析时间 ⇒ fail-closed 红（弱桶取消）", () => {
  const f = mkLogParse([["INFO|a", 1]]);
  const h2NoTs = [{ level: "INFO", service_name: "mobile-ai-bank-agent" }];
  const r1 = lib.reconcileLogIdentities(f, h2NoTs, "mobile-ai-bank-agent");
  if (r1.ok !== false || !r1.failures.some((x) => x.type === "log-h2-row-bad-ts")) throw new Error(JSON.stringify(r1.failures));
  const h2BadTs = [{ level: "INFO", service_name: "mobile-ai-bank-agent", ts: "not-a-time" }];
  const r2 = lib.reconcileLogIdentities(f, h2BadTs, "mobile-ai-bank-agent");
  if (r2.ok !== false || !r2.failures.some((x) => x.type === "log-h2-row-bad-ts")) throw new Error(JSON.stringify(r2.failures));
  // file 侧时间不可解析（合同要求 nano 数字串）不得伪造身份
  const fBad = mkLogParse([["INFO|a", 1]]);
  fBad.logRecords[0].time = "abc";
  const r3 = lib.reconcileLogIdentities(fBad, [{ level: "INFO", service_name: "mobile-ai-bank-agent", ts: tsStr(T0) }], "mobile-ai-bank-agent");
  if (r3.ok !== false || !r3.failures.some((x) => x.type === "log-file-record-bad-time")) throw new Error(JSON.stringify(r3.failures));
});

caseRun("C25 parseOtlpFile：logRecords 投影补 svc（resource 段 service.name）", () => {
  const doc = JSON.stringify({
    resourceLogs: [{
      resource: { attributes: [{ key: "service.name", value: { stringValue: "mobile-ai-bank-agent" } }] },
      scopeLogs: [{
        scope: { name: "s" },
        logRecords: [{ timeUnixNano: nanoOf(T0), severityText: "INFO", body: { stringValue: "x" } }],
      }],
    }],
  });
  const p = parseOtlpFile(write("svc-proj.ndjson", doc + "\n"));
  if (p.ok !== true || p.recordCounts.logs !== 1) throw new Error(JSON.stringify(p.errors ?? p.recordCounts));
  if (p.logRecords[0].svc !== "mobile-ai-bank-agent") throw new Error(JSON.stringify(p.logRecords[0]));
  if (p.logRecords[0].time !== nanoOf(T0)) throw new Error("time projection wrong");
});

caseRun("C12 末批次：NDJSON 取最后一行身份 / 坏JSON / 空文件", () => {
  const f1 = path.join(fixDir, "lastb.ndjson");
  const span = `{"traceId":"${"1".repeat(32)}","spanId":"${"2".repeat(16)}"}`;
  const line = `{"resourceSpans":[{"scopeSpans":[{"spans":[${span}]}]}]}`;
  fs.writeFileSync(f1, line + "\n" + line + "\n", "utf8");
  const r1 = lib.lastBatchSpanIdentities(f1);
  if (r1.ok !== true || r1.identities.size !== 1) throw new Error(JSON.stringify(r1));
  const f2 = path.join(fixDir, "lastb-bad.ndjson");
  fs.writeFileSync(f2, '{"a":1}\n{"broken', "utf8");
  if (lib.lastBatchSpanIdentities(f2).ok !== false) throw new Error("bad json should fail");
  const f3 = path.join(fixDir, "lastb-empty.ndjson");
  fs.writeFileSync(f3, "", "utf8");
  if (lib.lastBatchSpanIdentities(f3).ok !== false) throw new Error("empty should fail");
});

caseRun("C13 末批次 ⊆ H2：包含绿 / 缺失红", () => {
  const id1 = "1".repeat(32) + "|" + "2".repeat(16);
  const lb = { ok: true, identities: new Map([[id1, 1]]) };
  const h2ok = [{ trace_id: "1".repeat(32), span_id: "2".repeat(16) }];
  if (!lib.lastBatchSubsetOfH2(lb, h2ok).ok) throw new Error("subset should pass");
  const r = lib.lastBatchSubsetOfH2(lb, []);
  if (r.ok !== false || r.missing.length !== 1) throw new Error(JSON.stringify(r));
});

caseRun("C14 07点真实文件回放：末批次身份非空（缺文件=NOT_RUN，required=false）", () => {
  const f07 = path.join(ROOT, "tmp/test/ai-insight-closure/r2v2-20261026230353/otel-proc-traces.json");
  if (!fs.existsSync(f07)) NOT_RUN("07 点证据文件不存在（tmp 已清理）");
  const r = lib.lastBatchSpanIdentities(f07);
  if (r.ok !== true || r.identities.size === 0) throw new Error(JSON.stringify(r));
}, { required: false });

caseRun("C12b 末批次：空对象批次/无有效身份 = empty-batch 红（1029 复核审核反例）", () => {
  const f1 = path.join(fixDir, "lastb-emptyobj.ndjson");
  fs.writeFileSync(f1, '{"a":1}\n{}\n', "utf8");   // 末行空对象批次
  const r1 = lib.lastBatchSpanIdentities(f1);
  if (r1.ok !== false || r1.type !== "empty-batch") throw new Error(JSON.stringify(r1));
  const f2 = path.join(fixDir, "lastb-nospans.ndjson");
  fs.writeFileSync(f2, '{"resourceSpans":[{"scopeSpans":[{"spans":[{}]}]}]}', "utf8");  // 单文档无有效身份
  const r2 = lib.lastBatchSpanIdentities(f2);
  if (r2.ok !== false || r2.type !== "empty-batch") throw new Error(JSON.stringify(r2));
});

caseRun("C13b 末批次 ⊆ H2：缺 H2 查询结果（null/非数组）非 PASS（1029 复核审核反例）", () => {
  const id1 = "1".repeat(32) + "|" + "2".repeat(16);
  const lb = { ok: true, identities: new Map([[id1, 1]]) };
  for (const bad of [null, undefined, "x", {}]) {
    const r = lib.lastBatchSubsetOfH2(lb, bad);
    if (r.ok !== false || !/h2-query-missing|last-batch/.test(r.detail ?? "")) throw new Error("rows=" + JSON.stringify(bad) + " -> " + JSON.stringify(r));
  }
  const eb = { ok: false, type: "empty-batch" };
  if (lib.lastBatchSubsetOfH2(eb, [{ trace_id: "1".repeat(32), span_id: "2".repeat(16) }]).ok !== false) throw new Error("non-ok lastBatch must fail");
});

caseRun("C15b parseCsvText 严格 fail-closed：未闭引号/字段中段引号/列数多/列数少/重复表头/空表头（1029 复核审核反例）", () => {
  const mustFail = (label, text) => {
    const r = lib.parseCsvText(text);
    if (r.ok !== false) throw new Error(label + " 应红: " + JSON.stringify(r));
    if (!r.error || typeof r.error.type !== "string" || r.error.type.length === 0) throw new Error(label + " 缺结构化 error.type: " + JSON.stringify(r));
    return r.error.type;
  };
  const t1 = mustFail("未闭引号", 'a,b\n"x,2\n');                       // 引号未闭合
  const t2 = mustFail("字段中段引号", 'a,b\nx"y,2\n');                   // 非引号开头字段含裸引号
  const t3 = mustFail("列数多", 'a,b\n1,2,3\n');                        // 数据行列数 > 表头
  const t4 = mustFail("列数少", 'a,b\n1\n');                            // 数据行列数 < 表头
  const t5 = mustFail("重复表头", 'a,b\na,b\n1,2\n');                   // 第二行与表头相同
  const t6 = mustFail("空表头字段", 'a,,c\n1,2,3\n');                   // 表头含空字段名
  const types = [t1, t2, t3, t4, t5, t6];
  if (new Set(types).size < 4) throw new Error("失败原因应可区分: " + types.join(","));
  // 正控不回归：合法输入仍绿
  const okr = lib.parseCsvText('a,b\n"x,2",3\n');
  if (okr.ok !== true || okr.rows[0].a !== "x,2") throw new Error(JSON.stringify(okr));
});

caseRun("C18 三组分组判定：正常组绿 + 等待负控被拒 + 多轮全轮绿 → 整体绿（1029 复核 §2）", () => {
  const gplan = {
    groups: [
      { name: "g-normal", kind: "normal", requests: [{ sessionId: "n1", message: "m", expect: { terminal: "COMPLETED" } }] },
      { name: "g-wait", kind: "waiting-negative", requests: [{ sessionId: "w1", message: "m", expect: { terminal: "INTERRUPTED_WAITING" } }] },
      { name: "g-mt", kind: "multi-turn", requests: [{ sessionId: "m1", message: "m", expect: { terminal: "COMPLETED" } }] },
    ],
  };
  const sessions = [
    { sessionId: "n1", ...resp("COMPLETED", { content: "ok" }) },
    { sessionId: "w1", ...resp("INTERRUPTED", { question: "q" }) },
    { sessionId: "m1", ...resp("INTERRUPTED", { question: "q" }) },
  ];
  const mt = { m1: [
    { http: 200, dto: { status: "INTERRUPTED", question: "q" }, kind: "initial" },
    { http: 200, dto: { status: "COMPLETED", content: "ok" }, kind: "followup" },
  ] };
  const r = lib.evaluateGroupedPlan(gplan, sessions, mt);
  if (r.ok !== true || r.groups.length !== 3 || r.groups.some((g) => !g.ok)) throw new Error(JSON.stringify(r));
});

caseRun("C19 三组分组判定反例：负控放行红 / 初始FAILED被覆盖红 / kind缺失红 / 空分组红", () => {
  const gplan = { groups: [
    { name: "g-normal", kind: "normal", requests: [{ sessionId: "n1", message: "m", expect: { terminal: "COMPLETED" } }] },
    { name: "g-wait", kind: "waiting-negative", requests: [{ sessionId: "w1", message: "m", expect: { terminal: "INTERRUPTED_WAITING" } }] },
    { name: "g-mt", kind: "multi-turn", requests: [{ sessionId: "m1", message: "m", expect: { terminal: "COMPLETED" } }] },
  ] };
  // 反例1：等待腿实际 COMPLETED（判定器放行）→ negative-control-not-detected 红
  const r1 = lib.evaluateGroupedPlan(gplan,
    [
      { sessionId: "n1", ...resp("COMPLETED", { content: "ok" }) },
      { sessionId: "w1", ...resp("COMPLETED", { content: "意外完成" }) },
      { sessionId: "m1", ...resp("COMPLETED", { content: "ok" }) },
    ],
    { m1: [{ http: 200, dto: { status: "COMPLETED", content: "ok" }, kind: "initial" }] });
  if (r1.ok !== false || !r1.failures.some((f) => f.type === "group-failed" && f.kind === "waiting-negative")) throw new Error(JSON.stringify(r1.failures));
  // 反例2：multi-turn 初始 FAILED + followup COMPLETED → 初始不得被覆盖红
  const r2 = lib.evaluateGroupedPlan(gplan,
    [
      { sessionId: "n1", ...resp("COMPLETED", { content: "ok" }) },
      { sessionId: "w1", ...resp("INTERRUPTED", { question: "q" }) },
      { sessionId: "m1", ...resp("FAILED", {}) },
    ],
    { m1: [
      { http: 200, dto: { status: "FAILED" }, kind: "initial" },
      { http: 200, dto: { status: "COMPLETED", content: "后续成功" }, kind: "followup" },
    ] });
  if (r2.ok !== false || !r2.failures.some((f) => f.type === "group-failed" && f.kind === "multi-turn")) throw new Error(JSON.stringify(r2.failures));
  // 反例3：分组缺 multi-turn 类 → group-kind-missing 红
  const r3 = lib.evaluateGroupedPlan({ groups: [
    { name: "g-normal", kind: "normal", requests: [{ sessionId: "n1", message: "m", expect: { terminal: "COMPLETED" } }] },
  ] }, [{ sessionId: "n1", ...resp("COMPLETED", { content: "ok" }) }], {});
  if (r3.ok !== false || !r3.failures.some((f) => f.type === "group-kind-missing")) throw new Error(JSON.stringify(r3.failures));
  // 反例4：空分组 → no-groups 红
  if (lib.evaluateGroupedPlan({ groups: [] }, [], {}).ok !== false) throw new Error("空分组必须红");
});

// ---------- 汇总（计数从最终结果派生，审核 A0） ----------
const results = [];
let fatal = false;
for (const c of cases) {
  try {
    await withTimeout(Promise.resolve().then(c.fn), 60_000);
    results.push({ name: c.name, status: 'PASS', required: c.required });
  } catch (e) {
    const msg = String((e && e.message) || e).slice(0, 300);
    if (e && e.isNotRun) results.push({ name: c.name, status: 'NOT_RUN', required: c.required, note: msg });
    else results.push({ name: c.name, status: 'FAIL', required: c.required, err: msg });
  }
}
const failed = results.filter((r) => r.status === 'FAIL');
const notRunRequired = results.filter((r) => r.status === 'NOT_RUN' && r.required);
const notRunOptional = results.filter((r) => r.status === 'NOT_RUN' && !r.required);
console.log(`\nSELFTEST v2: ${results.filter((r) => r.status === 'PASS').length} PASS, ${failed.length} FAIL, ` +
  `${notRunRequired.length} NOT_RUN(required), ${notRunOptional.length} NOT_RUN(optional) — fixtures: ${fixDir}`);
for (const r of results) {
  const extra = r.err ? ' :: ' + r.err : (r.note ? ' :: ' + r.note : '');
  console.log(`${r.status}${r.required === false ? '(opt)' : ''} ${r.name}${extra}`);
}
if (unhandled.length) {
  console.error(`\nUNHANDLED_REJECTION ×${unhandled.length}:`);
  for (const u of unhandled) console.error('  ' + u);
}
try { fs.rmSync(fixDir, { recursive: true, force: true }); } catch { /* 清理失败不掩盖判定 */ }
process.exitCode = (failed.length > 0 || notRunRequired.length > 0 || unhandled.length > 0) ? 1 : 0;
