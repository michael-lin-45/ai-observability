/**
 * t13v2-lib.mjs —— T13 v2 的无副作用 helper 库（82§24.1 + §27.2/§27.3 返修版 2026-10-28）。
 *
 * 纪律：
 *  - import 本模块不得启动任何服务/进程（编排入口在 t13-three-way-v2.mjs）。
 *  - 解析/Oracle/对账全部失败关闭：坏数据明确非 PASS，绝不回 0 冒充正常。
 *  - 身份不落秘密正文；错误信息不含 token/载荷正文（payload 只留 sha16 摘要）。
 *
 * 合同出处：docs/specs/observability/design/82-AI洞察后续收口-详细设计-1024.md
 *   §24.1/§24.2（初版）、§27.2（源/平台精确集合对账）、§27.3（解析坏结构拒绝与日志稳定身份）
 * 用例：docs/tests/observability/AI洞察-遗留整改-测试方案与用例-1022.md §32 R727-01/02/03/06/07、§35
 * 返修依据：docs/reviews/observability/AI洞察-R727批A工具与接线复核-1028.md A1b/A1c/A2
 */
import { spawn } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';

const sha16 = (s) => crypto.createHash('sha256').update(s).digest('hex').slice(0, 16);

/** 稳定 JSON 序列化（键递归排序）：同语义不同键序不误判不同身份（82§27.3） */
export function stableStringify(v) {
  if (v === null || typeof v !== 'object') return JSON.stringify(v ?? null);
  if (Array.isArray(v)) return `[${v.map(stableStringify).join(',')}]`;
  const keys = Object.keys(v).sort();
  return `{${keys.map((k) => `${JSON.stringify(k)}:${stableStringify(v[k])}`).join(',')}}`;
}

/** 严格 UTF-8 解码：非法字节即抛错（R727-02 坏UTF8） */
function decodeUtf8Strict(buf) {
  return new TextDecoder('utf-8', { fatal: true }).decode(buf);
}

// OTLP/JSON 的 traceId=32位hex、spanId=16位hex（实测 collector file exporter 输出为小写 hex；
// 大小写归一后校验；全零 = 无效 ID，正向身份不可归因——82§27.3）
const TRACE_RE = /^[0-9a-f]{32}$/;
const SPAN_RE = /^[0-9a-f]{16}$/;
const isNonZeroHex = (s, re) => re.test(String(s).toLowerCase()) && /[^0]/.test(String(s).toLowerCase());

/** 规范化 OTLP ID：合法返回小写 hex，非法返回 null（调用方按结构错误处理） */
function normOtlpId(v, re) {
  if (typeof v !== 'string' || !isNonZeroHex(v, re)) return null;
  return v.toLowerCase();
}

/**
 * 解析 OTLP/JSON file exporter 输出（R727-01/02 + §27.3 返修）。
 * 返回 parseResult：
 *   ok            boolean —— 任何错误即 false
 *   format        'single-json' | 'ndjson' | null
 *   batches / nonemptyBatches
 *   recordCounts  { spans, logs }
 *   spanIdentities   Map(traceId|spanId -> count)  —— 多重集（16进制归一）
 *   logIdentities    Map(resource摘要|scope摘要|trace|span|time|observed|body摘要 -> count)
 *                    —— 日志可合法缺 trace/span，但必须有规范化 resource/scope/有效时间/
 *                       记录字段摘要构成的稳定替代身份（不同 resource 不再混同，82§27.3）
 *   errors        [{ type, line?, detail? }] —— missing-file/empty-file/bad-utf8/
 *                    bad-json/structure-error（含 null 资源、坏 scope 类型、坏 ID、坏 log record）
 * 行为：纯空白文件 = empty-file（不等同合法空批次）；结构坏类型一律结构化报错，
 * 绝不抛无上下文 TypeError；null/空对象 log record 不计为有效日志。
 */
export function parseOtlpFile(file) {
  const res = {
    ok: false, format: null, batches: 0, nonemptyBatches: 0,
    recordCounts: { spans: 0, logs: 0, metrics: 0 },
    spanIdentities: new Map(), logIdentities: new Map(),
    // C 阶段（82§24.3.3）：span 归属服务（身份→service.name，entry−proc 分账用）+
    // 日志投影记录（(level,message) 独立 oracle 用）
    spanServices: new Map(), spanNames: new Map(), logRecords: [],
    errors: [],
  };
  let buf;
  try {
    buf = fs.readFileSync(file);
  } catch {
    res.errors.push({ type: 'missing-file', file });
    return res;
  }
  if (buf.length === 0) {
    res.errors.push({ type: 'empty-file', file });
    return res;
  }
  let text;
  try {
    text = decodeUtf8Strict(buf);
  } catch {
    res.errors.push({ type: 'bad-utf8', file });
    return res;
  }
  if (text.trim() === '') {
    res.errors.push({ type: 'empty-file', file, detail: 'whitespace-only' });
    return res;
  }

  const structErr = (lineNo, detail) => res.errors.push({ type: 'structure-error', line: lineNo, detail });

  /** resource/scope 稳定摘要（不含属性值原文的可归因性由 stableStringify 保证） */
  const resourceDigest = (resource) => sha16(stableStringify(resource ?? null));
  const scopeDigest = (scope) => sha16(stableStringify(scope ?? null));

  const countBatchDoc = (doc, lineNo) => {
    if (doc === null || typeof doc !== 'object' || Array.isArray(doc)) {
      structErr(lineNo, 'top-level not object');
      return;
    }
    const rsArr = doc.resourceSpans ?? doc.resource_spans;
    const rlArr = doc.resourceLogs ?? doc.resource_logs;
    const rmArr = doc.resourceMetrics ?? doc.resource_metrics;
    if (!Array.isArray(rsArr) && !Array.isArray(rlArr) && !Array.isArray(rmArr)) {
      structErr(lineNo, 'no resourceSpans/resourceLogs/resourceMetrics');
      return;
    }
    // v3：metrics 数据点计数（gauge/sum/histogram dataPoints 总和）——L2 三信号静默/L4 覆盖用
    if (rmArr !== undefined) {
      if (!Array.isArray(rmArr)) { structErr(lineNo, 'resourceMetrics not array'); return; }
      for (const rm of rmArr) {
        if (rm === null || typeof rm !== 'object' || Array.isArray(rm)) {
          structErr(lineNo, 'resourceMetrics[i] null/non-object');
          continue;
        }
        const smArr = rm.scopeMetrics ?? rm.scope_metrics ?? [];
        if (!Array.isArray(smArr)) { structErr(lineNo, 'scopeMetrics not array (was object)'); continue; }
        for (const sm of smArr) {
          if (sm === null || typeof sm !== 'object' || Array.isArray(sm)) {
            structErr(lineNo, 'scopeMetrics[i] null/non-object');
            continue;
          }
          const ms = sm.metrics ?? [];
          if (!Array.isArray(ms)) { structErr(lineNo, 'metrics not array'); continue; }
          for (const metric of ms) {
            if (metric === null || typeof metric !== 'object') { continue; }
            for (const kind of ('gauge', 'sum', 'histogram')) {
              const d = metric[kind];
              if (d && Array.isArray(d.dataPoints)) {
                res.recordCounts.metrics += d.dataPoints.length;
              }
            }
          }
        }
      }
      if (rmArr.length > 0 && !rsArr && !rlArr) return;  // 纯 metrics 文件：计数完成即返回
    }
    if (rsArr !== undefined && !Array.isArray(rsArr)) { structErr(lineNo, 'resourceSpans not array'); return; }
    if (rlArr !== undefined && !Array.isArray(rlArr)) { structErr(lineNo, 'resourceLogs not array'); return; }

    for (const rs of (rsArr ?? [])) {
      res.batches += 1;
      if (rs === null || typeof rs !== 'object' || Array.isArray(rs)) {
        structErr(lineNo, 'resourceSpans[i] null/non-object');   // 审核 A3：null 资源不得静默 0
        continue;
      }
      // resource.attributes 取 service.name（OTLP/JSON 形态 [{key,value:{stringValue}}]）
      const serviceName = (() => {
        const attrs = rs.resource?.attributes;
        if (!Array.isArray(attrs)) return '';
        const hit = attrs.find((a) => a && a.key === 'service.name');
        const v = hit?.value;
        return typeof v?.stringValue === 'string' ? v.stringValue : (v == null ? '' : stableStringify(v));
      })();
      const scopeArr = rs.scopeSpans ?? rs.scope_spans ?? [];
      if (!Array.isArray(scopeArr)) { structErr(lineNo, 'scopeSpans not array (was object)'); continue; }
      let n = 0;
      for (const ss of scopeArr) {
        if (ss === null || typeof ss !== 'object' || Array.isArray(ss)) {
          structErr(lineNo, 'scopeSpans[i] null/non-object');
          continue;
        }
        const spans = ss.spans ?? [];
        if (!Array.isArray(spans)) { structErr(lineNo, 'spans not array'); continue; }
        for (const sp of spans) {
          if (sp === null || typeof sp !== 'object' || Array.isArray(sp)) {
            structErr(lineNo, 'span null/non-object');
            continue;
          }
          const traceId = normOtlpId(sp.traceId ?? sp.trace_id, TRACE_RE);
          const spanId = normOtlpId(sp.spanId ?? sp.span_id, SPAN_RE);
          if (!traceId || !spanId) {
            structErr(lineNo, 'span identity invalid (missing/empty/non-hex/all-zero)');
            continue;
          }
          n += 1;
          const key = `${traceId}|${spanId}`;
          res.spanIdentities.set(key, (res.spanIdentities.get(key) ?? 0) + 1);
          if (!res.spanServices.has(key)) res.spanServices.set(key, serviceName);
          if (!res.spanNames.has(key)) res.spanNames.set(key, String(sp.name ?? ''));
        }
      }
      if (n > 0) res.nonemptyBatches += 1;
      res.recordCounts.spans += n;
    }

    for (const rl of (rlArr ?? [])) {
      res.batches += 1;
      if (rl === null || typeof rl !== 'object' || Array.isArray(rl)) {
        structErr(lineNo, 'resourceLogs[i] null/non-object');
        continue;
      }
      const scopeArr = rl.scopeLogs ?? rl.scope_logs ?? [];
      if (!Array.isArray(scopeArr)) { structErr(lineNo, 'scopeLogs not array'); continue; }
      let n = 0;
      for (const sl of scopeArr) {
        if (sl === null || typeof sl !== 'object' || Array.isArray(sl)) {
          structErr(lineNo, 'scopeLogs[i] null/non-object');
          continue;
        }
        const records = sl.logRecords ?? sl.log_records ?? [];
        if (!Array.isArray(records)) { structErr(lineNo, 'logRecords not array'); continue; }
        const rDig = resourceDigest(rl.resource);
        const sDig = scopeDigest(sl.scope);
        // 1029 毫秒身份（侦查 §5 落地清单）：logRecords 补 svc（resource 段 service.name），
        // 供 file 侧服务一致性核查与身份四元组 (service, normSev, timeMillis, traceId|"")
        const logServiceName = (() => {
          const attrs = rl.resource?.attributes;
          if (!Array.isArray(attrs)) return '';
          const hit = attrs.find((a) => a && a.key === 'service.name');
          const v = hit?.value;
          return typeof v?.stringValue === 'string' ? v.stringValue : (v == null ? '' : stableStringify(v));
        })();
        for (const lr of records) {
          // 审核 A3：null / 空对象不是有效日志记录；日志可缺 trace/span，但必须有
          // 有效时间（time 或 observedTime）构成稳定替代身份
          if (lr === null || typeof lr !== 'object' || Array.isArray(lr)) {
            structErr(lineNo, 'logRecord null/non-object');
            continue;
          }
          const time = lr.timeUnixNano ?? lr.time_unix_nano;
          const obsTime = lr.observedTimeUnixNano ?? lr.observed_time_unix_nano;
          const hasTime = (typeof time === 'string' && time.length > 0) || Number.isFinite(Number(time));
          const hasObs = (typeof obsTime === 'string' && obsTime.length > 0) || Number.isFinite(Number(obsTime));
          if (!hasTime && !hasObs) {
            structErr(lineNo, 'logRecord invalid: no timeUnixNano/observedTimeUnixNano (null/empty object)');
            continue;
          }
          const traceId = lr.traceId ?? lr.trace_id;
          const spanId = lr.spanId ?? lr.span_id;
          const tr = traceId == null ? '' : normOtlpId(traceId, TRACE_RE);
          const spn = spanId == null ? '' : normOtlpId(spanId, SPAN_RE);
          if (traceId != null && !tr) { structErr(lineNo, 'logRecord traceId invalid'); continue; }
          if (spanId != null && !spn) { structErr(lineNo, 'logRecord spanId invalid'); continue; }
          const bodyRaw = stableStringify(lr.body ?? null) + '|' + stableStringify(lr.attributes ?? null);
          n += 1;
          const key = `${rDig}|${sDig}|${tr}|${spn}|${time ?? ''}|${obsTime ?? ''}|${sha16(bodyRaw)}`;
          res.logIdentities.set(key, (res.logIdentities.get(key) ?? 0) + 1);
          // C 阶段日志独立 oracle 投影：severity + 正文（H2 logs 表列 level/message 可对账）
          const sev = lr.severityText ?? lr.severity_text ?? lr.severityNumber ?? lr.severity_number ?? '';
          const bodyStr = typeof lr.body?.stringValue === 'string'
            ? lr.body.stringValue
            : (lr.body == null ? '' : stableStringify(lr.body));
          res.logRecords.push({ sev: String(sev), msg: bodyStr, time: String(time ?? obsTime ?? ''), trc: tr, svc: logServiceName });
        }
      }
      if (n > 0) res.nonemptyBatches += 1;
      res.recordCounts.logs += n;
    }
  };

  // 1) 先试完整单对象 JSON
  let single = null;
  try {
    single = JSON.parse(text);
  } catch {
    single = undefined; // 转入 NDJSON
  }
  if (single !== undefined && single !== null) {
    if (typeof single !== 'object' || Array.isArray(single)) {
      structErr(1, 'scalar/array top-level');
      return res;
    }
    res.format = 'single-json';
    countBatchDoc(single, 1);
    res.ok = res.errors.length === 0;
    return res;
  }

  // 2) NDJSON：逐非空行，错误带行号
  res.format = 'ndjson';
  const lines = text.split(/\r?\n/);
  const endsWithNewline = /\n$/.test(text);
  lines.forEach((line, idx) => {
    const lineNo = idx + 1;
    if (line.trim() === '') return;
    let doc;
    try {
      doc = JSON.parse(line);
    } catch {
      const isLastContentLine = (() => {
        for (let j = lines.length - 1; j >= 0; j -= 1) {
          if (lines[j].trim() !== '') return j === idx;
        }
        return false;
      })();
      res.errors.push({
        type: 'bad-json', line: lineNo,
        ...(isLastContentLine && !endsWithNewline ? { detail: 'possible truncation (last line, no trailing newline)' } : {}),
      });
      return;
    }
    countBatchDoc(doc, lineNo);
  });
  res.ok = res.errors.length === 0;
  return res;
}

/**
 * 业务 gate（R727-03/04 + §27.4 计划合同）：预登记 traffic-plan + 响应逐条合同判定。
 * plan.requests[]: { sessionId, message, expect: { terminal: 'COMPLETED'|'INTERRUPTED_WAITING', requireContent?, requireQuestion? } }
 * responses[]:    { sessionId, http, answer(text) }
 * 计划级错误：空计划、重复 sessionId、空 message、未知 expect —— 全部非 PASS。
 * 返回 { ok, perRequest[], failures[] }。
 */
export function evaluateTrafficPlan(plan, responses) {
  const failures = [];
  const perRequest = [];
  const planned = Array.isArray(plan?.requests) ? plan.requests : [];
  if (planned.length === 0) {
    failures.push({ type: 'empty-plan' });
  }
  const seenSessions = new Set();
  for (const req of planned) {
    if (req?.sessionId && seenSessions.has(req.sessionId)) {
      failures.push({ type: 'duplicate-session-id', sessionId: req.sessionId });
    }
    if (req?.sessionId) seenSessions.add(req.sessionId);
    if (typeof req?.message !== 'string' || req.message.trim() === '') {
      failures.push({ type: 'empty-message', sessionId: req?.sessionId ?? '<null>' });
    }
    const t = req?.expect?.terminal;
    if (t !== undefined && t !== 'COMPLETED' && t !== 'INTERRUPTED_WAITING') {
      failures.push({ type: 'unknown-expect', sessionId: req?.sessionId, expect: t });
    }
  }
  if (!Array.isArray(responses) || responses.length !== planned.length) {
    failures.push({ type: 'count-mismatch', planned: planned.length, actual: Array.isArray(responses) ? responses.length : -1 });
  }
  planned.forEach((req, i) => {
    const r = Array.isArray(responses) ? responses[i] : null;
    const item = { sessionId: req.sessionId, ok: false };
    const fail = (type, detail) => {
      item.ok = false;
      item.failure = { type, ...detail };
      failures.push({ sessionId: req.sessionId, type, ...detail });
      perRequest.push(item);
    };
    if (!r) { fail('missing-response'); return; }
    if (r.sessionId !== req.sessionId) { fail('session-mismatch', { actual: r.sessionId }); return; }
    if (r.http !== 200) { fail('http-not-200', { http: r.http }); return; }
    let dto = null;
    try {
      dto = JSON.parse(r.answer ?? '');
    } catch {
      fail('bad-json'); return;
    }
    if (dto === null || typeof dto !== 'object' || Array.isArray(dto)) {
      fail('bad-dto', { detail: 'not object' }); return;
    }
    const status = dto.status;
    if (typeof status !== 'string' || status.length === 0) {
      fail('status-missing-or-null'); return;
    }
    const exp = req.expect ?? { terminal: 'COMPLETED' };
    if (exp.terminal === 'COMPLETED') {
      if (status !== 'COMPLETED') { fail('terminal-mismatch', { expected: 'COMPLETED', actual: status }); return; }
      const content = dto.content;
      if (exp.requireContent !== false && (typeof content !== 'string' || content.length === 0)) {
        fail('content-missing'); return;
      }
    } else if (exp.terminal === 'INTERRUPTED_WAITING') {
      if (status !== 'INTERRUPTED') { fail('waiting-mismatch', { expected: 'INTERRUPTED', actual: status }); return; }
      if (exp.requireQuestion !== false && (typeof dto.question !== 'string' || dto.question.length === 0)) {
        fail('question-missing'); return; }
      if (dto.content != null) { fail('waiting-with-content', { detail: 'waiting terminal must not carry content' }); return; }
    } else {
      fail('unknown-expect', { expect: exp.terminal }); return;
    }
    item.ok = true;
    item.status = status;
    perRequest.push(item);
  });
  return { ok: failures.length === 0, perRequest, failures };
}

/**
 * SQLite 只读查询（R727-06/07 + §27.4）：经 python sqlite3，URI mode=ro 绝不建库。
 * 返回 { ok, columns, rows, exit, stderrTail, error? }。
 * 严格类型校验（审核 A6）：columns 必须是字符串数组、rows 必须是数组；
 * SQL 错误 = 可识别的 sql-error 结果（含 SQLite 诊断），绝不映射为空 rows；
 * exit0 但 stdout 不可解析 = unparsable-stdout，不冒充成功。
 */
// 1028晚 07e 合同批：opts.spawnImpl 可注入假子进程（fake adapter），默认走真实 spawn——
// 故障分支（spawn-error/timeout/nonzero-exit/unparsable-stdout）可离线测，不再 optional。
export function querySqliteViaPython(dbPath, sql, timeoutMs = 30_000, opts = {}) {
  return new Promise((resolve) => {
    if (!fs.existsSync(dbPath)) {
      resolve({ ok: false, exit: -1, stderrTail: '', error: { type: 'missing-db', dbPath } });
      return;
    }
    const py = [
      'import json,sqlite3,sys',
      'db,sql=sys.argv[1],sys.argv[2]',
      'try:',
      '    con=sqlite3.connect("file:"+db.replace("\\\\","/")+"?mode=ro",uri=True)',
      '    cur=con.cursor()',
      // SELECT 1 may not access the file. Force SQLite to read the schema before accepting a probe.
      '    cur.execute("SELECT count(*) FROM sqlite_master").fetchone()',
      "    cur.execute(sql)",
      '    cols=[d[0] for d in cur.description] if cur.description else []',
      '    rows=[list(map(lambda x: x if isinstance(x,(int,float)) or x is None else str(x),r)) for r in cur.fetchall()]',
      '    print(json.dumps({"ok":True,"columns":cols,"rows":rows}))',
      'except Exception as e:',
      '    print(json.dumps({"ok":False,"error":type(e).__name__+":"+str(e)[:300]}))',
    ].join('\n');
    const spawnImpl = typeof opts.spawnImpl === 'function' ? opts.spawnImpl : spawn;
    const child = spawnImpl('python', ['-c', py, dbPath, sql], { stdio: ['ignore', 'pipe', 'pipe'] });
    let out = '';
    let err = '';
    let timedOut = false;
    const timer = setTimeout(() => { timedOut = true; child.kill(); }, timeoutMs);
    child.stdout.on('data', (d) => { out += d; });
    child.stderr.on('data', (d) => { err += d; });
    child.on('error', (e) => {
      clearTimeout(timer);
      resolve({ ok: false, exit: -1, stderrTail: err.slice(-400), error: { type: 'spawn-error', detail: String(e).slice(0, 200) } });
    });
    child.on('exit', (code) => {
      clearTimeout(timer);
      if (timedOut) {
        resolve({ ok: false, exit: code, stderrTail: err.slice(-400), error: { type: 'timeout', timeoutMs } });
        return;
      }
      if (code !== 0) {
        resolve({ ok: false, exit: code, stderrTail: err.slice(-400), error: { type: 'nonzero-exit', exit: code } });
        return;
      }
      let parsed;
      try {
        parsed = JSON.parse(out.trim().split(/\r?\n/).filter(Boolean).pop() ?? '');
      } catch {
        resolve({ ok: false, exit: code, stderrTail: err.slice(-400), error: { type: 'unparsable-stdout', stdoutHead: out.slice(0, 200) } });
        return;
      }
      if (!parsed || parsed.ok !== true) {
        resolve({ ok: false, exit: code, stderrTail: err.slice(-400),
          error: { type: 'sql-error', detail: parsed?.error ?? 'unknown（SQL 诊断可识别，不折空 rows）' } });
        return;
      }
      // 严格结构校验：columns 字符串数组 + rows 数组（审核 A6）
      if (!Array.isArray(parsed.columns) || parsed.columns.some((c) => typeof c !== 'string')) {
        resolve({ ok: false, exit: code, stderrTail: err.slice(-400), error: { type: 'bad-schema', detail: 'columns 非字符串数组' } });
        return;
      }
      if (!Array.isArray(parsed.rows)) {
        resolve({ ok: false, exit: code, stderrTail: err.slice(-400), error: { type: 'bad-schema', detail: 'rows 非数组' } });
        return;
      }
      resolve({ ok: true, columns: parsed.columns, rows: parsed.rows, exit: code, stderrTail: err.slice(-400) });
    });
  });
}

/** 源 Outbox 期望事件推导：producer/type/sequence 由请求/轮次计划确定（82§27.2），
 *  不固定 seq1；每请求 turns 支持 number（1..n 全 TURN_COMPLETED）或 [{sequence,eventType}]。 */
export function deriveExpectedOutboxEvents(plan) {
  const producer = plan?.producer ?? 'mobile-ai-bank-agent';
  const out = [];
  for (const r of (plan?.requests ?? [])) {
    const sessionId = r.sessionId;
    const turns = r.turns;
    if (typeof turns === 'number') {
      for (let s = 1; s <= turns; s += 1) {
        out.push({ producer, sessionId, eventType: r.expect?.eventType ?? 'TURN_COMPLETED', sequence: s });
      }
    } else if (Array.isArray(turns)) {
      for (const t of turns) {
        out.push({ producer, sessionId, eventType: t.eventType ?? r.expect?.eventType ?? 'TURN_COMPLETED', sequence: t.sequence });
      }
    } else {
      out.push({ producer, sessionId, eventType: r.expect?.eventType ?? 'TURN_COMPLETED', sequence: 1 });
    }
  }
  return out;
}

/**
 * 源 session_outbox 精确集合对账（R727-06 + §27.2 返修）。
 * 精确多重集合语义（审核 A2 全部堵死）：
 *  - 期望集来自请求/轮次计划（producer/sessionId/eventType/sequence 完整元组）；
 *  - 只读本 run 范围内事件（sessionId ∈ 期望会话集），范围外单列 outOfScope 不清账；
 *  - 期望事件必须存在且 SENT；PENDING/SENDING/DEAD 均非 PASS；
 *  - 本轮范围额外事件（含同 session 合法 seq2 的 DEAD）= extra-event 非 PASS；
 *  - 空 = empty-plan 非 PASS（空计划配空表也不许绿）；期望非空却 0 事件非 PASS；
 *  - eventId 须非空且全局唯一（重复 = duplicate-event-id 非 PASS）；
 *  - 查询失败/表缺失 = 非 PASS，绝不折空表。
 * 返回 { ok, tableExists, expectedCount, expected, sentEvents, events, outOfScope, failures }。
 * sentEvents = 已 SENT 且匹配期望的事件（含 eventId/payloadDigest），供平台逐事件对账。
 */
export async function reconcileSessionOutbox(dbPath, plan) {
  const expected = deriveExpectedOutboxEvents(plan);
  const result = {
    ok: false, tableExists: false,
    expectedCount: expected.length, expected,
    sentEvents: [], events: [], outOfScope: [], failures: [],
  };
  const fail = (type, extra = {}) => result.failures.push({ type, ...extra });

  if (expected.length === 0) { fail('empty-plan', { detail: '空计划不许配空表绿（82§27.2）' }); return result; }
  const expSessions = new Set(expected.map((e) => e.sessionId));
  const keyOf = (e) => `${e.producer}|${e.sessionId}|${e.eventType}|${Number(e.sequence)}`;
  const expKeys = new Map();
  for (const e of expected) expKeys.set(keyOf(e), (expKeys.get(keyOf(e)) ?? 0) + 1);

  const t = await querySqliteViaPython(dbPath,
    "SELECT name FROM sqlite_master WHERE type='table' AND name='session_outbox'");
  if (!t.ok) { fail('query-failed', { error: t.error }); return result; }
  if (t.rows.length === 0) { fail('table-missing'); return result; }
  result.tableExists = true;

  const d = await querySqliteViaPython(dbPath,
    'SELECT producer, event_id, session_id, sequence_no, schema_version, event_type, status, attempt_count, payload_json FROM session_outbox ORDER BY id');
  if (!d.ok) { fail('query-failed', { error: d.error }); return result; }
  result.events = d.rows.map((r) => ({
    producer: r[0], eventId: r[1], sessionId: r[2], sequence: Number(r[3]),
    schemaVersion: r[4], eventType: r[5], status: r[6], attempts: r[7],
    payloadDigest: sha16(String(r[8] ?? '')),
  }));

  // eventId 全局唯一
  const seenIds = new Map();
  for (const e of result.events) {
    if (!e.eventId) { fail('event-id-missing', { sessionId: e.sessionId, sequence: e.sequence }); continue; }
    if (seenIds.has(e.eventId)) {
      fail('duplicate-event-id', { eventId: e.eventId, firstSession: seenIds.get(e.eventId), secondSession: e.sessionId });
    } else {
      seenIds.set(e.eventId, e.sessionId);
    }
  }

  const matchedKeys = new Map();   // key -> 实际命中事件数组
  for (const e of result.events) {
    if (!expSessions.has(e.sessionId)) { result.outOfScope.push(e); continue; }
    const k = keyOf(e);
    if (!expKeys.has(k)) { fail('extra-event', { eventId: e.eventId, sessionId: e.sessionId, eventType: e.eventType, sequence: e.sequence, status: e.status }); continue; }
    if (!matchedKeys.has(k)) matchedKeys.set(k, []);
    matchedKeys.get(k).push(e);
  }
  for (const [k, want] of expKeys) {
    const got = matchedKeys.get(k) ?? [];
    if (got.length === 0) { fail('event-missing', { key: k }); continue; }
    if (got.length > want) { fail('duplicate-event', { key: k, got: got.length, want }); }
    for (const e of got) {
      if (e.status !== 'SENT') {
        fail('event-not-sent', { eventId: e.eventId, sessionId: e.sessionId, sequence: e.sequence, status: e.status });
      } else {
        result.sentEvents.push(e);
      }
    }
  }
  if (expected.length > 0 && result.events.length === 0) {
    fail('expected-nonempty-but-zero');
  }
  result.ok = result.failures.length === 0;
  return result;
}

/**
 * H2 Shell 表输出 → 结构化行（审核 A2/A6：表头/脚注不计行，schema 必须核对）。
 * 实测格式（2.3.232）：
 *   (Update count: 0, 50 ms)          ← 脚注/更新计数行，以 '(' 开头
 *   event_id | session_id | sequence_no   ← 表头（唯一含 '|' 的首行）
 *   aaa      | s1         | 1          ← 数据行
 *   (3 rows, 12 ms)                   ← 行数脚注
 * 返回 { ok, columns, rows }；查询失败/表头不符/单元格数不符 → ok=false。
 * 行键 = 表头列名的小写。
 */
export function parseH2Table(h2Result, expectedColumns) {
  if (!h2Result || h2Result.ok !== true) {
    return { ok: false, error: { type: 'query-failed', detail: h2Result?.err ?? 'query not ok' } };
  }
  const lines = h2Result.lines ?? [];
  const headerIdx = lines.findIndex((l) => l.includes('|'));
  if (headerIdx < 0) {
    // 1028 实测补：H2 Shell 对【单列】结果不打印竖线（如 `COUNT(*)\n135\n(1 row, 37 ms)`）。
    // header = 首个非脚注行；数据 = 其后非脚注行；每行单值。schema 仍须核对（fail closed）。
    const first = lines.findIndex((l) => l.trim() !== '' && !l.trim().startsWith('('));
    if (first < 0) {
      return { ok: false, error: { type: 'schema-error', detail: '输出无表头行（无竖线且无正文）' } };
    }
    const col = lines[first].trim().toLowerCase();
    const want = (expectedColumns ?? []).map((c) => String(c).toLowerCase());
    if (want.length > 0 && (want.length !== 1 || want[0] !== col)) {
      return { ok: false, error: { type: 'schema-error', detail: `表头不符(单列): expect=[${want}] got=${col}` } };
    }
    const rows = [];
    for (let i = first + 1; i < lines.length; i += 1) {
      const l = lines[i].trim();
      if (l === '' || l.startsWith('(')) continue;
      rows.push({ [col]: l });
    }
    return { ok: true, columns: [col], rows };
  }
  const splitRow = (l) => l.split('|').map((c) => c.trim());
  const columns = splitRow(lines[headerIdx]);
  const want = (expectedColumns ?? []).map((c) => String(c).toLowerCase());
  const got = columns.map((c) => c.toLowerCase());
  if (want.length > 0 && (want.length !== got.length || want.some((w, i) => w !== got[i]))) {
    return { ok: false, error: { type: 'schema-error', detail: `表头不符: expect=[${want}] got=[${got}]` } };
  }
  const rows = [];
  for (let i = headerIdx + 1; i < lines.length; i += 1) {
    const l = lines[i];
    if (!l.includes('|')) continue;                 // 脚注 (N rows, ...) / 更新计数行
    if (/^[-\s|]+$/.test(l)) continue;              // 分隔线
    if (l.trim().startsWith('(')) continue;         // 脚注
    const cells = splitRow(l);
    if (cells.length !== columns.length) {
      return { ok: false, error: { type: 'schema-error', detail: `行 ${i + 1} 单元格数 ${cells.length} ≠ 表头 ${columns.length}（含竖线正文会 fail closed）` } };
    }
    rows.push(Object.fromEntries(columns.map((c, j) => [c.toLowerCase(), cells[j]])));
  }
  return { ok: true, columns: got, rows };
}

/**
 * 平台 session_fact_events 逐事件精确对账（R727-12P + §27.2）。
 * 以源 SENT 事件集 (eventId, sessionId, sequence) 为期望多重集，与平台结构化行逐元组合取：
 * 缺失/错 ID/错 seq/额外/重复均非 PASS；expected 非空却 0 行非 PASS；schema 不符/查询失败非 PASS。
 * 期望会话范围外的平台行 = extra（本 run 范围查询已按 sessionId LIKE runId% 限定）。
 */
export function reconcilePlatformSessionEvents(platTable, sentEvents) {
  const result = { ok: false, expectedCount: sentEvents.length, actualCount: 0, failures: [], actual: [] };
  const fail = (type, extra = {}) => result.failures.push({ type, ...extra });
  if (!platTable.ok) { fail('query-failed', { error: platTable.error }); return result; }
  const rows = platTable.rows.map((r) => ({
    eventId: r.event_id, sessionId: r.session_id, sequence: Number(r.sequence_no),
  }));
  result.actual = rows;
  result.actualCount = rows.length;
  if (sentEvents.length > 0 && rows.length === 0) { fail('expected-nonempty-but-zero'); return result; }

  const keyOf = (e) => `${e.eventId}|${e.sessionId}|${Number(e.sequence)}`;
  const expMap = new Map();
  for (const e of sentEvents) expMap.set(keyOf(e), (expMap.get(keyOf(e)) ?? 0) + 1);
  const actMap = new Map();
  const seenPlatformIds = new Map();
  for (const r of rows) {
    if (!r.eventId) { fail('event-id-missing', { sessionId: r.sessionId }); continue; }
    if (seenPlatformIds.has(r.eventId)) {
      fail('duplicate-event-id', { eventId: r.eventId });
    } else {
      seenPlatformIds.set(r.eventId, r.sessionId);
    }
    const k = keyOf(r);
    if (!expMap.has(k)) { fail('extra-event', { eventId: r.eventId, sessionId: r.sessionId, sequence: r.sequence }); continue; }
    actMap.set(k, (actMap.get(k) ?? 0) + 1);
  }
  for (const [k, want] of expMap) {
    const got = actMap.get(k) ?? 0;
    if (got === 0) { fail('platform-missing', { key: k }); continue; }
    if (got > want) fail('duplicate-event', { key: k, got, want });
  }
  result.ok = result.failures.length === 0;
  return result;
}

// ============================================================================
// C 阶段合同（2026-10-28 新增）：多轮补齐 / 身份层对账 / 分层排空
// 合同出处：82§24.2（多轮）/§24.3（同checkpoint分层排空）、测试§32 R727 系 + §35
// ============================================================================

/** 多重集差值：onlyA = A 有 B 无，onlyB = B 有 A 无（计数差；空集×空集 = equal） */
export function diffMultiset(mapA, mapB) {
  const onlyA = [];
  const onlyB = [];
  for (const [k, n] of mapA) {
    const m = mapB.get(k) ?? 0;
    if (n > m) onlyA.push([k, n - m]);
  }
  for (const [k, n] of mapB) {
    const m = mapA.get(k) ?? 0;
    if (n > m) onlyB.push([k, n - m]);
  }
  return { equal: onlyA.length === 0 && onlyB.length === 0, onlyA, onlyB };
}

/**
 * 多轮补齐判定（R2V2-6M，82§24.2）：同 session 追问后续轮逐轮合同（纯函数）。
 * turns: [{ http, dto }] —— 每轮实际响应（dto 已 JSON.parse 或 null）。
 * 合同：每轮 HTTP 200、DTO 对象、status 字符串非空；
 *   COMPLETED 须带非空 content；INTERRUPTED 须带 question 且无 content；
 *   FAILED/未知/坏 DTO 即失败；轮数 ≤ maxRounds；最终必须 COMPLETED。
 */
export function judgeMultiTurnCompletion(turns, maxRounds) {
  if (!Array.isArray(turns) || turns.length === 0) {
    return { ok: false, finalStatus: null, rounds: 0, failures: [{ type: 'no-turns' }] };
  }
  const failures = [];
  if (Number.isFinite(maxRounds) && turns.length > maxRounds) {
    failures.push({ type: 'rounds-exceeded', got: turns.length, max: maxRounds });
  }
  let finalStatus = null;
  turns.forEach((t, i) => {
    const round = i + 1;
    if (!t || t.http !== 200) { failures.push({ type: 'http-not-200', round, http: t?.http ?? -1 }); return; }
    const dto = t.dto;
    if (dto === null || typeof dto !== 'object' || Array.isArray(dto)) {
      failures.push({ type: 'bad-dto', round }); return;
    }
    const s = dto.status;
    if (typeof s !== 'string' || s.length === 0) {
      failures.push({ type: 'status-missing-or-null', round }); return;
    }
    if (s === 'COMPLETED') {
      if (typeof dto.content !== 'string' || dto.content.length === 0) failures.push({ type: 'content-missing', round });
      if (finalStatus !== 'COMPLETED') finalStatus = 'COMPLETED';
    } else if (s === 'INTERRUPTED') {
      if (typeof dto.question !== 'string' || dto.question.length === 0) failures.push({ type: 'question-missing', round });
      if (dto.content != null) failures.push({ type: 'waiting-with-content', round });
      finalStatus = 'INTERRUPTED';
    } else {
      failures.push({ type: 'unknown-terminal', round, status: s });
      finalStatus = s;
    }
  });
  return { ok: failures.length === 0 && finalStatus === 'COMPLETED', finalStatus, rounds: turns.length, failures };
}

/**
 * 身份层对账（R2V2-10I，82§24.3.3）：span 身份多重集三层分账（纯函数）。
 *  1) proc 文件身份多重集 == H2 (trace_id,span_id) 多重集 —— 银行链路零丢失/零多余；
 *  2) entry − proc 差值逐身份分账：service 必须存在、非银行服务、且全部差值同一服务
 *     （= 后端自身 span 的合法分账）；否则 unexplained 非 PASS。
 * h2Rows: [{trace_id, span_id}]；bankService = 银行服务名（分账排除项）。
 */
export function reconcileSpanIdentities(procParse, entryParse, h2Rows, bankService, opts = {}) {
  // 1029（复核 §3）：非银行 service 不再「任意单一非空即放行」——须在预登记冻结允许清单内，
  // 清单与 collector 配置 SHA 由调用方传入并在 evidence 登记；清单缺失 ⇒ 非银行差值 unexplained。
  const allowed = Array.isArray(opts.allowedNonBankServices) ? opts.allowedNonBankServices : [];
  const configSha = String(opts.configSha ?? '');
  const result = {
    ok: false, failures: [], explained: [], unexplained: [], diffServices: [],
    procCount: procParse.recordCounts.spans, entryCount: entryParse.recordCounts.spans, h2Count: 0,
    allowListEnforced: true, allowList: allowed, configSha,
  };
  const fail = (type, extra = {}) => result.failures.push({ type, ...extra });
  if (!procParse.ok) fail('proc-parse-not-ok', { errors: procParse.errors.slice(0, 5) });
  if (!entryParse.ok) fail('entry-parse-not-ok', { errors: entryParse.errors.slice(0, 5) });

  const h2Map = new Map();
  for (const r of (h2Rows ?? [])) {
    const t = String(r.trace_id ?? '').toLowerCase();
    const s = String(r.span_id ?? '').toLowerCase();
    if (!/^[0-9a-f]{32}$/.test(t) || !/^[0-9a-f]{16}$/.test(s) || !/[^0]/.test(t)) {
      fail('h2-identity-invalid', { trace: t.slice(0, 8), span: s.slice(0, 8) });
      continue;
    }
    const k = `${t}|${s}`;
    h2Map.set(k, (h2Map.get(k) ?? 0) + 1);
  }
  result.h2Count = [...h2Map.values()].reduce((a, b) => a + b, 0);

  const d1 = diffMultiset(procParse.spanIdentities, h2Map);
  result.procVsH2 = { equal: d1.equal, onlyProc: d1.onlyA.length, onlyH2: d2len(d1.onlyB) };
  for (const [k, n] of d1.onlyA.slice(0, 10)) fail('span-missing-in-h2', { identity: k, count: n });
  for (const [k, n] of d1.onlyB.slice(0, 10)) fail('span-extra-in-h2', { identity: k, count: n });

  // 1029（复核 §3）双向差异：proc 是 entry 经主链过滤的下游，只会少不会多——
  // proc 有 entry 无（proc−entry 非空）= 未解释冗余，直接 unexplained；只看 entry−proc 不完整。
  const d3 = diffMultiset(procParse.spanIdentities, entryParse.spanIdentities);
  result.procMinusEntryCount = d3.onlyA.reduce((a, [, n]) => a + n, 0);
  for (const [k, n] of d3.onlyA.slice(0, 10)) {
    result.unexplained.push({ identity: k, count: n, dir: 'proc-minus-entry', service: procParse.spanServices.get(k) ?? '<empty>' });
  }
  const d2 = diffMultiset(entryParse.spanIdentities, procParse.spanIdentities);
  result.entryMinusProcCount = d2.onlyA.reduce((a, [, n]) => a + n, 0);
  const svcSet = new Set();
  // 1028 实证补充：proc/主链挂 filter/drop_noise（health/actuator span 丢弃），entry 直连不丢
  // ⇒ entry−proc 差值中的银行 span 若 name 命中同口径过滤规则，属配置既定行为，分账 explained。
  const isDropNoise = (name) => /health/i.test(name) || /actuator/i.test(name);
  let nonBankSeen = false;
  for (const [k, n] of d2.onlyA) {
    const svc = entryParse.spanServices.get(k) ?? '';
    const name = entryParse.spanNames?.get(k) ?? '';
    if (svc && svc !== bankService) {
      nonBankSeen = true;
      if (allowed.includes(svc)) {
        result.explained.push({ identity: k, count: n, service: svc, configSha: configSha || '<unset>' });
        svcSet.add(svc);
      } else {
        result.unexplained.push({ identity: k, count: n, service: svc, name: name.slice(0, 80), reason: 'service not in frozen allow-list' });
      }
    } else if (svc === bankService && isDropNoise(name)) {
      result.explained.push({ identity: k, count: n, service: svc, name: name.slice(0, 80), attributedTo: 'filter/drop_noise（collector-isolated.yaml：health/actuator 丢弃，entry 直连不过滤）', configSha: configSha || '<unset>' });
    } else {
      result.unexplained.push({ identity: k, count: n, service: svc || '<empty>', name: name.slice(0, 80) });
    }
  }
  if (nonBankSeen && allowed.length === 0) {
    fail('allow-list-not-configured', { detail: 'non-bank service diff exists but opts.allowedNonBankServices is empty — 不得自动放行（复核 §3）' });
  }
  result.diffServices = [...svcSet];
  if (result.unexplained.length > 0) {
    fail('entry-diff-unexplained', { n: result.unexplained.length, sample: result.unexplained.slice(0, 5) });
  } else if (result.diffServices.length > 1) {
    fail('entry-diff-mixed-services', { services: result.diffServices });
  }
  result.ok = result.failures.length === 0;
  return result;
}
const d2len = (arr) => arr.reduce((a, [, n]) => a + n, 0);

/**
 * H2 `logs.timestamp` 文本 → epoch 毫秒（1029 毫秒身份合同，侦查 §2/§5）。
 * 实测格式：'YYYY-MM-DD HH:MM:SS[.fff...]'（本地时间）；**.000 毫秒被格式化省略**
 * （'16:22:48' 无小数部分）——无小数必须按毫秒 000 处理，否则产生假差异。
 * offsetMs：H2 存本地时间，本机 UTC+8 ⇒ epoch = Date.UTC(...) − 28800000。
 * offset 须作为合同参数在 evidence 登记（默认 −28800000）。
 * 解析不了（畸形/缺字段）返回 null，调用方 fail-closed。
 */
export function h2TsToMillis(s, offsetMs = -28800000) {
  const m = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?$/.exec(String(s ?? '').trim());
  if (!m) return null;
  const [, y, mo, d, h, mi, se, frac] = m;
  const ms = frac == null ? 0 : Number(frac.padEnd(3, '0').slice(0, 3));
  const t = Date.UTC(Number(y), Number(mo) - 1, Number(d), Number(h), Number(mi), Number(se), ms);
  return Number.isFinite(t) ? t + offsetMs : null;
}

/**
 * 日志身份对账（R2V2-10I 日志独立 oracle，82§24.3「每类独立Oracle」）：纯函数。
 * 1028 口径修正：诊断支路（entry/proc file）按 collector-isolated.yaml L130 将 body 固定
 * 置 [BODY_ELIDED]（治理设计），而主链给后端/H2 的是原文 ⇒ (severity,message) 在 file/H2
 * 跨表示不可比，message 不参与比较。
 * 1028 二修：severity 归一（OTLP WARNING vs logback WARN）。
 * 1029 四修（侦查 §2 毫秒身份合同 v2）：身份升级为
 * **(service分账, normSev, timeMillis, traceId|"")** 四元组精确多重集——
 * 侦查实证 342/342 全量匹配（r2v2-20261028082105），weakIdentity 弱桶取消：
 *   - file 侧：timeUnixNano BigInt/1e6 → epoch 毫秒（比浮点除法精确）；
 *   - H2 侧：timestamp 文本 h2TsToMillis（兼容 .000 无小数），TZ offset 参数化；
 *   - 缺 trace 合法（'' 占位，两侧一致）；带 trace 精确比对；
 *   - 同键重复（同 sev 同毫秒同 trace 的合法并发日志）多重集计数保留，不去重。
 * 区分力边界（如实声明）：同毫秒同 (sev,trace) 内的替换不可区分（侦查 19/342 组合法同键重复）。
 * H2 多出的 level 须归账后端自身服务（service_name），否则 unexplained 非 PASS。
 * H2 行缺 tr/ts 或 ts 畸形 ⇒ fail-closed（不退化为弱身份）。
 * h2Rows: [{level, service_name, tr|trace_id, ts}]。
 */
export function reconcileLogIdentities(procLogParse, h2Rows, bankService, opts = {}) {
  const h2TsOffsetMs = opts.h2TsOffsetMs ?? -28800000;
  const result = {
    ok: false, failures: [], explained: [], unexplained: [],
    fileCount: procLogParse.recordCounts.logs, h2Count: 0,
    identityContract: {
      version: 'log-identity-v2-ms',
      fields: '(service分账, normSev, timeMillis, traceId|"")',
      h2TsOffsetMs,
      evidence: 'AI洞察-日志安全身份侦查-1028.md §2（342/342 多重集完全相等）',
      boundary: '同毫秒同(normSev,traceId)内的替换不可区分（合法同键重复 19/342 组，多重集计数保留）',
      message: '正文零参与：诊断支路 BODY_ELIDED vs H2 原文跨表示不可比（治理设计）；message 列已退出对账查询',
    },
  };
  const fail = (type, extra = {}) => result.failures.push({ type, ...extra });
  if (!procLogParse.ok) fail('proc-logs-parse-not-ok', { errors: procLogParse.errors.slice(0, 5) });

  const normSev = (s) => {
    const v = String(s ?? '').trim().toUpperCase();
    if (v === 'WARNING') return 'WARN';
    if (v === 'SEVERE') return 'ERROR';  // jul 级别名 ≡ logback ERROR（同一记录双表示命名差）
    return v;
  };

  // file 侧：四元组身份（毫秒用 BigInt 除法，纳秒字符串超 Number 安全整数也能精确到 ms）
  // 1029 五修（复核-1029 §3 / 82§31.3）：file 侧同样按声明 service 分账——svc≠bankService
  // 的记录不进银行域键（修掉「file 错 service 冒充 bank 记录」误绿反例）；svc 缺失 fail-closed。
  const fMap = new Map();
  const fileOtherAgg = new Map();
  let fileBadTime = 0;
  let fileMissingSvc = 0;
  for (const r of procLogParse.logRecords) {
    const sv = normSev(r.sev);
    const trc = String(r.trc ?? '');
    const svc = r.svc == null ? null : String(r.svc);
    if (svc == null || svc === '') {
      // 82§31.3：双侧缺必要身份字段拒收——file 侧 service 是身份字段，缺即 fail-closed
      fileMissingSvc += 1;
      fail('log-file-record-missing-service', { sev: sv.slice(0, 32), time: String(r.time ?? '').slice(0, 40) });
      continue;
    }
    if (svc !== bankService) {
      // 非 bank service：分账展示（与 H2 侧 otherAgg 同语义），不进银行域键
      const ok1 = `${svc}|${sv}`;
      fileOtherAgg.set(ok1, (fileOtherAgg.get(ok1) ?? 0) + 1);
      continue;
    }
    let ms = null;
    try {
      const t = String(r.time ?? '');
      if (/^\d+$/.test(t)) ms = Number(BigInt(t) / 1000000n);
    } catch { /* fallthrough */ }
    if (ms == null) {
      // parseOtlpFile 合同保证 time 存在（否则 structure-error），但夹具/上游异常按
      // fail-closed 处理：不可解析的时间不能伪造身份
      fileBadTime += 1;
      fail('log-file-record-bad-time', { sev: sv.slice(0, 32), time: String(r.time ?? '').slice(0, 40) });
      continue;
    }
    const k = `${sv}|${ms}|${trc || '-'}`;
    fMap.set(k, (fMap.get(k) ?? 0) + 1);
  }
  result.fileOtherServices = [...fileOtherAgg].map(([k, n]) => {
    const [svc, sv] = k.split('|');
    return { service: svc, level: sv, count: n };
  });
  if (fileMissingSvc > 0) fail('log-file-record-missing-service', { n: fileMissingSvc });

  // H2 侧：先按 service 分账（level 键会撞车——银行与后端可能同 level），
  // 再在银行域内做四元组多重集精确对账。
  const h2BankMap = new Map();
  const otherAgg = new Map();
  let h2RowCount = 0;
  for (const r of (h2Rows ?? [])) {
    h2RowCount += 1;
    const sv = normSev(r.level);
    const trc = String(r.tr ?? r.trace_id ?? '').trim();
    if ((r.service_name ?? '') === bankService) {
      const ms = h2TsToMillis(r.ts, h2TsOffsetMs);
      if (ms == null) {
        // fail-closed：缺 ts 列 / 畸形时间戳不得伪装成可对账行（弱身份桶已取消）
        fail('log-h2-row-bad-ts', { ts: String(r.ts ?? '').slice(0, 40), level: sv.slice(0, 16) });
        continue;
      }
      const k = `${sv}|${ms}|${trc || '-'}`;
      h2BankMap.set(k, (h2BankMap.get(k) ?? 0) + 1);
    } else {
      const ok2 = `${r.service_name ?? '<empty>'}|${sv}`;
      otherAgg.set(ok2, (otherAgg.get(ok2) ?? 0) + 1);
    }
  }
  if (fileBadTime > 0 && !result.failures.some((f) => f.type === 'log-file-record-bad-time')) {
    fail('log-file-record-bad-time', { n: fileBadTime });
  }
  result.h2Count = h2RowCount;
  for (const [k2, n] of otherAgg) {
    const [svc, lvl] = k2.split('|');
    result.explained.push({ identity: lvl, count: n, service: svc });
  }
  result.h2BankCount = [...h2BankMap.values()].reduce((a, b) => a + b, 0);

  const d = diffMultiset(fMap, h2BankMap);
  for (const [k, n] of d.onlyA.slice(0, 5)) fail('log-missing-in-h2', { identity: k.slice(0, 120), count: n });
  for (const [k, n] of d.onlyB) {
    result.unexplained.push({ identity: k.slice(0, 120), count: n, service: bankService });
  }
  if (result.unexplained.length > 0) fail('log-extra-unexplained', { n: result.unexplained.length, sample: result.unexplained.slice(0, 3) });
  // 1029 五修：银行域总数硬门改为 file 银行域记录数 == H2 银行域行数
  //（fileCount 含非 bank 分账记录，不再直接比总数；fileOtherServices/fileMissingSvc 展示差值来源）
  const fileBankActual = procLogParse.logRecords.filter((r) => String(r.svc ?? '') === bankService).length;
  result.fileBankCount = fileBankActual;
  if (fileBankActual !== result.h2BankCount) {
    fail('log-count-mismatch', { fileBank: fileBankActual, h2BankScope: result.h2BankCount, fileOther: result.fileOtherServices });
  }
  // 82§31.3：同桶键不是唯一事件 ID——碰撞如实计数，不签唯一身份门
  const collidingBuckets = [...fMap.entries()].filter(([, n]) => n > 1).length;
  result.collisionCount = collidingBuckets;
  result.uniqueIdentity = collidingBuckets === 0;
  result.ok = result.failures.length === 0;
  return result;
}

/**
 * H2 CSVWRITE 输出解析（RFC4180：双引号转义，内容可含竖线/逗号/换行）。1028 新增。
 * 背景：log message 内含 '|' 时 H2 Shell 表格输出无法与分隔符区分（parseH2Table fail-closed
 * 是正确行为），日志行查询改走 CALL CSVWRITE(...) 落盘 + 本解析器。
 * 首行 = 表头（小写化）；后续每行 → {列: 值} 对象。空行跳过。
 */
export function parseCsvText(text) {
  // 1029 严格化（复核 §6）：未闭引号 / 字段中段引号 / 行列数不符 / 重复表头 / 空表头字段
  // 一律 ok=false + 结构化 error，调用方必须消费 ok（不再无条件包装）。
  const err = (type, detail) => ({ ok: false, error: { type, detail } });
  if (typeof text !== 'string') return err('bad-input', 'text not a string');
  const rowsRaw = [];
  let field = '';
  let row = [];
  let inQ = false;
  for (let i = 0; i < text.length; i += 1) {
    const c = text[i];
    if (inQ) {
      if (c === '"') {
        if (text[i + 1] === '"') { field += '"'; i += 1; }
        else inQ = false;
      } else field += c;
    } else if (c === '"') {
      if (field !== '') return err('quote-mid-field', `quote inside unquoted field at offset ${i}`);
      inQ = true;
    } else if (c === ',') {
      row.push(field); field = '';
    } else if (c === '\n' || c === '\r') {
      if (c === '\r' && text[i + 1] === '\n') i += 1;
      row.push(field); field = '';
      if (row.length > 1 || row[0] !== '') rowsRaw.push(row);
      row = [];
    } else field += c;
  }
  if (inQ) return err('quote-unclosed', 'EOF inside quoted field');
  if (field !== '' || row.length > 0) {
    row.push(field);
    if (row.length > 1 || row[0] !== '') rowsRaw.push(row);
  }
  if (rowsRaw.length === 0) return { ok: true, columns: [], rows: [] };
  const columns = rowsRaw[0].map((c) => c.trim().toLowerCase());
  if (columns.some((c) => c === '')) return err('empty-header-field', 'header contains empty column name');
  const seen = new Set();
  for (const c of columns) {
    if (seen.has(c)) return err('duplicate-header', `duplicate column: ${c}`);
    seen.add(c);
  }
  for (let r = 1; r < rowsRaw.length; r += 1) {
    if (rowsRaw[r].length !== columns.length) {
      return err('column-count-mismatch', `row ${r + 1} has ${rowsRaw[r].length} cells, header has ${columns.length}`);
    }
    // 1029（复核 §6）：数据区重复表头行（H2 Shell 偶发重复输出表头）= 结构错误，不得当数据行吞掉
    if (rowsRaw[r].every((c, i) => c.trim().toLowerCase() === columns[i])) {
      return err('repeated-header-row', `row ${r + 1} duplicates the header row`);
    }
  }
  return {
    ok: true, columns,
    rows: rowsRaw.slice(1).map((r) => Object.fromEntries(columns.map((c, i) => [c, r[i] ?? '']))),
  };
}

/**
 * 末批次身份（R2V2-CP，82§24.3.2「观测最后批次」）：NDJSON/单JSON 文件的最后一个
 * 非空批次的 span 身份多重集（纯函数）。无内容返回 { ok:false, type:'no-batch' }。
 */
export function lastBatchSpanIdentities(file) {
  let text;
  try { text = new TextDecoder('utf-8', { fatal: true }).decode(fs.readFileSync(file)); } catch (e) {
    return { ok: false, type: 'read-failed', detail: String(e).slice(0, 120) };
  }
  const tryParse = (s) => { try { return JSON.parse(s); } catch { return undefined; } };
  let doc;
  if (text.trim() === '') return { ok: false, type: 'empty-file' };
  if ((doc = tryParse(text)) !== undefined) {
    if (doc === null || typeof doc !== 'object') return { ok: false, type: 'bad-doc' };
    const ids = collectSpanIds(doc);
    if (ids.size === 0) return { ok: false, type: 'empty-batch', detail: 'single-doc batch contains no valid span identity' };
    return { ok: true, identities: ids };
  }
  const lines = text.split(/\r?\n/).filter((l) => l.trim() !== '');
  if (lines.length === 0) return { ok: false, type: 'empty-file' };
  doc = tryParse(lines[lines.length - 1]);
  if (doc === undefined || doc === null || typeof doc !== 'object') {
    return { ok: false, type: 'bad-json' };
  }
  const ids2 = collectSpanIds(doc);
  // 1029（复核 §4）：空对象批次/无有效身份 = empty-batch 非 ok，不得以空集包含关系签门
  if (ids2.size === 0) return { ok: false, type: 'empty-batch', detail: 'last NDJSON batch contains no valid span identity' };
  return { ok: true, identities: ids2 };
}
function collectSpanIds(doc) {
  const m = new Map();
  for (const rs of (doc.resourceSpans ?? doc.resource_spans ?? [])) {
    if (rs === null || typeof rs !== 'object') continue;
    for (const ss of (rs.scopeSpans ?? rs.scope_spans ?? [])) {
      if (ss === null || typeof ss !== 'object') continue;
      for (const sp of (ss.spans ?? [])) {
        if (sp === null || typeof sp !== 'object') continue;
        const t = String(sp.traceId ?? sp.trace_id ?? '').toLowerCase();
        const s = String(sp.spanId ?? sp.span_id ?? '').toLowerCase();
        if (/^[0-9a-f]{32}$/.test(t) && /^[0-9a-f]{16}$/.test(s)) {
          const k = `${t}|${s}`;
          m.set(k, (m.get(k) ?? 0) + 1);
        }
      }
    }
  }
  return m;
}

/** 末批次身份是否全部含于 H2 身份多重集（R2V2-CP 后端持久化 ACK 子证据） */
export function lastBatchSubsetOfH2(lastBatch, h2SpanRows) {
  if (!lastBatch || lastBatch.ok !== true) return { ok: false, detail: `last-batch: ${lastBatch?.type ?? 'missing'}` };
  // 1029（复核 §4）：缺 H2 查询结果（null/非数组）必须明确非 PASS，不得当空集通过
  if (!Array.isArray(h2SpanRows)) return { ok: false, detail: 'h2-query-missing (rows not an array)' };
  if (lastBatch.identities.size === 0) return { ok: false, detail: 'empty-batch (no span identities)' };
  const h2Map = new Map();
  for (const r of (h2SpanRows ?? [])) {
    const k = `${String(r.trace_id ?? '').toLowerCase()}|${String(r.span_id ?? '').toLowerCase()}`;
    h2Map.set(k, (h2Map.get(k) ?? 0) + 1);
  }
  const missing = [];
  for (const [k, n] of lastBatch.identities) {
    if ((h2Map.get(k) ?? 0) < n) missing.push(k);
  }
  return { ok: missing.length === 0, batchSpans: [...lastBatch.identities.values()].reduce((a, b) => a + b, 0), missing: missing.slice(0, 5) };
}

/**
 * L2 文件终态子门（R2V2-CP L2_fileFinal，复核-1029 §2 / 82§31.2）：纯函数。
 * 判定合取（全部满足才 ok）：
 *  1. 停止前静默快照存在且 stable（beforeStop 快照语义保留）；
 *  2. collector 正常停止证据（exit 0）；
 *  3. 停止后双读（间隔复读）：spans/logs 四份解析全 ok，计数逐项稳定，
 *     且身份多重集逐项稳定（spanIdentities / logRecords 键多重集 read1≡read2）；
 *  4. 最终文件精确投影 == H2（span/log 两类计数一致）；
 *  5. 【v6 合取】spanIdGate.ok && logIdGate.ok——身份门失败时 L2 不得为 true
 *    （复核反例：身份门 false + 数量相等 ⇒ 旧 L2 仍 true，已修）。
 * 边界（如实声明）：本门只证明「已观测文件输出最终稳定并与该次 H2 查询对齐」，
 * 不证明 SDK 无未发送尾批 / Collector 在途与队列重试完成 / 全部信号已覆盖——
 * 那些属完整 CP 上层合取（§28-30），缺观测字段返回 missing 证据而非 PASS。
 * input: { quiescence, rereadSpans1, rereadSpans2, rereadLogs1, rereadLogs2,
 *          spanIdGate, logIdGate, h2SpanCount, h2LogCount, collectorExit }
 */
export function evaluateL2FileFinal(input) {
  const failures = [];
  const fail = (type, extra = {}) => failures.push({ type, ...extra });
  const q = input.quiescence;
  if (!q || q.stable !== true) fail('L2-no-stable-quiescence', { got: q ? q.stable : null });
  const ce = input.collectorExit;
  if (!ce || ce.ok !== true) fail('L2-collector-abnormal-exit', { got: ce ? ce.code : 'missing' });
  const reads = [
    ['spans1', input.rereadSpans1], ['spans2', input.rereadSpans2],
    ['logs1', input.rereadLogs1], ['logs2', input.rereadLogs2],
  ];
  for (const [name, p] of reads) {
    if (!p || p.ok !== true) fail('L2-reread-parse-not-ok', { read: name });
  }
  let stableCounts = true;
  if (input.rereadSpans1?.ok && input.rereadSpans2?.ok) {
    if (input.rereadSpans1.recordCounts.spans !== input.rereadSpans2.recordCounts.spans) {
      stableCounts = false;
      fail('L2-span-count-unstable', { r1: input.rereadSpans1.recordCounts.spans, r2: input.rereadSpans2.recordCounts.spans });
    }
  }
  if (input.rereadLogs1?.ok && input.rereadLogs2?.ok) {
    if (input.rereadLogs1.recordCounts.logs !== input.rereadLogs2.recordCounts.logs) {
      stableCounts = false;
      fail('L2-log-count-unstable', { r1: input.rereadLogs1.recordCounts.logs, r2: input.rereadLogs2.recordCounts.logs });
    }
  }
  // 双读身份多重集稳定（v6：不只比计数——尾批内容变化也须检出）
  if (input.rereadSpans1?.ok && input.rereadSpans2?.ok
      && input.rereadSpans1.spanIdentities && input.rereadSpans2.spanIdentities) {
    const d = diffMultiset(input.rereadSpans1.spanIdentities, input.rereadSpans2.spanIdentities);
    if (d.onlyA.length > 0 || d.onlyB.length > 0) fail('L2-span-identity-unstable', { onlyA: d.onlyA.length, onlyB: d.onlyB.length });
  }
  if (input.rereadLogs1?.ok && input.rereadLogs2?.ok) {
    const keyOf = (r) => `${r.svc}|${r.sev}|${r.time}|${r.trc || '-'}`;
    const m1 = new Map();
    const m2 = new Map();
    for (const r of input.rereadLogs1.logRecords) m1.set(keyOf(r), (m1.get(keyOf(r)) ?? 0) + 1);
    for (const r of input.rereadLogs2.logRecords) m2.set(keyOf(r), (m2.get(keyOf(r)) ?? 0) + 1);
    const d = diffMultiset(m1, m2);
    if (d.onlyA.length > 0 || d.onlyB.length > 0) fail('L2-log-identity-unstable', { onlyA: d.onlyA.length, onlyB: d.onlyB.length });
  }
  // 最终文件精确投影 == H2（span/log 两类；1029 七修口径对齐——
  //   span：file 全量 == H2 全量（身份门即全量多重集，h2Count 同口径）；
  //   log：双口径——file 银行域 == h2BankCount（银行域对银行域），file 全量 == h2LogTotal
  //   （全量对全量）。旧实现拿 file 全量比 h2BankCount，存在非 bank 日志时误红。
  //   bankService 缺失 ⇒ fail-closed，不猜口径。
  if (input.bankService == null || input.bankService === '') {
    fail('L2-bank-service-missing', { detail: 'log 双口径比对必须显式声明 bankService（82§31.3 fail-closed）' });
  }
  if (input.rereadSpans2?.ok && input.h2SpanCount != null
      && input.rereadSpans2.recordCounts.spans !== input.h2SpanCount) {
    fail('L2-final-span-count-mismatch-h2', { file: input.rereadSpans2.recordCounts.spans, h2: input.h2SpanCount });
  }
  if (input.rereadLogs2?.ok && input.h2LogCount != null) {
    const bs = String(input.bankService ?? '');
    const fileBank = input.rereadLogs2.logRecords.filter((r) => r.svc != null && String(r.svc) === bs).length;
    if (fileBank !== input.h2LogCount) {
      fail('L2-final-log-bank-count-mismatch-h2', { fileBank, h2Bank: input.h2LogCount });
    }
    if (input.h2LogTotal != null && input.rereadLogs2.recordCounts.logs !== input.h2LogTotal) {
      fail('L2-final-log-total-count-mismatch-h2', { file: input.rereadLogs2.recordCounts.logs, h2: input.h2LogTotal });
    }
  }
  // 【v6 核心合取】身份门结果必须消费——任何一门 false 则 L2 不得 PASS
  if (input.spanIdGate?.ok !== true) fail('L2-span-identity-gate-not-ok', { got: input.spanIdGate?.ok ?? null });
  if (input.logIdGate?.ok !== true) fail('L2-log-identity-gate-not-ok', { got: input.logIdGate?.ok ?? null });
  return { ok: failures.length === 0, gate: 'L2_fileFinal', failures };
}

/**
 * 三组流量分组判定（R2V2-6 分组重设计，复核 §2/§28 详细设计）：纯函数。
 * groupedPlan.groups = [{ name, kind, requests }]，kind ∈：
 *   - 'normal'           正常完成组：判定器必须真正通过完成门（全部 COMPLETED）；
 *   - 'waiting-negative' 等待负控组：请求期望 INTERRUPTED_WAITING，按「完成门口径」评估必须被
 *     判定器拒绝（detectable）——若判定器把等待态放行为完成，负控失效即红；
 *   - 'multi-turn'       多轮组：每请求须附 turns（含 initial 轮 + followup，按时间序），
 *     judgeMultiTurnCompletion 全轮时序判定；初始 FAILED/坏DTO 不得被后续 COMPLETED 覆盖。
 * sessions: 初始轮响应数组（evaluateTrafficPlan 同形）；multiTurnResults: {sessionId: turns}。
 * 返回 { ok, groups: [{name, kind, ok, detail}], failures }——任一组红即整体红，不删腿不改判据。
 */
export function evaluateGroupedPlan(groupedPlan, sessions, multiTurnResults = {}, maxRounds = 3) {
  const failures = [];
  const groups = [];
  const reqs = (groupedPlan && Array.isArray(groupedPlan.groups)) ? groupedPlan.groups : [];
  if (reqs.length === 0) {
    return { ok: false, groups: [], failures: [{ type: 'no-groups', detail: '分组计划为空——三组设计必须显式预登记' }] };
  }
  const kindsSeen = new Set();
  for (const g of reqs) {
    kindsSeen.add(g.kind);
    const gFail = [];
    let ok = false;
    let detail = '';
    if (g.kind === 'normal') {
      // 每组只喂本组会话的响应子集（evaluateTrafficPlan 有 count-mismatch 硬门，响应须与请求一一对应）
      const ids = new Set((g.requests ?? []).map((r) => r.sessionId));
      const groupSessions = (sessions ?? []).filter((s) => ids.has(s.sessionId));
      const gate = evaluateTrafficPlan({ requests: g.requests ?? [] }, groupSessions);
      const allCompleted = (gate.perRequest ?? []).length === (g.requests ?? []).length
        && (gate.perRequest ?? []).every((p) => p.status === 'COMPLETED');
      ok = gate.ok && allCompleted;
      detail = `plan-ok=${gate.ok} all-completed=${allCompleted}`;
      if (!ok) gFail.push({ type: 'normal-not-all-completed', detail, failures: gate.failures.slice(0, 3) });
    } else if (g.kind === 'waiting-negative') {
      // 负控：等待腿按「完成门口径」（expect 强制 COMPLETED）评估必须被拒——
      // 若判定器把等待态放行为完成（gate.ok=true），负控失效即红。
      const ids = new Set((g.requests ?? []).map((r) => r.sessionId));
      const groupSessions = (sessions ?? []).filter((s) => ids.has(s.sessionId));
      const forced = { requests: (g.requests ?? []).map((r) => ({ ...r, expect: { terminal: 'COMPLETED' } })) };
      const gate = evaluateTrafficPlan(forced, groupSessions);
      ok = (g.requests ?? []).length > 0 && gate.ok === false;
      detail = `detectable=${gate.ok === false}（负控要求：等待态在完成门口径下不得通过）`;
      if (!ok) gFail.push({ type: 'negative-control-not-detected', detail: `gate.ok=${gate.ok}——等待态被完成门放行或组为空` });
    } else if (g.kind === 'multi-turn') {
      const rs = g.requests ?? [];
      ok = rs.length > 0;
      const parts = [];
      for (const r of rs) {
        const turns = (multiTurnResults ?? {})[r.sessionId];
        if (!Array.isArray(turns) || turns.length === 0) {
          gFail.push({ type: 'multi-turn-no-turns', sessionId: r.sessionId });
          ok = false;
          continue;
        }
        if (turns[0].kind !== 'initial') {
          gFail.push({ type: 'multi-turn-initial-missing', sessionId: r.sessionId, firstKind: turns[0].kind });
          ok = false;
          continue;
        }
        const j = judgeMultiTurnCompletion(turns, maxRounds + 1);
        parts.push(`${r.sessionId}:rounds=${j.rounds} final=${j.finalStatus} ok=${j.ok}`);
        if (!j.ok) { gFail.push({ type: 'multi-turn-judge-red', sessionId: r.sessionId, failures: j.failures.slice(0, 3) }); ok = false; }
      }
      detail = parts.join(' | ');
    } else {
      gFail.push({ type: 'unknown-group-kind', kind: g.kind });
      ok = false;
    }
    groups.push({ name: g.name ?? '<unnamed>', kind: g.kind, ok, detail, failures: gFail });
    if (!ok) failures.push({ type: 'group-failed', name: g.name, kind: g.kind, failures: gFail.slice(0, 3) });
  }
  // 三组设计完备性：三类必须齐备（复核 §2「分清三组」）
  for (const required of ['normal', 'waiting-negative', 'multi-turn']) {
    if (!kindsSeen.has(required)) failures.push({ type: 'group-kind-missing', kind: required });
  }
  return { ok: failures.length === 0, groups, failures };
}

/**
 * 完整 CP 分层合取（D729-04 / 82§31.2 / §32.3）：L1-L5 现有层 + L6-SDK flush、L7 源 Outbox、
 * L8 collector pipeline（accept/process/filter/queue/in-flight/retry/ACK）、L9 metric 目标持久化。
 * 合取语义：全层 PASS 才 ok；任一层 FAIL ⇒ 总 FAIL；无 FAIL 但有 BLOCKED/NOT_RUN ⇒ 总 BLOCKED。
 * 缺观测不得默认 true——返回 BLOCKED + missingEvidence（required 非零）。
 * 只做纯计算，不读服务、不写文件；由编排在 S2 窗口接线提供真实观测对象。
 */
export function evaluateCpLayers(input = {}) {
  const layers = [];
  const missing = [];
  const layer = (name, ok, detail, evidenceMissing = []) => {
    const status = ok === true ? 'PASS' : (ok === false ? 'FAIL' : 'BLOCKED');
    if (ok == null) missing.push(...(evidenceMissing.length ? evidenceMissing : [name]));
    layers.push({ layer: name, status, detail });
    return status;
  };
  // L1-L5（既有门；传入布尔或 {ok}）
  const asBool = (v) => (typeof v === 'boolean' ? v : (v && typeof v === 'object' && 'ok' in v ? v.ok === true : null));
  layer('L1_businessTerminal', asBool(input.l1BusinessTerminal));
  layer('L2_fileFinal', asBool(input.l2FileFinal));
  layer('L3_collectorNormalStop', asBool(input.l3CollectorNormalStop));
  layer('L4_lastBatchPersisted', asBool(input.l4LastBatchPersisted));
  layer('L5_backendNormalStop', asBool(input.l5BackendNormalStop));
  // L6 SDK 正常关闭 / flush 与尾批
  const sdk = input.sdkFlush;
  if (sdk == null) layer('L6_sdkFlushAndTailBatch', null, 'no sdk-flush observation', ['sdk-flush']);
  else layer('L6_sdkFlushAndTailBatch', sdk.ok === true && sdk.flushed === true,
    `flushed=${sdk.flushed} tailBatch=${sdk.tailBatch ?? 'n/a'}`);
  // L7 源 session_outbox 精确集合（DEAD/PENDING/SENDING 任一非零即 FAIL）
  const ob = input.sourceOutbox;
  if (ob == null) layer('L7_sourceOutboxExact', null, 'no source outbox observation', ['source-outbox']);
  else {
    const bad = { dead: ob.dead ?? 0, pending: ob.pending ?? 0, sending: ob.sending ?? 0 };
    const anyBad = bad.dead > 0 || bad.pending > 0 || bad.sending > 0;
    layer('L7_sourceOutboxExact', ob.ok === true && !anyBad,
      `ok=${ob.ok} dead=${bad.dead} pending=${bad.pending} sending=${bad.sending}`);
  }
  // L8 collector pipeline：queue/in-flight 必须排空，任何 pipeline 未 ACK 即 FAIL
  const cp = input.collectorPipeline;
  if (cp == null) layer('L8_collectorPipelineAck', null, 'no collector pipeline telemetry', ['collector-pipeline']);
  else {
    const pipes = Array.isArray(cp.pipelines) ? cp.pipelines : [];
    const notDrained = pipes.filter((x) => (x.queueSize ?? 0) > 0 || (x.inFlight ?? 0) > 0);
    const notAcked = pipes.filter((x) => (x.retry ?? 0) > 0 || x.ackOk === false);
    layer('L8_collectorPipelineAck',
      cp.ok === true && pipes.length > 0 && notDrained.length === 0 && notAcked.length === 0,
      `pipes=${pipes.length} notDrained=${notDrained.map((x) => x.name).join(',') || '-'} notAcked=${notAcked.map((x) => x.name).join(',') || '-'}`);
  }
  // L9 metric 目标持久化（按目录/temporality/桶/来源映射；不与 span/log 强求同条数）
  const mt = input.metricTargets;
  if (mt == null) layer('L9_metricTargetsPersisted', null, 'no metric target observation', ['metric-targets']);
  else {
    const required = Array.isArray(mt.required) ? mt.required : [];
    const persisted = new Set(Array.isArray(mt.persisted) ? mt.persisted : []);
    const missingTargets = required.filter((r) => !persisted.has(r));
    layer('L9_metricTargetsPersisted', mt.ok === true && required.length > 0 && missingTargets.length === 0,
      `required=${required.length} missing=${missingTargets.join(',') || '-'}`);
  }
  const statuses = layers.map((l) => l.status);
  const ok = statuses.every((s) => s === 'PASS');
  const cpStatus = statuses.includes('FAIL') ? 'FAIL' : (ok ? 'PASS' : 'BLOCKED');
  return { ok, cpStatus, layers, missingEvidence: [...new Set(missing)] };
}
