import fs from 'node:fs';
import crypto from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

const systemKey = 'java-jiuwen';
const producer = 'java-jiuwen-e2e';
const flatten = (nodes = []) => nodes.flatMap((n) => [n, ...flatten(n.children)]);
function save(name, value) { fs.writeFileSync(test.info().outputPath(name), JSON.stringify(value, null, 2)); }
function source(sid) {
  const code = "import sqlite3,json,sys; c=sqlite3.connect(sys.argv[1]); c.row_factory=sqlite3.Row; print(json.dumps([dict(r) for r in c.execute('SELECT * FROM session_event_outbox WHERE session_id=? ORDER BY sequence_no',(sys.argv[2],))]))";
  return JSON.parse(execFileSync(process.env.JIUWEN_NATIVE_PYTHON,
    ['-c', code, process.env.JIUWEN_JAVA_OUTBOX, sid], { encoding: 'utf8' }));
}
function facts(sid) {
  if (!/^java-(?:ui-[a-f0-9]+|[a-f0-9-]+)$/.test(sid)) throw new Error('Unsafe generated sid');
  const sql = `SELECT event_id,event_type,producer,session_id,turn_id,sequence_no,trace_id,system_key,safe_projection_json FROM session_fact_events WHERE producer='${producer}' AND session_id='${sid}' ORDER BY sequence_no`;
  return parseH2List(execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR,
    'org.h2.tools.Shell', '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', sql, '-list'], { encoding: 'utf8' }));
}

test('JAVA-DEMO-UI: current repository frontend sends through real Demo and opens canonical platform replay', async ({ page }) => {
  test.setTimeout(120000);
  // Production Demo links use the shared observability UI port (8765). The isolated
  // Task6 UI deliberately uses a private port so this browser-only route maps the
  // canonical link to the run-owned UI without touching the shared service.
  const isolatedUiPort = new URL(absoluteAppUrl('/')).port;
  await page.context().route('http://127.0.0.1:8765/**', async (route) => {
    const target = new URL(route.request().url());
    target.port = isolatedUiPort;
    await route.continue({ url: target.toString() });
  });
  await page.goto(process.env.JIUWEN_JAVA_URL, { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: '余额查询演示' })).toBeVisible();
  await expect(page.locator('main')).toContainText('端口与模型以服务启动配置为准');
  await expect(page.locator('main')).not.toContainText('后台是本机 8090');
  const sid = await page.getByLabel('会话号', { exact: true }).inputValue();
  expect(sid).toMatch(/^java-ui-[a-f0-9]+$/);
  await page.getByLabel('要问的话', { exact: true }).fill('Reply with the local verification phrase. No tools or transactions.');
  await page.getByRole('button', { name: '发送', exact: true }).click();
  await expect(page.locator('#log')).toContainText('NATIVE_UI_OK');
  await expect.poll(() => source(sid).filter((row) => row.status === 'SENT').length, { timeout: 45000 }).toBe(1);
  const event = JSON.parse(source(sid)[0].event_json);
  const rows = facts(sid); expect(rows).toHaveLength(1);
  expect(rows[0]).toMatchObject({ event_id: event.event_id, system_key: systemKey, producer });
  const link = page.locator('#platform a');
  expect(await link.getAttribute('href')).toBe(`http://127.0.0.1:8765/session?sessionId=${sid}&systemKey=${systemKey}&producer=${producer}`);
  await page.screenshot({ path: test.info().outputPath('java-current-demo-ui.png') });
  const popupPromise = page.waitForEvent('popup'); await link.click();
  const popup = await popupPromise;
  try {
    await expect(popup.getByRole('dialog', { name: '会话回放', exact: true })).toBeVisible();
    await expect(popup.getByRole('dialog').getByText('NATIVE_UI_OK', { exact: true })).toBeVisible();
    await popup.screenshot({ path: test.info().outputPath('java-current-demo-ui-platform.png') });
  } finally { await popup.close(); }
  save('java-demo-ui-summary.json', { sessionId: sid, traceId: event.trace_id, sourceCount: 1, factCount: 1,
    systemKey, producer, repositoryFrontend: true, frontendLocallyAdded: true, officialJavaFrontend: false,
    originalRuntime: true, bankReceipt: false });
});

for (const stream of [false, true]) {
  test(`JAVA-ORIGINAL-${stream ? 'SSE' : 'HTTP'}: original Demo → outbox/fact → same Trace/Replay`, async ({ request, page }) => {
    test.setTimeout(150000);
    const sid = `java-${crypto.randomUUID()}`;
    const response = await request.post(`${process.env.JIUWEN_JAVA_URL}/v1/query`, {
      data: { message: 'Reply with the local verification phrase. No tools or transactions.', conversation_id: sid, stream },
      timeout: 60000,
    });
    expect(response.status()).toBe(200);
    const body = await response.text();
    save('original-response.json', { sessionId: sid, stream, body });
    expect(body).toContain('NATIVE_UI_OK');
    await expect.poll(() => source(sid).filter((r) => r.status === 'SENT').length, { timeout: 45000 }).toBe(1);
    const events = source(sid); save('java-source-events.json', events);
    expect(events).toHaveLength(1);
    const event = JSON.parse(events[0].event_json);
    expect(event.event_type).toBe('TURN_COMPLETED');
    expect(event.producer).toBe(producer);
    expect(event.session_id).toBe(sid);
    expect(event.trace_id).toMatch(/^[a-f0-9]{32}$/);
    expect(event.safe_projection.input_summary).toBe('Reply with the local verification phrase. No tools or transactions.');
    expect(event.safe_projection.output_summary).toBe('NATIVE_UI_OK');
    const rows = facts(sid); save('java-platform-facts.json', rows);
    expect(rows).toHaveLength(1);
    for (const key of ['event_id', 'event_type', 'producer', 'session_id', 'turn_id', 'trace_id']) expect(rows[0][key], key).toBe(event[key]);
    expect(rows[0].system_key).toBe(systemKey);
    expect(Number(rows[0].sequence_no)).toBe(event.sequence);
    expect(JSON.parse(rows[0].safe_projection_json)).toEqual(event.safe_projection);
    const identity = `systemKey=${systemKey}&producer=${producer}`;
    const detail = await request.get(`/api/v1/sessions/${sid}?${identity}`);
    expect(detail.status()).toBe(200);
    const session = (await detail.json()).data; save('java-session.json', session);
    expect(session.systemKey).toBe(systemKey); expect(session.producer).toBe(producer);
    expect(session.turns).toHaveLength(1); expect(session.turns[0].traceId).toBe(event.trace_id);
    expect(session.turns[0].inputProjection).toBe(event.safe_projection.input_summary);
    expect(session.turns[0].outputProjection).toBe(event.safe_projection.output_summary);
    let trace;
    await expect.poll(async () => {
      const res = await request.get(`/api/v1/traces/${event.trace_id}`);
      if (!res.ok()) return 0;
      trace = (await res.json()).data;
      const currentNodes = flatten(trace?.spanTree);
      const currentIds = new Set(currentNodes.map((node) => node.spanId));
      return currentNodes.some((node) => node.spanKind === 'GEN_AI')
        && currentNodes.every((node) => !node.parentSpanId || currentIds.has(node.parentSpanId));
    }, { timeout: 45000 }).toBe(true);
    save('java-trace.json', trace);
    expect(trace.systemKey).toBe(systemKey);
    const nodes = flatten(trace.spanTree); const ids = new Set(nodes.map((n) => n.spanId));
    expect(nodes.filter((n) => n.parentSpanId && !ids.has(n.parentSpanId))).toEqual([]);
    expect(trace.waterfallSpans.length).toBeGreaterThan(0);
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&${identity}`), { waitUntil: 'domcontentloaded' });
    const dialog = page.getByRole('dialog', { name: '会话回放', exact: true });
    await expect(dialog).toBeVisible();
    await expect(dialog.getByText(`系统 ${systemKey}`, { exact: true })).toBeVisible();
    await expect(dialog.getByText(`Producer ${producer}`, { exact: true })).toBeVisible();
    await expect(dialog.getByText('NATIVE_UI_OK', { exact: true })).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('java-replay.png') });
    await page.goto(absoluteAppUrl(`/trace#trace=${event.trace_id}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(event.trace_id);
    await page.getByTestId('tvd-tabwf').click();
    for (const span of trace.waterfallSpans) await expect(page.locator(`.tvd-bar[data-id="${span.spanId}"]`)).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('java-waterfall.png') });
    await page.getByTestId('tvd-tabgraph').click();
    expect(Boolean(trace.graphDefinition)).toBe(false);
    await expect(page.getByTestId('tvd-collected-title')).toHaveText('已采集调用');
    await expect(page.getByTestId('tvd-replay')).toHaveCount(0);
    await expect(page.getByTestId('tvd-gstep')).toHaveCount(0);
    await expect(page.getByTestId('tvd-g-start-arrow')).toHaveCount(0);
    await expect(page.getByTestId('tvd-g-end-arrow')).toHaveCount(0);
    const collected = trace.collectedSpans;
    expect(collected.length).toBeGreaterThan(0);
    const collectedIds = new Set(collected.map(span => span.spanId));
    const realParentEdges = collected.filter(span => span.parentSpanId && collectedIds.has(span.parentSpanId));
    await expect(page.locator('#tvd-graphview path.g-edge')).toHaveCount(realParentEdges.length);
    await page.screenshot({ path: test.info().outputPath('java-run-view.png') });
    const logResponse = await request.get('/api/v1/logs', { params: { systemKey, sessionId: sid, size: 100 } });
    expect(logResponse.status()).toBe(200);
    let logs = (await logResponse.json()).data;
    await expect.poll(async () => {
      const response = await request.get('/api/v1/logs', { params: { systemKey, sessionId: sid, size: 100 } });
      logs = (await response.json()).data; return logs.totalElements;
    }, { timeout: 15000 }).toBe(2);
    expect(logs.content.map((log) => log.message).sort()).toEqual(['agent.execution.started', 'agent.execution.terminated']);
    expect(logs.content.every((log) => log.traceId === event.trace_id && log.systemKey === systemKey)).toBe(true);
    save('java-logs.json', logs);
    save('java-summary.json', { sessionId: sid, traceId: event.trace_id, sourceCount: events.length, factCount: rows.length,
      systemKey, producer, stream, spans: nodes.length, logCount: logs.totalElements,
      contentAvailable: Boolean(session.turns[0].inputProjection && session.turns[0].outputProjection),
      graphDefinitionPresent: false, model: 'local-deterministic', collector: 'local-not-customer', bankReceipt: false });
  });
}
