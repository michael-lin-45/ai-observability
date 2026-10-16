import fs from 'node:fs';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl, createE2EUser, grantSystemScope, revokeSystemScope, loginAs } from './auth.setup.mjs';
import { parseH2LogList } from './fixtures/h2_fact_reader.mjs';

const systemKey = 'java-jiuwen', producer = 'java-jiuwen-e2e';
const sampleZero = process.env.JIUWEN_JAVA_SAMPLE_ZERO === 'true';
const attributes = (items = []) => Object.fromEntries(items.map(({ key, value }) => [key,
  value?.stringValue ?? value?.intValue ?? value?.boolValue]));
const hex = (value) => /^[a-f0-9]+$/i.test(value ?? '') ? value.toLowerCase() : Buffer.from(value ?? '', 'base64').toString('hex');
function save(name, value) { fs.writeFileSync(test.info().outputPath(name), JSON.stringify(value, null, 2)); }
function sourceEvent(sid) {
  const code = "import sqlite3,json,sys;c=sqlite3.connect(sys.argv[1]);print(json.dumps([json.loads(r[0]) for r in c.execute('SELECT event_json FROM session_event_outbox WHERE session_id=? AND status=?',(sys.argv[2],'SENT'))]))";
  return JSON.parse(execFileSync(process.env.JIUWEN_NATIVE_PYTHON, ['-c', code, process.env.JIUWEN_JAVA_OUTBOX, sid], { encoding: 'utf8' }));
}
function collectorLogs(sid) {
  if (!fs.existsSync(process.env.JIUWEN_JAVA_RAW_LOGS)) return [];
  return fs.readFileSync(process.env.JIUWEN_JAVA_RAW_LOGS, 'utf8').trim().split('\n').filter(Boolean)
    .flatMap((line) => JSON.parse(line).resourceLogs ?? []).flatMap((resource) =>
      (resource.scopeLogs ?? []).flatMap((scope) => (scope.logRecords ?? []).map((record) => ({
        ...record, resource: attributes(resource.resource?.attributes), attrs: attributes(record.attributes),
      })))).filter((log) => log.attrs['session.id'] === sid);
}
function storedLogs(sid) {
  if (!/^java-ui-[a-f0-9]+$/.test(sid)) throw new Error('Unsafe generated UI session');
  const sql = `SELECT id,trace_id,span_id,system_key,service_name,message,attributes,"timestamp" AS stored_local_timestamp FROM logs WHERE system_key='java-jiuwen' AND attributes LIKE '%${sid}%' ORDER BY id`;
  return parseH2LogList(execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', sql, '-list'], { encoding: 'utf8' }));
}
async function logPage(page, sid) {
  await page.goto(absoluteAppUrl('/logs'), { waitUntil: 'domcontentloaded' });
  await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
  await page.getByRole('option', { name: systemKey, exact: true }).click();
  await page.getByPlaceholder('session.id', { exact: true }).fill(sid);
  const response = page.waitForResponse((res) => {
    const url = new URL(res.url());
    return url.pathname === '/api/v1/logs' && url.searchParams.get('sessionId') === sid
      && url.searchParams.get('systemKey') === systemKey;
  });
  await page.getByRole('button', { name: '查询', exact: true }).click();
  expect((await response).status()).toBe(200);
  await expect(page.locator('main')).toContainText('共 2 条');
  await expect(page.locator('main')).toContainText('agent.execution.started');
  await expect(page.locator('main')).toContainText('agent.execution.terminated');
}

test(`JAVA-LOGS-${sampleZero ? 'SAMPLE0' : 'NORMAL'}: current Demo UI → actual Collector → SQL/API/page and scoped ACL`, async ({ page, request, browser }) => {
  test.setTimeout(210000);
  const pageErrors = []; page.on('pageerror', (error) => pageErrors.push(error.message));
  await page.goto(process.env.JIUWEN_JAVA_URL, { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: '余额查询演示' })).toBeVisible();
  await expect(page.locator('main')).toContainText('端口与模型以服务启动配置为准');
  const sid = await page.getByLabel('会话号', { exact: true }).inputValue();
  await page.getByLabel('要问的话', { exact: true }).fill('Reply with the local verification phrase. No tools or transactions.');
  await page.getByRole('button', { name: '发送', exact: true }).click();
  await expect(page.locator('#log')).toContainText('NATIVE_UI_OK');
  await expect.poll(() => sourceEvent(sid).length, { timeout: 45000 }).toBe(1);
  const event = sourceEvent(sid)[0];
  await expect.poll(() => collectorLogs(sid).length, { timeout: 15000 }).toBe(2);
  const raw = collectorLogs(sid);
  await expect.poll(() => storedLogs(sid).length, { timeout: 15000 }).toBe(2);
  const rows = storedLogs(sid); save('java-logs-source.json', raw); save('java-logs-db.json', rows);
  save('java-logs-event.json', event);
  expect(rows).toHaveLength(2);
  expect(raw.map((record) => record.body.stringValue)).toEqual(['agent.execution.started', 'agent.execution.terminated']);
  expect(raw[1].attrs['obs.execution.outcome']).toBe('COMPLETED');
  for (const [index, log] of raw.entries()) {
    expect(log.resource['service.name']).toBe(producer);
    expect(log.attrs['turn.id']).toBe(event.turn_id);
    expect(hex(log.traceId)).toBe(event.trace_id);
    expect(rows[index].system_key).toBe(systemKey);
    expect(rows[index].service_name).toBe(producer);
    expect(rows[index].trace_id).toBe(event.trace_id);
    expect(rows[index].span_id).toBe(hex(log.spanId));
    expect(rows[index].message).toBe(log.body.stringValue);
    expect(BigInt(log.timeUnixNano)).toBeGreaterThan(0n);
    expect(JSON.parse(rows[index].attributes)['turn.id']).toBe(event.turn_id);
    expect(JSON.stringify(log)).not.toContain('Reply with the local verification phrase');
    expect(JSON.stringify(log)).not.toContain('NATIVE_UI_OK');
  }
  const api = await request.get('/api/v1/logs', { params: { systemKey, sessionId: sid, traceId: event.trace_id, size: 100 } });
  expect(api.status()).toBe(200); const payload = await api.json();
  save('java-logs-api.json', payload);
  expect(payload.data.applied_systems).toEqual([systemKey]); expect(payload.data.totalElements).toBe(2);
  expect(payload.data.content.every((row) => row.systemKey === systemKey && row.system_key === systemKey
    && row.traceId === event.trace_id && row.sessionId === sid && row.producer === producer)).toBe(true);
  for (const [index, log] of raw.entries()) {
    const persisted = payload.data.content.find((item) => String(item.id) === String(rows[index].id));
    expect(persisted).toBeTruthy();
    // The DB column is zone-less JDBC local time; the API serializes the same persisted Instant.
    // Never append Z to the raw H2 local string and guess its timezone.
    expect(Math.abs(Date.parse(persisted.timestamp) - Number(BigInt(log.timeUnixNano) / 1000000n))).toBeLessThan(2);
  }
  await logPage(page, sid); await page.screenshot({ path: test.info().outputPath('java-logs-page.png'), fullPage: true });
  const trace = await request.get(`/api/v1/traces/${event.trace_id}`);
  if (sampleZero) {
    expect(trace.status()).toBe(404);
    // Real unsampled context can correlate an ID without making sampled spans exist.
    expect(raw.every((record) => (Number(record.flags ?? 0) & 1) === 0)).toBe(true);
    await page.getByRole('button', { name: `查看Trace ${event.trace_id}`, exact: true }).first().click();
    await expect(page.locator('main')).toContainText('链路不存在或无权访问');
    await expect(page.getByTestId('tvd-trace-id')).toHaveCount(0);
    expect(new URL(page.url()).searchParams.get('systemKey')).toBe(systemKey);
    await page.screenshot({ path: test.info().outputPath('java-log-sample0-trace-404.png') });
  } else {
    await expect.poll(async () => (await request.get(`/api/v1/traces/${event.trace_id}`)).status(), { timeout: 15000 }).toBe(200);
    await page.getByRole('button', { name: `查看Trace ${event.trace_id}`, exact: true }).first().click();
    expect(new URL(page.url()).searchParams.get('systemKey')).toBe(systemKey);
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(event.trace_id);
    await page.screenshot({ path: test.info().outputPath('java-log-to-trace.png') });
  }
  await logPage(page, sid);
  await page.getByRole('button', { name: `查看会话 ${sid}`, exact: true }).first().click();
  const replayUrl = new URL(page.url());
  expect(replayUrl.searchParams.get('systemKey')).toBe(systemKey);
  expect(replayUrl.searchParams.get('producer')).toBe(producer);
  expect(replayUrl.searchParams.get('sessionId')).toBe(sid);
  await expect(page.getByRole('dialog', { name: '会话回放', exact: true })).toBeVisible();
  await expect(page.getByRole('dialog').getByText('NATIVE_UI_OK', { exact: true })).toBeVisible();
  await page.screenshot({ path: test.info().outputPath('java-log-replay.png') });

  const viewer = await createE2EUser(request, { prefix: 'java-log-viewer' });
  expect(viewer.response.ok()).toBe(true); const user = (await viewer.response.json()).data;
  expect((await grantSystemScope(request, user.id, 'native-jiuwen')).ok()).toBe(true);
  let context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
  try {
    const viewerPage = await context.newPage();
    viewer.password = (await loginAs(viewerPage, viewer.username, viewer.password)).password;
    const denied = await context.request.get('/api/v1/logs', { params: { systemKey, sessionId: sid } });
    expect(denied.status()).toBe(403);
    const filtered = await context.request.get('/api/v1/logs', { params: { sessionId: sid } });
    expect(filtered.status()).toBe(200); expect((await filtered.json()).data.totalElements).toBe(0);
  } finally { await context.close(); }
  expect((await grantSystemScope(request, user.id, systemKey)).ok()).toBe(true);
  expect((await revokeSystemScope(request, user.id, 'native-jiuwen')).ok()).toBe(true);
  context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
  try {
    const viewerPage = await context.newPage();
    await loginAs(viewerPage, viewer.username, viewer.password);
    const allowed = await context.request.get('/api/v1/logs', { params: { systemKey, sessionId: sid } });
    expect(allowed.status()).toBe(200); expect((await allowed.json()).data.totalElements).toBe(2);
    await logPage(viewerPage, sid); await viewerPage.screenshot({ path: test.info().outputPath('java-viewer-logs.png') });
    expect((await revokeSystemScope(request, user.id, systemKey)).ok()).toBe(true);
    await viewerPage.evaluate(() => window.dispatchEvent(new Event('focus')));
    await expect(viewerPage.locator('main')).not.toContainText('agent.execution.started');
    await expect(viewerPage.locator('main')).not.toContainText('agent.execution.terminated');
    const revoked = await context.request.get('/api/v1/logs', { params: { systemKey, sessionId: sid } });
    expect(revoked.status()).toBe(403);
    await viewerPage.screenshot({ path: test.info().outputPath('java-viewer-revoked-logs.png') });
  } finally { await context.close(); await revokeSystemScope(request, user.id, systemKey); }
  expect(pageErrors).toEqual([]);
  save('java-logs-summary.json', { sessionId: sid, traceId: event.trace_id, taskTurn: event.turn_id,
    collectorSource: 2, databaseLogs: 2, apiLogs: 2, reliableEvent: 1, sampleZero,
    traceAvailable: !sampleZero, aclExplicit: 403, aclFiltered: 0, aclAuthorized: 2, pageErrors,
    contentFree: true, directLogReplayClick: true, sourceScopedTraceClick: true, sampleZero404Page: sampleZero,
    revokedExplicit: 403, revokedSamePageCleared: true, logsDurableSource: false, localCollectorNotCustomer: true,
    repositoryFrontend: true, frontendLocallyAdded: true, officialJavaFrontend: false, bankReceipt: false });
});
