import fs from 'node:fs';
import { randomUUID, randomBytes, createHash } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';
import { postMachineMetrics } from './fixtures/machine_metric_ingest.mjs';

const systemKey = 'native-jiuwen';
const attr = (key, value) => ({ key, value: { stringValue: value } });
const nano = ms => String(BigInt(ms) * 1000000n);
const byName = rows => [...rows].sort((a, b) => a.source_metric_name.localeCompare(b.source_metric_name));

async function postTrace(path, payload) {
  try {
    const response = await fetch(new URL(path, process.env.OBS_T0_BACKEND_URL), {
      method: 'POST', headers: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`,
        'Content-Type': 'application/json' }, body: JSON.stringify(payload), signal: AbortSignal.timeout(20000),
    });
    return { status: response.status, body: await response.json() };
  } catch { throw new Error('Trace contract transport failed; credentials omitted'); }
}

test('TC-STO-01/02: over 200KiB CLOB attributes and full 32768-character governed trailing USER persist', async ({ request }) => {
  const traceId = randomBytes(16).toString('hex'); const spanId = randomBytes(8).toString('hex');
  const suffix = '\n[USER] SYNTHETIC_TRAILING_USER_END';
  const prompt = '[SYSTEM]\n' + 'x'.repeat(32768 - '[SYSTEM]\n'.length - suffix.length) + suffix;
  const values = Object.fromEntries(Array.from({ length: 55 }, (_, i) => [`capacity.safe.${i}`, 'q'.repeat(4000)]));
  const now = Date.now();
  const payload = { resourceSpans: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
    scopeSpans: [{ scope: { name: 'synthetic-t0-capacity' }, spans: [{ traceId, spanId,
      name: 'capacity-contract', kind: 1, startTimeUnixNano: nano(now - 10), endTimeUnixNano: nano(now),
      status: { code: 1 }, attributes: [...Object.entries(values).map(([key, value]) => attr(key, value)), attr('ai.io.prompt', prompt)],
    }] }] }] };
  const evidence = { caseIds: ['TC-STO-01', 'TC-STO-02'], synthetic: true, traceId, spanId,
    promptLength: prompt.length, promptSha256: createHash('sha256').update(prompt).digest('hex') };
  try {
    evidence.response = await postTrace('/api/v1/traces', payload);
    expect(evidence.response.status).toBe(200);
    expect(evidence.response.body.data).toMatchObject({ parsed: 1, failed: 0 });
    evidence.column = sqlRows("SELECT data_type FROM information_schema.columns WHERE table_name='spans' AND column_name='attributes'");
    expect(evidence.column[0].data_type.toUpperCase()).toBe('CHARACTER LARGE OBJECT');
    evidence.sql = sqlRows(`SELECT system_key, CHAR_LENGTH(attributes) AS attribute_chars, CHAR_LENGTH(io_prompt_masked) AS prompt_chars `
      + `FROM spans WHERE trace_id='${traceId}' AND span_id='${spanId}'`);
    expect(evidence.sql).toHaveLength(1);
    expect(evidence.sql[0].system_key).toBe(systemKey);
    expect(Number(evidence.sql[0].attribute_chars)).toBeGreaterThan(200 * 1024);
    expect(Number(evidence.sql[0].prompt_chars)).toBe(32768);
    const response = await request.get(`/api/v1/traces/${traceId}`, { params: { systemKey } });
    expect(response.status()).toBe(200);
    const detail = (await response.json()).data;
    const attributes = detail.collectedSpans.find(row => row.spanId === spanId).attributes;
    for (const [key, value] of Object.entries(values)) expect(attributes[key]).toBe(value);
    expect(attributes['ai.io.prompt']).toBe(prompt);
    evidence.verifiedAttributeCount = Object.keys(values).length;
    evidence.trailingUserPreserved = attributes['ai.io.prompt'].endsWith(suffix);
    evidence.actualPromptSha256 = createHash('sha256').update(attributes['ai.io.prompt']).digest('hex');
  } finally {
    fs.writeFileSync(test.info().outputPath('t0-storage-capacity.json'), JSON.stringify(evidence, null, 2));
  }
});

test('TC-STO-06: both backend JSON trace entries have identical legal and rejected-batch responses', async () => {
  const now = Date.now();
  const envelope = span => ({ resourceSpans: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
    scopeSpans: [{ spans: [span] }] }] });
  const span = () => ({ traceId: randomBytes(16).toString('hex'), spanId: randomBytes(8).toString('hex'),
    name: 'alias-contract', kind: 1, startTimeUnixNano: nano(now - 5), endTimeUnixNano: nano(now), status: { code: 1 } });
  const evidence = { caseId: 'TC-STO-06', synthetic: true, legal: [], rejected: [] };
  try {
    for (const path of ['/api/v1/traces', '/v1/traces']) {
      evidence.legal.push(await postTrace(path, envelope(span())));
      evidence.rejected.push(await postTrace(path, { resourceSpans: 'not-an-array' }));
    }
    expect(evidence.legal[0].status).toBe(200);
    expect(evidence.legal[0].body.data).toMatchObject({ parsed: 1, failed: 0 });
    expect(evidence.legal[1]).toEqual(evidence.legal[0]);
    expect(evidence.rejected[0].status).toBe(400);
    // Spring's error envelope may carry request path and timestamp; compare the
    // domain result fields rather than nondeterministic transport metadata.
    expect(evidence.rejected[1].status).toBe(evidence.rejected[0].status);
    const normalizeError = ({ timestamp, path, ...body }) => body;
    const error = normalizeError(evidence.rejected[0].body);
    expect(Object.keys(error).length).toBeGreaterThan(0);
    expect(normalizeError(evidence.rejected[1].body)).toEqual(error);
  } finally {
    fs.writeFileSync(test.info().outputPath('t0-storage-aliases.json'), JSON.stringify(evidence, null, 2));
  }
});

test('TC-STO-07: protobuf direct to both JSON-only trace entries is 415 with explicit server log reason', async () => {
  const backendLog = process.env.OBS_T0_BACKEND_LOG;
  expect(process.env.OBS_T0_BACKEND_URL, 'standard OTLP path goes to backend, not the UI proxy').toBeTruthy();
  expect(backendLog, 'owned backend log is required; no log means not signed').toBeTruthy();
  const offset = fs.statSync(backendLog).size;
  const evidence = { caseId: 'TC-STO-07', synthetic: true, endpoints: [], logReasons: [] };
  try {
    for (const path of ['/api/v1/traces', '/v1/traces']) {
      let status;
      try {
        const response = await fetch(new URL(path, process.env.OBS_T0_BACKEND_URL), {
          method: 'POST', headers: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`,
            'Content-Type': 'application/x-protobuf' }, body: Buffer.from([0x0a, 0x00]),
          signal: AbortSignal.timeout(10000),
        });
        status = response.status; await response.body?.cancel();
      } catch { throw new Error('Protobuf contract transport failed; credentials omitted'); }
      evidence.endpoints.push({ path, status, contentType: 'application/x-protobuf' });
      expect(status).toBe(415);
    }
    await expect.poll(() => {
      evidence.logReasons = fs.readFileSync(backendLog).subarray(offset).toString('utf8').split(/\r?\n/)
        .filter(line => /application\/x-protobuf/i.test(line) && /not supported|unsupported/i.test(line))
        .map(line => line.match(/HttpMediaTypeNotSupportedException.*|Content-Type.*$/)?.[0] || 'unsupported application/x-protobuf');
      return evidence.logReasons.length;
    }, { timeout: 5000 }).toBeGreaterThanOrEqual(2);
  } finally {
    fs.writeFileSync(test.info().outputPath('t0-storage-encoding.json'), JSON.stringify(evidence, null, 2));
  }
});

test('TC-SKEW-02/03/05: exact ledger aggregation, unchanged negative timestamps, parent edge and actual skew UI', async ({ request, admin }) => {
  test.setTimeout(90000);
  const marker = randomUUID(); const negativeName = `skew-${marker}-negative`; const childName = `skew-${marker}-child`;
  const at = Date.now() - 10000;
  const span = (traceId, spanId, name, start, end, parentSpanId) => ({ traceId, spanId, name,
    ...(parentSpanId ? { parentSpanId } : {}), kind: 1, startTimeUnixNano: nano(start), endTimeUnixNano: nano(end),
    status: { code: 1 } });
  const negatives = Array.from({ length: 3 }, () => span(randomBytes(16).toString('hex'), randomBytes(8).toString('hex'), negativeName, at + 1000, at));
  const parentTrace = randomBytes(16).toString('hex'); const parentId = randomBytes(8).toString('hex');
  const parent = span(parentTrace, parentId, `skew-${marker}-parent`, at, at + 1000);
  const child = span(parentTrace, randomBytes(8).toString('hex'), childName, at + 500, at + 1500, parentId);
  const spans = [...negatives, parent, child];
  const evidence = { caseIds: ['TC-SKEW-02', 'TC-SKEW-03', 'TC-SKEW-05'], synthetic: true,
    negativeName, childName, traceId: negatives[0].traceId, raw: spans };
  try {
    const payload = { resourceSpans: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] }, scopeSpans: [{ spans }] }] };
    evidence.response = await postTrace('/api/v1/traces', payload);
    expect(evidence.response.status).toBe(200);
    expect(evidence.response.body.data).toMatchObject({ parsed: 5, failed: 0 });
    const negative = await rejected(request, negativeName, 'CLOCK_SKEW_NEGATIVE_DURATION');
    const outside = await rejected(request, childName, 'CLOCK_SKEW_OUT_OF_ORDER');
    expect(negative).toHaveLength(1); expect(rejectionCount(negative)).toBe(3);
    expect(outside).toHaveLength(1); expect(rejectionCount(outside)).toBe(1);
    evidence.ledger = { negative, outside };
    evidence.persistedLedger = sqlRows(`SELECT system_key, source_metric_name, reason, count_value FROM obs_metric_rejection `
      + `WHERE system_key='${systemKey}' AND source_metric_name IN ('${negativeName}','${childName}')`);
    expect(evidence.persistedLedger).toHaveLength(2);
    expect(Number(evidence.persistedLedger.find(row => row.reason === 'CLOCK_SKEW_NEGATIVE_DURATION').count_value)).toBe(3);
    expect(Number(evidence.persistedLedger.find(row => row.reason === 'CLOCK_SKEW_OUT_OF_ORDER').count_value)).toBe(1);
    // The shared schema uses TIMESTAMP without zone, and application's existing
    // Hibernate JDBC zone is Asia/Shanghai. Interpret that representation first;
    // DATEDIFF against a UTC literal alone compares wall fields, not UTC epochs.
    evidence.jdbcTimeZone = 'Asia/Shanghai';
    expect(fs.readFileSync('observability/backend/src/main/resources/application.yml', 'utf8')).toMatch(/time_zone:\s*Asia\/Shanghai/);
    const epochMs = column => `CAST(EXTRACT(EPOCH FROM PARSEDATETIME(FORMATDATETIME(${column}, 'yyyy-MM-dd HH:mm:ss.SSS'), `
      + `'yyyy-MM-dd HH:mm:ss.SSS', 'en', 'Asia/Shanghai')) * 1000 AS BIGINT)`;
    evidence.sql = sqlRows(`SELECT trace_id, span_id, parent_span_id, duration_ms, clock_skew_reason, `
      + `CAST(start_time AS VARCHAR) AS stored_start, CAST(end_time AS VARCHAR) AS stored_end, `
      + `${epochMs('start_time')} AS start_ms, ${epochMs('end_time')} AS end_ms `
      + `FROM spans WHERE operation_name IN ('${negativeName}','${childName}','${parent.name}')`);
    expect(evidence.sql).toHaveLength(5);
    for (const raw of spans) {
      const row = evidence.sql.find(row => row.span_id === raw.spanId);
      expect(Number(row.start_ms)).toBe(Number(BigInt(raw.startTimeUnixNano) / 1000000n));
      expect(Number(row.end_ms)).toBe(Number(BigInt(raw.endTimeUnixNano) / 1000000n));
      expect(Number(row.duration_ms)).toBe(Number(row.end_ms) - Number(row.start_ms));
      if (raw.parentSpanId) expect(row.parent_span_id).toBe(raw.parentSpanId);
    }
    const response = await request.get(`/api/v1/traces/${negatives[0].traceId}`, { params: { systemKey } });
    expect(response.status()).toBe(200);
    const detail = (await response.json()).data;
    expect(detail.totalDurationMs).toBeNull();
    expect(detail.durationMs).toBeNull();
    expect(detail.durationStatus).toBe('UNAVAILABLE');
    expect(detail.durationReason).toBe('CLOCK_SKEW');
    evidence.e2eMeasurement = { durationMs: detail.durationMs, totalDurationMs: detail.totalDurationMs,
      status: detail.durationStatus, reason: detail.durationReason };
    const stored = detail.collectedSpans.find(row => row.spanId === negatives[0].spanId);
    expect(stored.durationMs).toBe(-1000);
    expect(stored.clockSkewReason).toContain('CLOCK_SKEW_NEGATIVE_DURATION');
    await admin.page.goto(absoluteAppUrl(`/trace#trace=${negatives[0].traceId}`), { waitUntil: 'domcontentloaded' });
    await expect(admin.page.getByTestId('tvd-trace-id')).toHaveText(negatives[0].traceId);
    await expect(admin.page.getByTestId('tvd-stat-total')).toContainText('不可用');
    await expect(admin.page.getByTestId('tvd-stat-total')).not.toContainText('0ms');
    await admin.page.getByTestId('tvd-rows').locator(`[data-id="${negatives[0].spanId}"]`).first().click();
    await expect(admin.page.getByTestId('tvd-clock-skew')).toContainText('时钟疑似偏移');
    evidence.displayedMeta = await admin.page.getByTestId('tvd-dmeta').innerText();
    await expect(admin.page.getByTestId('tvd-dmeta')).toContainText('-1000ms');
    await admin.page.screenshot({ path: test.info().outputPath('negative-duration-ui.png'), fullPage: true });
  } finally {
    fs.writeFileSync(test.info().outputPath('t0-clock-skew.json'), JSON.stringify(evidence, null, 2));
  }
});

function readRows(names) {
  expect(process.env.JIUWEN_NATIVE_H2_JAR).toBeTruthy();
  expect(process.env.SPRING_DATASOURCE_URL).toBeTruthy();
  for (const name of names) expect(name).toMatch(/^t0\.admission\.[a-f0-9-]+\.[a-z]+$/);
  const sql = `SELECT system_key, source_metric_name, reason, count_value FROM obs_metric_rejection `
    + `WHERE system_key='${systemKey}' AND source_metric_name IN (${names.map(n => `'${n}'`).join(',')})`;
  const output = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', sql, '-list'],
  { encoding: 'utf8', timeout: 10000, maxBuffer: 1024 * 1024 });
  expect(output, 'a SQL error is not an empty ledger').not.toMatch(/^Error:/m);
  return byName(parseH2List(output, { requireEventId: false }).map(row => ({
    ...row, count_value: Number(row.count_value),
  })));
}

test('TC-SKEW-04: actual latency card excluded-count equals the scoped SQL ledger', async ({ request, admin }) => {
  test.setTimeout(90000);
  const name = `skew-${randomUUID()}-badge`;
  const at = Date.now() - 2000;
  const beforeResponse = await request.get('/api/v1/metrics/clock-skew-rejections', { params: { systemKey } });
  expect(beforeResponse.status()).toBe(200);
  const before = (await beforeResponse.json()).data.count;
  const payload = { resourceSpans: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
    scopeSpans: [{ spans: [{ traceId: randomBytes(16).toString('hex'), spanId: randomBytes(8).toString('hex'),
      name, kind: 1, startTimeUnixNano: nano(at + 1000), endTimeUnixNano: nano(at) }] }] }] };
  const evidence = { caseId: 'TC-SKEW-04', synthetic: true, before };
  try {
    const ingested = await postTrace('/v1/traces', payload);
    expect(ingested.status).toBe(200);
    expect(ingested.body.data).toMatchObject({ parsed: 1, failed: 0 });
    const summary = await request.get('/api/v1/metrics/clock-skew-rejections', { params: { systemKey } });
    expect(summary.status()).toBe(200);
    const body = await summary.json();
    expect(body.meta.applied_systems).toEqual([systemKey]);
    evidence.count = body.data.count;
    expect(evidence.count).toBe(before + 1);
    const rows = sqlRows(`SELECT COALESCE(SUM(count_value),0) AS n FROM obs_metric_rejection `
      + `WHERE system_key='${systemKey}' AND reason IN ('CLOCK_SKEW_NEGATIVE_DURATION','CLOCK_SKEW_OUT_OF_ORDER')`);
    evidence.sqlCount = Number(rows[0].n);
    expect(evidence.sqlCount).toBe(evidence.count);
    await admin.page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
    const selector = admin.page.getByTestId('system-scope-selector');
    await selector.locator('.ant-select-selector').click();
    await admin.page.getByRole('option', { name: systemKey, exact: true }).click();
    const badges = admin.page.getByTestId('metric-clock-skew-rejections');
    await expect(badges.first()).toContainText(`因时钟偏移剔除 ${evidence.count} 条`, { timeout: 30000 });
    evidence.badges = await badges.allTextContents();
    expect(evidence.badges.length).toBeGreaterThan(0);
    for (const badge of evidence.badges) expect(badge).toContain(`因时钟偏移剔除 ${evidence.count} 条`);
    await admin.page.screenshot({ path: test.info().outputPath('clock-skew-count-ui.png'), fullPage: true });
  } finally { fs.writeFileSync(test.info().outputPath('t0-clock-skew-count.json'), JSON.stringify(evidence, null, 2)); }
});

async function ingest(name, count, model) {
  const at = Date.now();
  await postMachineMetrics(process.env.OBS_UI_BASE_URL, process.env.OBS_E2E_INGEST_TOKEN, {
    resourceMetrics: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
      scopeMetrics: [{ scope: { name: 't0-admission-acceptance', version: '1' }, metrics: [{
        name, unit: '1', gauge: { dataPoints: Array.from({ length: count }, (_, i) => ({
          timeUnixNano: nano(at + i), asInt: String(i + 1), attributes: [attr('model', model)],
        })) },
      }] }] }],
  });
}

function expected(names, counts) {
  return byName(names.map((name, i) => ({ system_key: systemKey, source_metric_name: name,
    reason: 'UNMAPPED', count_value: counts[i] })));
}

async function apiRows(request, names, scope = systemKey) {
  const response = await request.get('/api/v1/admin/metric-rejections', { params: { systemKey: scope } });
  expect(response.status()).toBe(200);
  const payload = await response.json();
  expect(payload.code).toBe(0);
  expect(payload.data.applied_systems).toEqual([scope]);
  return byName(payload.data.rows.filter(row => names.includes(row.source_metric_name))
    .map(({ system_key, source_metric_name, reason, count_value }) => ({
      system_key, source_metric_name, reason, count_value: Number(count_value),
    })));
}

test('TC-ADM-02: three unmapped names naturally flush exact 1/2/3 counts within 30 seconds', async ({ request, admin }) => {
  test.setTimeout(75000);
  const marker = randomUUID();
  const names = ['one', 'two', 'three'].map(s => `t0.admission.${marker}.${s}`);
  const evidence = { caseId: 'TC-ADM-02', names, sentPoints: [1, 2, 3], synthetic: true,
    naturalFlushBeforeAdminRead: false, observations: [] };
  let started;
  try {
    await admin.page.goto('about:blank');
    expect(readRows(names)).toEqual([]);
    started = Date.now();
    evidence.startedAt = new Date(started).toISOString();
    for (let i = 0; i < names.length; i++) await ingest(names[i], i + 1, marker);
    const want = expected(names, [1, 2, 3]);
    // One JDBC process avoids a new JVM per observation (~1s granularity).
    // Keep 30s from FIRST send, including JVM startup/connection/query time.
    // The probe does no writes and never calls the admin-triggered flush.
    const visibility = JSON.parse(execFileSync('java', ['--class-path', process.env.JIUWEN_NATIVE_H2_JAR,
      'test/observability/fixtures/LedgerVisibilityProbe.java', systemKey, String(started), '30000',
      ...names.map((name, i) => `${name}=${i + 1}`)],
    { encoding: 'utf8', timeout: 35000, maxBuffer: 1024 * 1024 }));
    evidence.sql = byName(visibility.rows);
    evidence.observations = visibility.observations;
    evidence.elapsedMs = visibility.elapsedMs;
    evidence.probe = 'read-only-single-jvm-jdbc';
    expect(visibility.visible).toBe(true);
    expect(evidence.sql).toEqual(want);
    expect(evidence.elapsedMs).toBeLessThanOrEqual(30000);
    evidence.naturalFlushBeforeAdminRead = true;
    evidence.api = await apiRows(request, names);
    expect(evidence.api).toEqual(want);
    evidence.otherSystemRows = await apiRows(request, names, 'mbank-demo');
    expect(evidence.otherSystemRows).toEqual([]);
  } finally {
    if (started !== undefined) evidence.finishedElapsedMs = Date.now() - started;
    fs.writeFileSync(test.info().outputPath('t0-admission.json'), JSON.stringify(evidence, null, 2));
  }
});

test('TC-ADM-03: 1000 unmapped points in ten fast batches aggregate into one persisted row', async ({ request, admin }) => {
  test.setTimeout(90000);
  const marker = randomUUID();
  const names = [`t0.admission.${marker}.burst`];
  const evidence = { caseId: 'TC-ADM-03', names, sentPoints: 1000, sentBatches: 10,
    synthetic: true, naturalFlushBeforeAdminRead: false };
  try {
    await admin.page.goto('about:blank');
    expect(readRows(names)).toEqual([]);
    const started = Date.now();
    for (let i = 0; i < 10; i++) await ingest(names[0], 100, marker);
    evidence.ingestElapsedMs = Date.now() - started;
    const want = expected(names, [1000]);
    await expect.poll(() => { evidence.sql = readRows(names); return evidence.sql; },
      { timeout: 45000, intervals: [500, 1000] }).toEqual(want);
    evidence.elapsedMs = Date.now() - started;
    evidence.naturalFlushBeforeAdminRead = true;
    evidence.api = await apiRows(request, names);
    expect(evidence.api).toEqual(want);
    evidence.sqlAfterApi = readRows(names);
    expect(evidence.sqlAfterApi).toEqual(want);
  } finally {
    fs.writeFileSync(test.info().outputPath('t0-admission.json'), JSON.stringify(evidence, null, 2));
  }
});

// 05..07 use governed canonical names, so ledger identity is shared. Flush before
// baseline, compare exact reason deltas and independently isolate facts by model.
function sqlRows(sql) {
  const output = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', sql, '-list'],
  { encoding: 'utf8', timeout: 10000, maxBuffer: 1024 * 1024 });
  expect(output, 'SQL errors cannot stand for absence').not.toMatch(/^Error:/m);
  return parseH2List(output, { requireEventId: false });
}

async function rejected(request, name, reason) {
  const response = await request.get('/api/v1/admin/metric-rejections', { params: { systemKey } });
  expect(response.status()).toBe(200);
  const body = await response.json();
  expect(body.code).toBe(0);
  expect(body.data.applied_systems).toEqual([systemKey]);
  return body.data.rows.filter(row => row.source_metric_name === name && row.reason === reason);
}
const rejectionCount = rows => rows.reduce((n, row) => n + Number(row.count_value), 0);
const envelope = metrics => ({ resourceMetrics: [{ resource: {
  attributes: [attr('service.name', 'native-jiuwen-e2e')],
}, scopeMetrics: [{ scope: { name: 't0-admission-acceptance', version: '1' }, metrics }] }] });
const post = metrics => postMachineMetrics(process.env.OBS_UI_BASE_URL,
  process.env.OBS_E2E_INGEST_TOKEN, envelope(metrics));
function point(model, id, tokenType = 'input') {
  const at = Date.now() - 1000;
  return { asInt: '7', startTimeUnixNano: nano(at - 1000), timeUnixNano: nano(at),
    attributes: [attr('model', model), attr('ai.metric.id', id), attr('gen_ai.token.type', tokenType)] };
}
const factsFor = model => {
  expect(model).toMatch(/^admission-[a-f0-9-]+$/);
  return sqlRows(`SELECT metric_id, metric_value, sample_count FROM metric_fact `
    + `WHERE system_key='${systemKey}' AND tags_json LIKE '%${model}%'`);
};
function persist(evidence) {
  fs.writeFileSync(test.info().outputPath('t0-admission.json'), JSON.stringify(evidence, null, 2));
}
async function verifyReason(request, evidence, name, reason, baseline) {
  evidence.after = await rejected(request, name, reason);
  expect(evidence.after).toHaveLength(1);
  expect(rejectionCount(evidence.after) - rejectionCount(baseline)).toBe(1);
  evidence.sql = sqlRows(`SELECT system_key, source_metric_name, reason, count_value, detail, sample_hash `
    + `FROM obs_metric_rejection WHERE system_key='${systemKey}' `
    + `AND source_metric_name='${name}' AND reason='${reason}'`);
  expect(evidence.sql).toHaveLength(1);
  expect(Number(evidence.sql[0].count_value)).toBe(rejectionCount(evidence.after));
  expect(evidence.sql[0].detail).toContain(reason);
}

test('TC-ADM-05: WAITING_EXTERNAL realtime point is rejected without a metric fact', async ({ request, admin }) => {
  const name = 'ai.agent.scene.penetration.rate';
  const evidence = { caseId: 'TC-ADM-05', synthetic: true, metricId: 'USG-007' };
  try {
    await admin.page.goto('about:blank');
    const catalog = await request.get('/api/v1/metrics/catalog', { params: { systemKey } });
    expect(catalog.status()).toBe(200);
    // Source catalog is independently pinned in the repo; HTTP envelope checked
    // below by the real status-specific rejection, not a mocked catalog result.
    evidence.before = await rejected(request, name, 'NON_REALTIME_STATUS');
    const countFacts = () => sqlRows(`SELECT COUNT(*) AS n FROM metric_fact `
      + `WHERE system_key='${systemKey}' AND metric_id='USG-007'`)[0].n;
    evidence.factsBefore = Number(countFacts());
    await post([{ name, unit: '1', gauge: { dataPoints: [point(`admission-${randomUUID()}`, 'USG-007')] } }]);
    await verifyReason(request, evidence, name, 'NON_REALTIME_STATUS', evidence.before);
    evidence.factsAfter = Number(countFacts());
    expect(evidence.factsAfter).toBe(evidence.factsBefore);
  } finally { persist(evidence); }
});

test('TC-ADM-06: instrument mismatch does not abort a valid sibling in the same HTTP batch', async ({ request, admin }) => {
  const model = `admission-${randomUUID()}`;
  const name = 'gen_ai.client.token.usage';
  const evidence = { caseId: 'TC-ADM-06', synthetic: true, model, sameHttpBatch: true };
  try {
    await admin.page.goto('about:blank');
    evidence.before = await rejected(request, name, 'INSTRUMENT_MISMATCH');
    expect(factsFor(model)).toEqual([]);
    await post([{ name, unit: '{token}', gauge: { dataPoints: [point(model, 'RUN-011')] } },
      { name, unit: '{token}', sum: { aggregationTemporality: 1, isMonotonic: true,
        dataPoints: [point(model, 'RUN-011')] } }]);
    await verifyReason(request, evidence, name, 'INSTRUMENT_MISMATCH', evidence.before);
    evidence.facts = factsFor(model);
    expect(evidence.facts).toHaveLength(1);
    expect(evidence.facts[0].metric_id).toBe('RUN-011');
    expect(Number(evidence.facts[0].metric_value)).toBe(7);
  } finally { persist(evidence); }
});

test('TC-ADM-07: explicit metric fixed-tag conflict is rejected with a readable summary', async ({ request, admin }) => {
  const model = `admission-${randomUUID()}`;
  const name = 'gen_ai.client.token.usage';
  const evidence = { caseId: 'TC-ADM-07', synthetic: true, model };
  try {
    await admin.page.goto('about:blank');
    evidence.before = await rejected(request, name, 'FIXED_TAG_MISMATCH');
    expect(factsFor(model)).toEqual([]);
    await post([{ name, unit: '{token}', sum: { aggregationTemporality: 1, isMonotonic: true,
      dataPoints: [point(model, 'RUN-011', 'output')] } }]);
    await verifyReason(request, evidence, name, 'FIXED_TAG_MISMATCH', evidence.before);
    evidence.facts = factsFor(model);
    expect(evidence.facts).toEqual([]);
  } finally { persist(evidence); }
});

test('TC-ADM-08: rejected sensitive attributes never reach ledger detail or sample hash', async ({ request, admin }) => {
  const name = `t0.admission.${randomUUID()}.privacy`;
  const reason = 'UNMAPPED';
  const evidence = { caseId: 'TC-ADM-08', synthetic: true, name, rawValuesIncluded: false };
  const sensitive = ['13800138000', '6222021234567890123', `sk-fixture-${randomUUID()}`];
  try {
    await admin.page.goto('about:blank');
    evidence.before = await rejected(request, name, reason);
    expect(evidence.before).toEqual([]);
    await post([{ name, unit: '1', gauge: { dataPoints: [{ timeUnixNano: nano(Date.now()), asInt: '1',
      attributes: sensitive.map((value, i) => attr(['phone', 'bank_card', 'api_key'][i], value)) }] } }]);
    await verifyReason(request, evidence, name, reason, evidence.before);
    for (const rows of [evidence.sql, evidence.after]) {
      for (const row of rows) {
        for (const value of sensitive) {
          expect(row.detail.includes(value), 'detail must omit synthetic raw PII/secret').toBe(false);
          expect(row.sample_hash.includes(value), 'hash must omit synthetic raw PII/secret').toBe(false);
        }
        expect(row.sample_hash).toMatch(/^[a-f0-9]{64}$/);
      }
    }
    evidence.forbiddenRawValueCount = sensitive.length;
    evidence.leaks = 0;
  } finally { persist(evidence); }
});
