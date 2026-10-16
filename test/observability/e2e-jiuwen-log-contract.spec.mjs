import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { request as playwrightRequest } from '@playwright/test';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2LogList } from './fixtures/h2_fact_reader.mjs';

// Explicit platform contract fixtures; not native business, production outcomes,
// or customer Collector evidence. Native Java source is verified by its own spec.
const attr = (key, value) => ({ key, value: { stringValue: value } });
const resource = producer => ({ attributes: [attr('service.name', producer)] });
const save = (name, value) => fs.writeFileSync(test.info().outputPath(name), JSON.stringify(value, null, 2));
async function machineContext() {
  expect(process.env.OBS_E2E_INGEST_TOKEN, 'runtime-only token required').toBeTruthy();
  return playwrightRequest.newContext({ baseURL: process.env.OBS_UI_BASE_URL,
    extraHTTPHeaders: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}` } });
}
async function post(machine, signal, data) {
  const response = await machine.post('/api/v1/' + signal, { data });
  expect(response.status()).toBe(signal === 'sessions/events' ? 202 : 200);
  const ack = await response.json();
  expect(ack.code).toBe(signal === 'sessions/events' ? 'SESSION_EVENT_ACCEPTED' : 0);
  if (signal === 'sessions/events') expect(ack.data.ingest_status).toBe('ACCEPTED');
  return ack;
}
async function showLogs(page, sid, count) {
  // Fresh app storage in auth.setup defaults to all authorized systems.
  await page.goto(absoluteAppUrl('/logs'), { waitUntil: 'domcontentloaded' });
  await page.getByPlaceholder('session.id', { exact: true }).fill(sid);
  const response = page.waitForResponse(res => {
    const url = new URL(res.url());
    return url.pathname === '/api/v1/logs' && url.searchParams.get('sessionId') === sid;
  });
  await page.getByRole('button', { name: '查询', exact: true }).click();
  expect((await response).status()).toBe(200);
  await expect(page.locator('main')).toContainText(`共 ${count} 条`);
}
function storedLogs(sid) {
  if (!/^log-contract-[a-f0-9]+$/.test(sid)) throw new Error('Unsafe fixture marker');
  const output = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql',
    `SELECT id,system_key,attributes FROM logs WHERE attributes LIKE '%${sid}%' ORDER BY id`, '-list'], { encoding: 'utf8' });
  expect(output).not.toMatch(/^Error:/m);
  return parseH2LogList(output);
}
test('LOG-06 contract: raw unknown, 0/200, missing, conflict and PII remain governed through SQL/API/UI', async ({ page, request }) => {
  test.setTimeout(120000);
  const sid = 'log-contract-' + randomBytes(10).toString('hex');
  const cases = [
    ['raw', [attr('response.code', '  vendor-X42  ')]],
    ['zero', [attr('response.code', '0')]],
    ['http200', [attr('responseCode', '200')]],
    ['missing', []],
    ['conflict', [attr('response.code', '0'), attr('response_code', 'FAILED')]],
    ['pii', [attr('response.code', '手机号13800138000')]],
  ];
  const records = cases.map(([name, codes]) => ({ timeUnixNano: String(BigInt(Date.now()) * 1000000n),
    severityText: 'INFO', body: { stringValue: sid + '-' + name },
    attributes: [attr('session.id', sid), ...codes] }));
  const machine = await machineContext();
  try { await post(machine, 'logs', { resourceLogs: [{ resource: resource('native-jiuwen-e2e'),
    scopeLogs: [{ scope: { name: 'log-contract-platform', version: '1' }, logRecords: records }] }] });
  } finally { await machine.dispose(); }
  const sql = storedLogs(sid);
  expect(sql).toHaveLength(6);
  expect(sql.every(row => row.system_key === 'native-jiuwen')).toBe(true);
  expect(sql.some(row => JSON.parse(row.attributes)['response.code'] === '  vendor-X42  ')).toBe(true);
  const response = await request.get('/api/v1/logs', { params: { sessionId: sid, systemKey: 'native-jiuwen' } });
  expect(response.status()).toBe(200);
  const payload = await response.json();
  expect(payload.data.totalElements).toBe(6);
  const byName = Object.fromEntries(payload.data.content.map(row => [row.message.slice(sid.length + 1), row]));
  for (const [name, raw] of [['raw','  vendor-X42  '],['zero','0'],['http200','200'],['pii','手机号138****8000']]) {
    expect(byName[name].responseCode).toBe(raw);
    expect(byName[name].responseCodeStatus).toBe('UNKNOWN');
  }
  expect(byName.missing.responseCodeStatus).toBe('NOT_PROVIDED');
  expect(byName.conflict.responseCodeStatus).toBe('CONFLICT');
  expect(byName.conflict.responseCode).toBeNull();
  expect(JSON.stringify(payload)).not.toContain('13800138000');
  expect(payload.data.content.every(row => !('attributes' in row))).toBe(true);
  await showLogs(page, sid, 6);
  await expect(page.getByLabel('响应码状态 UNKNOWN', { exact: true })).toHaveCount(4);
  await expect(page.getByLabel('响应码状态 CONFLICT', { exact: true })).toHaveCount(1);
  await expect(page.locator('main')).toContainText('vendor-X42');
  await expect(page.locator('main')).toContainText('138****8000');
  await expect(page.locator('main')).not.toContainText('13800138000');
  expect(await page.locator('main').innerText()).not.toMatch(/SUCCESS|FAILURE|FAILED/);
  expect(storedLogs(sid)).toEqual(sql);
  save('log-code-contract.json', { kind: 'synthetic-platform-contract', sql, payload, readPreservedFacts: true });
  await page.screenshot({ path: test.info().outputPath('log-code-contract.png'), fullPage: true });
});

test('LOG-03 contract: same session in two systems uses row triples; wrong source Trace is denied despite authorized target', async ({ page, request }) => {
  test.setTimeout(150000);
  const sid = 'log-contract-' + randomBytes(10).toString('hex');
  const traceId = randomBytes(16).toString('hex'), spanId = randomBytes(8).toString('hex');
  const at = new Date().toISOString(), end = BigInt(Date.now()) * 1000000n;
  const identities = [['native-jiuwen','native-jiuwen-e2e'],['java-jiuwen','java-jiuwen-e2e']];
  const machine = await machineContext();
  try {
    for (const [systemKey, producer] of identities) {
      await post(machine, 'sessions/events', { schema_version: '1.0', event_id: sid + '-' + systemKey,
        event_type: 'TURN_COMPLETED', occurred_at: at, producer, system_key: systemKey,
        session_id: sid, turn_id: 'turn-contract', sequence: 1, trace_id: systemKey === 'java-jiuwen' ? traceId : null,
        status: 'COMPLETED', safe_projection: { input_summary: 'Synthetic log contract', output_summary: 'REPLAY_' + systemKey, intent: 'LOG_CONTRACT', channel: 'contract' } });
    }
    await post(machine, 'traces', { resourceSpans: [{ resource: resource('java-jiuwen-e2e'), scopeSpans: [{
      scope: { name: 'log-contract-platform', version: '1' }, spans: [{ traceId, spanId, name: 'L0:log-contract', kind: 1,
        startTimeUnixNano: String(end - 10000000n), endTimeUnixNano: String(end), status: { code: 1 }, attributes: [attr('session.id', sid)] }] }] }] });
    for (const [_systemKey, producer] of identities) {
      await post(machine, 'logs', { resourceLogs: [{ resource: resource(producer), scopeLogs: [{
        scope: { name: 'log-contract-platform', version: '1' }, logRecords: [{ traceId, spanId, timeUnixNano: String(end),
          severityText: 'INFO', body: { stringValue: sid + '-' + producer }, attributes: [attr('session.id', sid)] }] }] }] });
    }
  } finally { await machine.dispose(); }
  const detail = await request.get('/api/v1/traces/' + traceId);
  expect(detail.status()).toBe(200);
  const actualTrace = await detail.json();
  expect(actualTrace.data.systemKeys).toEqual(['java-jiuwen']);
  const logs = await request.get('/api/v1/logs', { params: { sessionId: sid } });
  expect(logs.status()).toBe(200); const payload = await logs.json();
  expect(payload.data.totalElements).toBe(2);
  expect(payload.data.content.map(row => row.systemKey).sort()).toEqual(identities.map(row=>row[0]).sort());
  for (const [systemKey, producer] of identities) {
    await showLogs(page, sid, 2);
    const source = page.getByLabel('日志所属系统 ' + systemKey, { exact: true }).locator('..');
    await source.getByRole('button', { name: '查看会话 ' + sid, exact: true }).click();
    const url = new URL(page.url());
    expect(url.searchParams.get('systemKey')).toBe(systemKey);
    expect(url.searchParams.get('producer')).toBe(producer);
    expect(url.searchParams.get('sessionId')).toBe(sid);
    const dialog = page.getByRole('dialog', { name: '会话回放', exact: true });
    await expect(dialog).toBeVisible();
    await expect(dialog).toContainText('REPLAY_' + systemKey);
    await expect(dialog).not.toContainText('REPLAY_' + identities.find(row=>row[0]!==systemKey)[0]);
    await page.screenshot({ path: test.info().outputPath('log-row-replay-' + systemKey + '.png') });
  }
  await showLogs(page, sid, 2);
  await page.getByLabel('日志所属系统 native-jiuwen', { exact: true }).locator('..')
    .getByRole('button', { name: '查看Trace ' + traceId, exact: true }).click();
  await expect(page.locator('main')).toContainText('链路不存在或无权访问');
  await expect(page.getByTestId('tvd-trace-id')).toHaveCount(0);
  save('log-identity-contract.json', { kind: 'synthetic-platform-contract', sessionId: sid, traceId, payload,
    authorizedTargetStatus: 200, actualSystems: actualTrace.data.systemKeys, wrongSourceDisplayed: false, distinctReplayOutputs: true });
  await page.screenshot({ path: test.info().outputPath('log-wrong-source-denied.png') });
});
